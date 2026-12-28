package com.superglobalpeq.app

import org.json.JSONObject

/** One thing PhoneEQ can play: a preset, the section of it, and whether its filters are heard or left flat. */
internal data class PlaybackSession(val config: String, val name: String, val presetId: String?,
                                    val mode: PresetPlaybackMode?, val flat: Boolean = false) {
    private val title get() = mode?.let { "$name · ${it.label}" } ?: name
    val line get() = if (flat) "Flat · same loudness as $name" else "Playing · $title"

    /** What the audio helper receives. Flat still sends the section, because it plays at that section's loudness. */
    fun settings(): String = JSONObject(config).put("bypass", flat).toString()
}

/** What the listener is told. [active] is what is heard now, and [next] is what is being switched to. */
internal data class PlaybackStatus(val message: String, val busy: Boolean = false,
                                   val active: PlaybackSession? = null, val next: PlaybackSession? = null) {
    val running get() = active != null
    val flat get() = active?.flat == true
    val activePresetId get() = active?.presetId
    val activeMode get() = active?.mode

    /** Says why the EQ ended, which matters most when Shizuku is gone too. */
    val explains get() = !busy && !running && message != PlaybackDecisions.OFF

    /** The session to send when the listener chooses another section of this preset, or null if there is nothing to change. */
    fun section(presetId: String?, mode: PresetPlaybackMode, config: () -> String): PlaybackSession? {
        val current = next ?: active ?: return null
        if (current.presetId != presetId || current.mode == mode) return null
        return current.copy(config = config(), mode = mode)
    }
}

/**
 * Decides what PhoneEQ plays and what the listener is told. [PlaybackService] carries the decisions out, so this class
 * needs neither Shizuku nor Android. Everything here is called on the main thread.
 */
internal class PlaybackDecisions(private val report: (PlaybackStatus) -> Unit = {}) {
    class Attempt internal constructor(val session: PlaybackSession)

    sealed interface Outcome {
        /** A newer request or a stop has taken over. Nothing to announce. */
        data object Superseded : Outcome
        /** The requested session is heard. */
        data class Playing(val session: PlaybackSession) : Outcome
        /** The request failed and the sound has not changed. */
        data class Kept(val session: PlaybackSession) : Outcome
        /** Nothing is playing. The service has to stop and give [message] as the reason. */
        data class Ended(val message: String) : Outcome
    }

    var status = PlaybackStatus(OFF)
        private set(value) {
            field = value
            report(value)
        }
    var stopping = false
        private set
    /** What the audio helper last confirmed. */
    private var active: PlaybackSession? = null
    private var wanted: PlaybackSession? = null
    private var latest: Attempt? = null
    val idle get() = !stopping && active == null && wanted == null

    /** False while PhoneEQ is stopping. */
    fun play(session: PlaybackSession): Boolean {
        if (stopping) return false
        wanted = session
        status = PlaybackStatus(if (active == null) "Starting PhoneEQ…" else "Switching to ${session.name}…",
            busy = true, active = active, next = session)
        return true
    }

    /** EQ or Flat, for what is playing or about to play. False when there is nothing to compare. */
    fun listen(flat: Boolean): Boolean {
        val session = wanted ?: active
        if (stopping || session == null || session.flat == flat) return false
        wanted = session.copy(flat = flat)
        status = status.copy(busy = true, next = wanted)
        return true
    }

    /** The request to send now. An answer to any earlier one no longer changes what the listener is told. */
    fun attempt(): Attempt? {
        val session = wanted?.takeUnless { stopping } ?: return null
        return Attempt(session).also { latest = it }
    }

    fun isLatest(attempt: Attempt) = attempt === latest && !stopping

    fun answered(attempt: Attempt, applied: Boolean, stillPlaying: Boolean, problem: String?): Outcome {
        if (stopping) return Outcome.Superseded
        // The helper has moved on even if the listener has already asked for something else.
        if (applied) active = attempt.session
        if (attempt !== latest) return Outcome.Superseded
        if (applied) {
            status = PlaybackStatus(attempt.session.line, active = active)
            return Outcome.Playing(attempt.session)
        }
        val previous = active
        if (previous == null || !stillPlaying) return Outcome.Ended(
            if (problem == null) "Audio routing could not start on this device." else "Audio routing could not start. $problem")
        // The helper kept the earlier settings, so the sound has not changed.
        wanted = previous
        status = PlaybackStatus(when {
            attempt.session.presetId == previous.presetId -> "Could not switch. The earlier sound is still on."
            previous.flat -> "Could not play ${attempt.session.name}. Flat is still on."
            else -> "Could not play ${attempt.session.name}. ${previous.name} is still on."
        }, active = previous)
        return Outcome.Kept(previous)
    }

    /** False when a stop is already on its way. The first reason is the one the listener sees. */
    fun stop(): Boolean {
        if (stopping) return false
        stopping = true
        latest = null
        wanted = null
        status = PlaybackStatus("Stopping PhoneEQ…", busy = true)
        return true
    }

    /** False when the stop was already reported, for example because its time limit came first. */
    fun stopped(message: String, confirmed: Boolean): Boolean {
        if (!stopping || !status.busy) return false
        active = null
        status = PlaybackStatus(if (confirmed) message else UNCONFIRMED)
        return true
    }

    /** Android ended the service while it was playing, starting or stopping. */
    fun abandoned() {
        if (!stopping) status = PlaybackStatus("Android stopped PhoneEQ. The EQ is off.")
        else if (status.busy) status = PlaybackStatus(OFF)
        stopping = true
        latest = null
        active = null
        wanted = null
    }

    companion object {
        const val OFF = "PhoneEQ is off."
        const val UNCONFIRMED = "PhoneEQ could not confirm that it stopped. If media stays silent, stop and start Shizuku."

        /** Android ended the app while [playing] was on. The audio helper stops with the app, so the EQ is off. */
        fun interruption(status: PlaybackStatus, playing: String?): PlaybackStatus? =
            if (playing == null || status != PlaybackStatus(OFF)) null
            else PlaybackStatus("PhoneEQ was closed while playing $playing. The EQ is off.")

        /**
         * Android tells players to pause when headphones are disconnected, but may not while an app such as PhoneEQ routes
         * media. True when the listening device in use is gone, so PhoneEQ has to pause playback itself.
         */
        fun lostPrivateOutput(used: Int, privateOutputs: Set<Int>, present: Set<Int>) =
            used in privateOutputs && used !in present
    }
}
