package com.superglobalpeq.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import com.superglobalpeq.app.service.AudioLoopbackUserService
import com.superglobalpeq.app.service.IAudioLoopbackService
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class PlaybackService : Service() {
    companion object {
        const val START = "com.yinyangeq.android.playback.START"
        const val STOP = "com.yinyangeq.android.playback.STOP"
        /** While PhoneEQ is on: hear the phone without the EQ, at the EQ's loudness, and go back. */
        const val FLAT = "com.yinyangeq.android.playback.FLAT"
        const val EQ = "com.yinyangeq.android.playback.EQ"
        const val CONFIG = "preset"
        const val NAME = "presetName"
        const val PRESET_ID = "presetId"
        const val MODE = "playbackMode"
        const val START_FLAT = "flat"
        private const val CHANNEL = "playback"
        private const val NOTIFICATION = 1
        private const val DIAGNOSTICS = "playbackDiagnostics"
        private const val LAST_STARTUP = "lastStartup"
        private const val PLAYING_NAME = "playingName"
        private const val STOP_LIMIT_MS = 5000L
        /** When one of these is disconnected, sound moves to the phone's speaker. */
        private val privateOutputs = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_HDMI)
        @Volatile internal var status = PlaybackStatus(PlaybackDecisions.OFF)
            private set
        @Volatile internal var lastOutputType = -1
            private set

        fun lastStartup(context: Context): String? = context.getSharedPreferences(DIAGNOSTICS, Context.MODE_PRIVATE)
            .getString(LAST_STARTUP, null)

        /** Tells the listener once if Android ended the app while PhoneEQ was on. */
        fun noteInterruption(context: Context) {
            val store = context.getSharedPreferences(DIAGNOSTICS, Context.MODE_PRIVATE)
            status = PlaybackDecisions.interruption(status, store.getString(PLAYING_NAME, null)) ?: return
            store.edit().remove(PLAYING_NAME).apply()
        }

        fun notificationsEnabled(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun authorized(): Boolean = runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED &&
                Shizuku.getUid() == 2000
        }.getOrDefault(false)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val client = Binder()
    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, AudioLoopbackUserService::class.java.name))
            .daemon(false).processNameSuffix("phone_eq_audio").version(5)
    }
    private var bound = false
    private val decisions = PlaybackDecisions { status = it }
    private var remote: IAudioLoopbackService? = null
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val outputs = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = checkOutput(-1)
    }
    private val binderDead = Shizuku.OnBinderDeadListener {
        handler.post {
            if (!decisions.stopping) {
                if (status.busy && !status.running) rememberStartup("Shizuku stopped during startup.")
                finishPlayback("Shizuku stopped. PhoneEQ is off.")
            }
        }
    }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(component: ComponentName, binder: IBinder) {
            if (decisions.stopping) return
            remote = IAudioLoopbackService.Stub.asInterface(binder)
            applyPreset()
        }

        override fun onServiceDisconnected(component: ComponentName) {
            remote = null
            if (decisions.stopping) return
            if (status.busy && !status.running) rememberStartup("Shizuku audio service disconnected during startup.")
            finishPlayback("The audio connection ended. PhoneEQ is off.")
        }
    }
    private val timeout = Runnable {
        if (remote == null && !decisions.stopping) {
            rememberStartup("Shizuku audio service connection timed out.")
            finishPlayback("Could not connect to the Shizuku audio service.")
        }
    }

    override fun onCreate() {
        super.onCreate()
        lastOutputType = -1
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "PhoneEQ playback", NotificationManager.IMPORTANCE_LOW))
        Shizuku.addBinderDeadListener(binderDead)
        audio.registerAudioDeviceCallback(outputs, handler)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> finishPlayback(PlaybackDecisions.OFF)
            FLAT, EQ -> if (decisions.listen(flat = intent.action == FLAT)) applyPreset()
                else if (decisions.idle) stopSelf(startId)
            START -> start(intent)
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        startForeground(NOTIFICATION, notification(if (status.running) status.message else "Starting PhoneEQ…", status.active))
        val config = intent.getStringExtra(CONFIG)
        if (config == null || !authorized()) {
            rememberStartup(if (config == null) "No preset configuration provided." else "Shizuku is unavailable or unauthorized.")
            finishPlayback("Start Shizuku with Android debugging and grant access first.")
            return
        }
        if (!notificationsEnabled(this)) {
            rememberStartup("Playback notifications are disabled.")
            finishPlayback("Enable playback notifications to use PhoneEQ.")
            return
        }
        val modeName = intent.getStringExtra(MODE)
        if (!decisions.play(PlaybackSession(config, PresetInput.title(intent.getStringExtra(NAME) ?: "PhoneEQ"),
                intent.getStringExtra(PRESET_ID), PresetPlaybackMode.entries.firstOrNull { it.name == modeName },
                intent.getBooleanExtra(START_FLAT, false)))) return
        if (!status.running) rememberStartup("Connecting to the Shizuku audio service…")
        if (remote != null) applyPreset()
        else if (!bound) {
            try {
                Shizuku.bindUserService(args, connection)
                bound = true
                handler.postDelayed(timeout, 10000)
            } catch (e: Exception) {
                rememberStartup("Could not bind the Shizuku audio service (${e.javaClass.simpleName}).")
                finishPlayback("Could not bind the Shizuku audio service.")
            }
        }
    }

    private fun applyPreset() {
        val service = remote ?: return
        val attempt = decisions.attempt() ?: return
        handler.removeCallbacks(timeout)
        worker.execute {
            val result = runCatching {
                service.registerClientToken(client)
                val settings = attempt.session.settings()
                if (JSONObject(service.statusJson).optBoolean("running")) service.updateDspConfig(settings)
                else service.startLoopback(settings)
            }
            val applied = result.getOrDefault(false)
            val diagnostics = runCatching { JSONObject(service.statusJson) }.getOrNull()
            val problem = diagnostics?.optString("error")?.takeUnless { it.isBlank() || it == "null" }
            handler.post {
                val starting = !status.running
                val outcome = decisions.answered(attempt, applied, diagnostics?.optBoolean("running") == true, problem)
                if (outcome == PlaybackDecisions.Outcome.Superseded) return@post
                if (starting || !applied) rememberStartup(listOfNotNull(
                    diagnostics?.optString("startupTrace")?.takeIf { it.isNotBlank() },
                    result.exceptionOrNull()?.let { "Shizuku audio service call failed (${it.javaClass.simpleName})." },
                    if (applied) "Playback started." else problem ?: "Audio routing could not start.",
                ).joinToString("\n"))
                when (outcome) {
                    is PlaybackDecisions.Outcome.Playing -> {
                        getSharedPreferences(DIAGNOSTICS, MODE_PRIVATE).edit()
                            .putString(PLAYING_NAME, outcome.session.name).apply()
                        keepPlaying(service, attempt, outcome.session, diagnostics)
                    }
                    is PlaybackDecisions.Outcome.Kept -> keepPlaying(service, attempt, outcome.session, diagnostics)
                    is PlaybackDecisions.Outcome.Ended -> finishPlayback(outcome.message)
                    PlaybackDecisions.Outcome.Superseded -> Unit
                }
            }
        }
    }

    private fun keepPlaying(service: IAudioLoopbackService, attempt: PlaybackDecisions.Attempt, session: PlaybackSession,
                            diagnostics: JSONObject?) {
        checkOutput(diagnostics?.optInt("outputType", -1) ?: -1)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(session.line, session))
        poll(service, attempt)
    }

    /**
     * Records the output in use. When headphones are disconnected, Android tells players to pause, except while an audio
     * policy such as PhoneEQ's routes media. PhoneEQ then sends the pause itself, so music does not go on from the speaker.
     */
    private fun checkOutput(type: Int) {
        val present = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.toSet()
        if (status.running && PlaybackDecisions.lostPrivateOutput(lastOutputType, privateOutputs, present)) {
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
                audio.dispatchMediaKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PAUSE))
            lastOutputType = -1
        }
        if (type in present) lastOutputType = type
    }

    private fun rememberStartup(trace: String) {
        Log.i("PhoneEqPlayback", trace)
        getSharedPreferences(DIAGNOSTICS, MODE_PRIVATE).edit().putString(LAST_STARTUP, trace).apply()
    }

    private fun poll(service: IAudioLoopbackService, attempt: PlaybackDecisions.Attempt) {
        handler.postDelayed({
            if (!decisions.isLatest(attempt)) return@postDelayed
            if (!notificationsEnabled(this) || !authorized()) {
                rememberStartup(listOfNotNull(lastStartup(this), "Playback access changed.").joinToString("\n"))
                finishPlayback("Playback access changed. PhoneEQ is off.")
                return@postDelayed
            }
            worker.execute {
                val diagnostics = runCatching { JSONObject(service.statusJson) }.getOrNull()
                handler.post {
                    if (!decisions.isLatest(attempt)) return@post
                    if (diagnostics?.optBoolean("running") == true) {
                        checkOutput(diagnostics.optInt("outputType", -1))
                        poll(service, attempt)
                    } else {
                        val error = diagnostics?.optString("error").orEmpty()
                        val reason = error.takeUnless { it.isBlank() || it == "null" }
                            ?: "Audio processing stopped."
                        val trace = diagnostics?.optString("startupTrace").orEmpty()
                        rememberStartup(listOf(trace, reason).filter(String::isNotBlank).joinToString("\n"))
                        finishPlayback("Audio processing stopped. PhoneEQ is off.")
                    }
                }
            }
        }, 1500)
    }

    private fun finishPlayback(message: String) {
        if (!decisions.stop()) return
        handler.removeCallbacksAndMessages(null)
        stopHelper { confirmed ->
            if (!decisions.stopped(message, confirmed)) return@stopHelper
            forgetPlaying()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Gives the phone its normal sound back. [done] runs once on the main thread, at the latest after the stop limit. */
    private fun stopHelper(done: (Boolean) -> Unit) {
        val service = remote
        remote = null
        var finished = false
        fun finish(confirmed: Boolean) {
            if (finished) return
            finished = true
            releaseConnection()
            done(confirmed)
        }
        val limit = Runnable {
            // A stuck audio call also holds the worker, and without Shizuku nothing else can end the helper.
            if (service != null && !finished) Thread({ runCatching { service.destroy() } }, "phone-eq-end-helper").start()
            finish(false)
        }
        worker.execute {
            val stopped = service == null || stopAudio(service)
            handler.post { handler.removeCallbacks(limit); finish(stopped) }
        }
        handler.postDelayed(limit, STOP_LIMIT_MS)
    }

    /** True once the helper has given the phone its normal sound back, or has ended. */
    private fun stopAudio(service: IAudioLoopbackService): Boolean {
        val stopped = runCatching { service.stopLoopback() }.isSuccess
        // Shizuku ends the helper when it is unbound. Without Shizuku, or if stopping failed, it has to end itself.
        if (!stopped || !Shizuku.pingBinder()) runCatching { service.destroy() }
        return stopped || !service.asBinder().pingBinder()
    }

    private fun releaseConnection() {
        if (!bound) return
        bound = false
        runCatching { Shizuku.unbindUserService(args, connection, true) }
    }

    private fun forgetPlaying() =
        getSharedPreferences(DIAGNOSTICS, MODE_PRIVATE).edit().remove(PLAYING_NAME).apply()

    override fun onDestroy() {
        audio.unregisterAudioDeviceCallback(outputs)
        Shizuku.removeBinderDeadListener(binderDead)
        if (!decisions.idle) {
            if (!decisions.stopping) {
                handler.removeCallbacksAndMessages(null)
                stopHelper {}
            }
            decisions.abandoned()
            forgetPlaying()
        }
        worker.shutdown()
        super.onDestroy()
    }

    private fun notification(text: String, playing: PlaybackSession?): Notification {
        fun command(code: Int, action: String) = PendingIntent.getService(this, code,
            Intent(this, PlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, PlaybackActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("PhoneEQ").setContentText(text).setContentIntent(open).setOngoing(true).apply {
                if (playing != null) addAction(Notification.Action.Builder(null, if (playing.flat) "EQ On" else "Flat",
                    if (playing.flat) command(3, EQ) else command(2, FLAT)).build())
            }.addAction(Notification.Action.Builder(null, "Stop", command(1, STOP)).build()).build()
    }
}
