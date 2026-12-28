package com.superglobalpeq.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yinyangeq.qudelixprobe.AccountLibraryClient
import com.yinyangeq.qudelixprobe.LibraryGrant
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Main-process account copy. Local presets and playback are owned by PlaybackActivity. */
internal class AccountEqs(
    private val grant: AccountLibraryClient.Store,
    private val client: AccountLibraryClient,
    private val worker: Executor,
    private val deliver: Executor,
    private val now: () -> Long,
    private val elapsed: () -> Long,
    /** Runs requests whose result the listener does not need to wait for. */
    private val background: Executor = worker,
) {
    data class Entry(val id: String, val name: String, val text: String?, val matchOmitted: Boolean)
    data class Approval(val challenge: String, val issued: Long) {
        val code get() = challenge.take(8).uppercase(java.util.Locale.ROOT).chunked(4).joinToString(" ")
        val url get() = "${BuildConfig.ACCOUNT_SITE}/companion-link#key=$challenge&at=$issued&app=phone-eq"
    }
    enum class State { UNLINKED, WAITING, LINKED, PAUSED, OFFLINE, ERROR, EXPIRED, CANCELLED, WRONG_APP }

    private var pages: JSONArray? = null
    private var lastCheck: Long? = null
    private var loaded = false
    var observe: (() -> Unit)? = null
    var entries: List<Entry> = emptyList()
        private set
    @Volatile var approval: Approval? = null
        private set
    @Volatile var state = State.UNLINKED
        private set
    var busy = false
        private set
    @Volatile var disconnectUnconfirmed = false
        private set
    @Volatile var hasLink = false
        private set

    fun check(force: Boolean = false) {
        if (busy) return
        // A pending code is always checked, so returning from the approval page shows its result at once.
        if (!force && approval == null && lastCheck?.let { elapsed() - it < 30_000 } == true) return
        run {
            try {
                if (!loaded) {
                    pages = grant.cachedPages()
                    hasLink = grant.linked()
                    loaded = true
                    // The saved copy is usable before the network answers.
                    if (pages != null) publish()
                }
                if (grant.issued() == 0L) return@run
                // The code may have been approved just before it expired, so the server is asked once more before it is dropped.
                val expired = !hasLink && now() - grant.issued() >= 600_000
                if (!hasLink) approval = if (expired) null else Approval(grant.challenge(), grant.issued())
                val secret = grant.secret() ?: throw IOException()
                try {
                    val fresh = client.fetch(secret, pages)
                    if (fresh != null) {
                        grant.verified()
                        grant.storePages(fresh)
                        pages = fresh
                    }
                    hasLink = true
                    approval = null
                    state = State.LINKED
                } catch (failure: AccountLibraryClient.Failure) {
                    state = when (failure.status) {
                        401, 403 -> if (hasLink) {
                            grant.dropCache()
                            pages = null
                            State.PAUSED
                        } else if (expired) {
                            clear()
                            State.EXPIRED
                        } else State.WAITING
                        410 -> {
                            clear()
                            State.CANCELLED
                        }
                        412 -> if (hasLink) State.ERROR else {
                            removeRemote()
                            clear()
                            State.WRONG_APP
                        }
                        409, 429, in 500..599 -> if (expired) State.EXPIRED else State.OFFLINE
                        else -> State.ERROR
                    }
                } catch (_: IOException) {
                    state = if (expired) State.EXPIRED else State.OFFLINE
                }
            } finally {
                lastCheck = elapsed()
            }
        }
    }

    fun startLink() {
        if (busy) return
        run {
            removeRemote()
            clear()
            grant.create()
            lastCheck = null
            approval = Approval(grant.challenge(), grant.issued())
            state = State.WAITING
        }
    }

    fun cancelRequest() {
        if (busy || hasLink || approval == null) return
        run {
            val secret = runCatching { grant.secret() }.getOrNull()
            clear()
            disconnectUnconfirmed = false
            state = State.CANCELLED
            // The browser may have approved the code already. Remove that link too, without holding up a new code.
            if (secret != null) background.execute { runCatching { client.disconnect(secret) } }
        }
    }

    fun disconnect() {
        if (busy) return
        run {
            removeRemote()
            clear()
            state = State.UNLINKED
        }
    }

    private fun removeRemote() {
        disconnectUnconfirmed = false
        try {
            grant.secret()?.let(client::disconnect)
        } catch (_: Exception) {
            disconnectUnconfirmed = true
        }
    }

    private fun clear() {
        grant.clear()
        pages = null
        hasLink = false
        approval = null
        lastCheck = null
    }

    private fun run(action: () -> Unit) {
        busy = true
        observe?.invoke()
        worker.execute {
            try {
                action()
                publish(finished = true)
            } catch (_: Exception) {
                deliver.execute {
                    state = State.ERROR
                    busy = false
                    observe?.invoke()
                }
            }
        }
    }

    /** Sends the current copy to the screen. Runs on the worker. */
    private fun publish(finished: Boolean = false) {
        val byId = linkedMapOf<String, Entry>()
        pages?.let { snapshot ->
            for (p in 0 until snapshot.length()) {
                val eqs = snapshot.getJSONObject(p).getJSONArray("eqs")
                for (i in 0 until eqs.length()) {
                    val eq = eqs.getJSONObject(i)
                    val id = eq.getString("id")
                    byId[id] = Entry(id, eq.getString("name"),
                        if (eq.isNull("text")) null else eq.getString("text"),
                        eq.optBoolean("matchOmitted"))
                }
            }
        }
        val snapshot = byId.values.toList()
        deliver.execute {
            entries = snapshot
            if (finished) busy = false
            observe?.invoke()
        }
    }

    companion object {
        private var current: AccountEqs? = null
        fun get(context: Context): AccountEqs =
            current ?: AccountEqs(
                LibraryGrant(context.applicationContext),
                AccountLibraryClient(BuildConfig.ACCOUNT_SITE, true),
                Executors.newSingleThreadExecutor(),
                Handler(Looper.getMainLooper()).let { handler -> Executor { handler.post(it) } },
                System::currentTimeMillis,
                SystemClock::elapsedRealtime,
                Executors.newSingleThreadExecutor(),
            ).also { current = it }
    }
}
