package com.music.bitchord.fork

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.spotify.ForkSpotifyError
import com.music.bitchord.data.spotify.ForkSpotifyFeature
import com.music.bitchord.data.spotify.ForkSpotifyLikesPlan
import com.music.bitchord.data.spotify.ForkSpotifyOAuth
import com.music.bitchord.data.spotify.ForkSpotifyStatus
import com.music.bitchord.data.spotify.ForkSpotifySync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Fork: the phone's side of the Spotify Web API features ([ForkSpotifySync], shared with the PC), ported from
 * Prism's `data/spotify/Spotify.kt` (connect `:145-227`), `LoopbackReceiver.kt` and `SpotifyWorker.kt`.
 *
 * Connect: the listener's own developer app's Client ID starts a PKCE sign-in; Spotify's page opens in a Custom Tab
 * (by its intent extra, no library), and a one-request server on 127.0.0.1:[ForkSpotifyOAuth.PORT] waits up to
 * [WAIT_MS] for the browser to come back with the code. No manifest entry is needed: the page the server answers
 * with links back to the app by an `intent:` URL naming this package's launcher.
 *
 * Background: [ForkSpotifyWorker] every 3 hours (network, battery not low), only while connected with a switch on.
 */
object ForkSpotifyPhone {

    private const val TAG = "BitChordSpotify"
    private const val WAIT_MS = 10 * 60_000L

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val prefs by lazy { app.getSharedPreferences(FORK_SPOTIFY_PREFS, Context.MODE_PRIVATE) }
    private val tokens by lazy { ForkSpotifyPhoneTokens(File(app.noBackupFilesDir, ForkSpotifyPhoneTokens.FILE), prefs) }

    /** Built on first use (it reads nothing heavy, but nothing needs it at launch). */
    val sync: ForkSpotifySync by lazy {
        ForkSpotifySync(
            tokens = tokens,
            kv = ForkSpotifyPhoneKv(prefs),
            files = ForkSpotifyPhoneFiles(File(app.filesDir, "fork-spotify")),
            hands = ForkSpotifyPhoneHands,
            foldPlays = { plays -> ForkSpotifyHistoryImport.foldRecent(app, plays) },
            log = { Log.d(TAG, it) },
        )
    }

    sealed interface Connect {
        data object Idle : Connect
        data object Waiting : Connect
        data class Failed(val message: String) : Connect
    }

    private val _connect = MutableStateFlow<Connect>(Connect.Idle)
    val connect: StateFlow<Connect> = _connect.asStateFlow()

    private val _status = MutableStateFlow<ForkSpotifyStatus?>(null)
    val status: StateFlow<ForkSpotifyStatus?> = _status.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private var waiting: Job? = null
    @Volatile private var receiver: Loopback? = null

    /** From [com.music.bitchord.BitChordApplication.onCreate]: keeps the job scheduled as the state says. */
    fun init(context: Context) {
        app = context.applicationContext
        scope.launch {
            // Someone who never connected nor turned a switch on: no WorkManager, no sync object, no file probes at
            // launch (audit 2026-11-28 #9; upstream keeps WorkManager out of start-up on purpose, DriveBackup.kt:149).
            // Neither can have a job scheduled: [schedule] needs both, and the worker cancels itself when disconnected.
            if (!ForkSpotifyStartup.inUse(File(app.noBackupFilesDir, ForkSpotifyPhoneTokens.FILE).isFile, prefs.all.keys)) return@launch
            runCatching { refresh(); schedule() }.onFailure { Log.w(TAG, "spotify init: ${it.javaClass.simpleName}") }
        }
    }

    /** The Client ID last used (kept after a disconnect, so Reconnect needs no typing). */
    val clientId: String get() = tokens.clientId

    /** Re-reads the status for the settings card (files are read: call off the main thread). */
    fun refresh() { _status.value = runCatching { sync.status() }.getOrNull() }

    fun refreshAsync() { scope.launch { refresh() } }

    // ---- Connect

    /** Starts a sign-in from [context] (an Activity, for the tab). Returns an error to show, or null when it began. */
    fun startConnect(context: Context, clientId: String): String? {
        val id = clientId.trim()
        if (!ForkSpotifyOAuth.validClientId(id)) return "A Client ID is 32 characters, 0-9 and a-f."
        cancelConnect()
        // Remembered while not connected; a connected account keeps refreshing with the ID it was granted under.
        if (!sync.connected) tokens.clientId = id
        val r = runCatching { Loopback(backTo(), ForkSpotifyOAuth.PORT) }.getOrElse {
            return "Port ${ForkSpotifyOAuth.PORT} is busy on this phone. Close other apps signing in to Spotify and try again."
        }
        val request = runCatching { sync.beginConnect(id) }.getOrElse { r.close(); return it.message ?: "Couldn't start" }
        receiver = r
        _connect.value = Connect.Waiting
        waiting = scope.launch {
            try {
                val end = System.currentTimeMillis() + WAIT_MS
                while (true) {
                    val left = end - System.currentTimeMillis()
                    val query = if (left > 0) r.await(left) else null
                    // Only this sign-in's own state: a second Connect closed this socket and set Waiting for its own
                    // (audit 2026-11-28 #14).
                    if (query == null) { if (receiver === r) _connect.value = Connect.Idle; return@launch }
                    val profile = try {
                        sync.finishConnectFromRedirect(query)
                    } catch (e: IllegalArgumentException) {
                        null // no code in it (a stray request): keep waiting
                    }
                    if (profile == null) continue // another sign-in's answer
                    Log.d(TAG, "spotify connected")
                    _connect.value = Connect.Idle
                    refresh()
                    schedule()
                    ForkSpotifyFeature.entries.filter(sync::isOn).forEach { f -> scope.launch { runFeature(f) } }
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "spotify sign-in didn't finish: ${e.javaClass.simpleName}")
                _connect.value = Connect.Failed(
                    when (e) {
                        is ForkSpotifyError.Forbidden ->
                            if (e.message.orEmpty().contains("access_denied")) "You declined on Spotify's page." else "Spotify refused: ${e.message}"
                        is ForkSpotifyError.Unavailable -> "Spotify didn't accept the sign-in (${e.code}). Check the Client ID and that the redirect URI is added to your app."
                        else -> "The sign-in didn't finish: ${e.message ?: e.javaClass.simpleName}"
                    },
                )
            } finally {
                r.close()
                if (receiver === r) receiver = null
            }
        }
        openTab(context, request.url)
        return null
    }

    fun cancelConnect() {
        waiting?.cancel(); waiting = null
        receiver?.close(); receiver = null
        if (_connect.value == Connect.Waiting) _connect.value = Connect.Idle
    }

    fun clearFailure() { if (_connect.value is Connect.Failed) _connect.value = Connect.Idle }

    /** The launcher of this app, by package: what the browser page links back to. */
    private fun backTo() = "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;package=${app.packageName};end"

    /** A browser tab over the app (the Custom Tabs way, by its intent extra: no library needed). */
    private fun openTab(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /**
     * Forgets the tokens; what the features kept stays for the same Spotify account (forgotten when another connects),
     * so reconnecting doesn't make every mirrored playlist again (audit 2026-11-28 #4). The copies on YouTube Music and
     * the plays in Replay stay.
     */
    fun disconnect() {
        cancelConnect()
        scope.launch {
            withContext(NonCancellable) {
                ForkSpotifyWorker.cancel(app)
                sync.disconnect()
                refresh()
            }
        }
    }

    // ---- Switches and runs

    fun setOn(f: ForkSpotifyFeature, on: Boolean) {
        scope.launch {
            sync.setOn(f, on)
            refresh()
            schedule()
            if (on) runFeature(f)
        }
    }

    /** "Liked songs both ways": what turning it on would do, asked of both sides first. */
    suspend fun dryRunLikes(): ForkSpotifyLikesPlan.Counts = withContext(Dispatchers.IO) { sync.dryRunLikes() }

    private suspend fun runFeature(f: ForkSpotifyFeature) {
        runCatching { sync.runFeature(f, scheduled = false) }.onFailure { if (it is CancellationException) throw it }
        refresh()
    }

    /** Every switched-on feature, read in full whatever the network. */
    fun syncNow() {
        if (_busy.value) return
        _busy.value = true
        scope.launch {
            try {
                for (f in ForkSpotifyFeature.entries) if (sync.isOn(f)) runCatching { sync.runFeature(f, scheduled = false) }
            } finally {
                refresh()
                _busy.value = false
            }
        }
    }

    /** The background job: on while connected with a switch on, off otherwise. */
    fun schedule() {
        val wanted = sync.connected && ForkSpotifyFeature.entries.any(sync::isOn)
        if (wanted) ForkSpotifyWorker.schedule(app) else ForkSpotifyWorker.cancel(app)
    }

    internal suspend fun scheduledRun(context: Context) {
        if (!::app.isInitialized) app = context.applicationContext
        val unmetered = runCatching {
            !(context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
        }.getOrDefault(false)
        sync.run(unmetered = unmetered)
        refresh()
    }

    // ---- The loopback redirect (RFC 8252)

    /**
     * A one-request web server on the phone's own 127.0.0.1, open only while a sign-in waits; nothing outside the
     * phone can reach it. Answers /callback with a page linking back to the app, anything else (a favicon) with 404.
     */
    private class Loopback(private val backTo: String, port: Int) : Closeable {
        private val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 4)
        }

        /** The callback's query string, or null on time out or when closed. */
        fun await(timeoutMs: Long): String? {
            val end = System.currentTimeMillis() + timeoutMs
            while (!server.isClosed) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) return null
                server.soTimeout = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val socket = try { server.accept() } catch (_: SocketTimeoutException) { return null } catch (_: Exception) { return null }
                val query = runCatching { serve(socket) }.getOrNull()
                if (query != null) return query
            }
            return null
        }

        private fun serve(socket: Socket): String? = socket.use { s ->
            s.soTimeout = 5_000
            val line = s.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine() ?: return null
            val parts = line.split(" ")
            val target = if (parts.size >= 2 && parts[0] == "GET") parts[1] else null
            val path = target?.substringBefore('?')
            val out = s.getOutputStream()
            if (target == null || path?.endsWith("/callback") != true) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return null
            }
            val page = """<!doctype html><meta name="viewport" content="width=device-width"><title>BitChord</title>
                |<body style="font-family:sans-serif;background:#111;color:#eee;text-align:center;padding:48px 16px">
                |<p>Spotify answered. You can go back to BitChord.</p><p><a style="color:#9cf" href="$backTo">Back to BitChord</a></p>
                |<script>setTimeout(function(){location.replace("$backTo")},300)</script></body>""".trimMargin()
            val bytes = page.toByteArray(Charsets.UTF_8)
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.write(bytes)
            out.flush()
            if (target.contains('?')) target.substringAfter('?') else ""
        }

        override fun close() { runCatching { server.close() } }
    }
}

/** Whether the Spotify features need anything at launch (audit 2026-11-28 #9). */
internal object ForkSpotifyStartup {
    /** [tokenFile]: the sealed tokens exist (connected, or revoked and waiting for a reconnect); [prefKeys]: the store's keys. */
    fun inUse(tokenFile: Boolean, prefKeys: Collection<String>): Boolean {
        val switch = ForkSpotifySync.onKey(ForkSpotifyFeature.RECENT).removeSuffix(ForkSpotifyFeature.RECENT.key)
        return tokenFile || prefKeys.any { it.startsWith(switch) }
    }
}

/** The Spotify features' background job (Prism's `SpotifyWorker`). Each feature decides how often it really asks. */
class ForkSpotifyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!ForkSpotifyPhone.sync.connected) { cancel(applicationContext); return Result.success() }
        runCatching { ForkSpotifyPhone.scheduledRun(applicationContext) }
            .onFailure { if (it is CancellationException) throw it }
        return Result.success()
    }

    companion object {
        private const val NAME = "spotify_sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ForkSpotifyWorker>(3, TimeUnit.HOURS).setConstraints(constraints).build(),
            )
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(NAME) }
    }
}
