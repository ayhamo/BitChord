package com.music.bitchord.desktop

import com.music.bitchord.data.spotify.ForkSpotifyFeature
import com.music.bitchord.data.spotify.ForkSpotifyLikesPlan
import com.music.bitchord.data.spotify.ForkSpotifyOAuth
import com.music.bitchord.data.spotify.ForkSpotifyStatus
import com.music.bitchord.data.spotify.ForkSpotifySync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Fork: the PC's side of the Spotify Web API features (the listener's own developer app; shared core
 * `data/spotify/ForkSpotifySync`): the one [ForkSpotifySync], the loopback sign-in, and the timer.
 *
 * - Connect opens Spotify's authorize page in the default browser and listens on exactly the redirect the
 *   listener registered, `http://127.0.0.1:43827/callback`, bound to the loopback address only, for up to
 *   [CONNECT_WINDOW_MS]. A request that isn't `/callback`, or carries another sign-in's `state`, is answered and
 *   ignored, so a stray tab or an old redirect can't end the wait or connect another account.
 * - The timer: every [CHECK_MS] it looks whether [RUN_EVERY_MS] (3 h) passed since the last scheduled run, and runs
 *   when connected and some feature is on. Measured from the stored last run, so sleep and restarts don't reset it.
 *   A PC counts as unmetered (the core's daily full reads are allowed).
 */
internal object ForkSpotifyWebPc {

    private const val CONNECT_WINDOW_MS = 10 * 60_000L
    private const val RUN_EVERY_MS = 3 * 3_600_000L
    private const val CHECK_MS = 15 * 60_000L
    private const val FIRST_LOOK_MS = 90_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val installed = AtomicBoolean(false)

    val sync: ForkSpotifySync by lazy {
        ForkSpotifySync(
            tokens = ForkSpotifyWebStore.Tokens,
            kv = ForkSpotifyWebStore.Kv,
            files = ForkSpotifyWebStore.Files,
            hands = ForkSpotifyWebHands,
            foldPlays = ForkSpotifyWebFold::foldRecent,
            log = { DesktopTrackLog.log("spotify web: $it") },
        )
    }

    private val _status = MutableStateFlow<ForkSpotifyStatus?>(null)
    val status: StateFlow<ForkSpotifyStatus?> = _status.asStateFlow()

    /** Waiting for the browser's redirect. */
    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    /** A run (scheduled or Sync now) or an import in progress. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** The last thing worth telling the listener (a connect's outcome, an import's counts). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    @Volatile private var connectJob: Job? = null
    @Volatile private var server: ServerSocket? = null

    /** Once at app start: reads the status and starts the timer. */
    fun install() {
        if (!installed.compareAndSet(false, true)) return
        scope.launch {
            refresh()
            delay(FIRST_LOOK_MS)
            while (true) {
                runCatching { tick() }.onFailure { if (it is CancellationException) throw it; DesktopTrackLog.log("spotify web: ${it.message}") }
                delay(CHECK_MS)
            }
        }
    }

    private suspend fun tick() {
        val s = sync
        if (!s.connected || ForkSpotifyFeature.entries.none(s::isOn)) return
        val last = s.status().lastRun
        if (System.currentTimeMillis() - last < RUN_EVERY_MS) return
        _busy.value = true
        try {
            _status.value = s.run(unmetered = true)
        } finally {
            _busy.value = false
        }
    }

    fun refresh() {
        _status.value = runCatching { sync.status() }.getOrNull()
    }

    // ---- Connecting

    /** Throws [IllegalArgumentException] for a Client ID that isn't 32 hex characters (the field checks first). */
    fun connect(clientId: String) {
        cancelConnect()
        val request = sync.beginConnect(clientId)
        ForkSpotifyWebStore.draftClientId = clientId
        val socket = ServerSocket(ForkSpotifyOAuth.PORT, 8, InetAddress.getByName("127.0.0.1"))
        server = socket
        _connecting.value = true
        _message.value = null
        connectJob = scope.launch {
            try {
                if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    error("This desktop cannot open a browser; open the link from the log")
                }
                Desktop.getDesktop().browse(URI(request.url))
                _message.value = listen(socket)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (server === socket) _message.value = "Could not connect: ${e.message}"
            } finally {
                runCatching { socket.close() }
                if (server === socket) { server = null; _connecting.value = false }
                refresh()
            }
        }
    }

    fun cancelConnect() {
        val socket = server
        server = null
        runCatching { socket?.close() }
        connectJob?.cancel()
        connectJob = null
        _connecting.value = false
    }

    /** Answers redirects until this sign-in's own one arrives or the window closes; returns what to show. */
    private suspend fun listen(socket: ServerSocket): String {
        val deadline = System.currentTimeMillis() + CONNECT_WINDOW_MS
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return "Sign-in timed out after 10 minutes"
            socket.soTimeout = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val client = try { socket.accept() } catch (_: SocketTimeoutException) { return "Sign-in timed out after 10 minutes" }
            client.use { c ->
                c.soTimeout = 10_000
                val target = runCatching { requestTarget(c) }.getOrNull().orEmpty()
                val path = target.substringBefore('?')
                if (path != "/callback") {
                    reply(c, 404, "Not here", "BitChord is waiting for Spotify's sign-in on this address.")
                    return@use
                }
                val query = target.substringAfter('?', "")
                try {
                    val profile = sync.finishConnectFromRedirect(query)
                    if (profile == null) {
                        reply(c, 400, "Not this sign-in", "This answer belongs to another sign-in. Use the newest Spotify tab.")
                        return@use
                    }
                    reply(c, 200, "Connected", "BitChord is connected to Spotify. You can close this tab.")
                    return "Connected as ${profile.name}"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reply(c, 400, "Not connected", "Spotify did not connect. You can close this tab and try again in BitChord.")
                    return "Could not connect: ${e.message}"
                }
            }
        }
    }

    /** The request line's target (`/callback?code=…&state=…`); the headers are read past and dropped. */
    private fun requestTarget(c: Socket): String? {
        val reader = BufferedReader(InputStreamReader(c.getInputStream(), StandardCharsets.ISO_8859_1))
        val line = reader.readLine() ?: return null
        var headers = 0
        while (headers++ < 100) { val h = reader.readLine() ?: break; if (h.isEmpty()) break }
        val parts = line.split(' ')
        if (parts.size < 2 || parts[0] != "GET") return null
        return parts[1]
    }

    /** A fixed page: nothing from the request is echoed into it. */
    private fun reply(c: Socket, code: Int, title: String, text: String) = runCatching {
        val reason = when (code) { 200 -> "OK"; 404 -> "Not Found"; else -> "Bad Request" }
        val body = "<!doctype html><html><head><meta charset=\"utf-8\"><title>BitChord · $title</title>" +
            "<style>body{font-family:system-ui,sans-serif;background:#111;color:#eee;display:flex;align-items:center;" +
            "justify-content:center;height:100vh;margin:0}div{max-width:28em;text-align:center}h1{font-size:1.3em}</style>" +
            "</head><body><div><h1>$title</h1><p>$text</p></div></body></html>"
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        c.getOutputStream().apply { write(head.toByteArray(StandardCharsets.ISO_8859_1)); write(bytes); flush() }
    }

    // ---- Switches and runs

    /**
     * Forgets the tokens; what the features kept stays for the same account (the core forgets it when another account
     * connects), and the Replay import's seen list always stays, as on the phone. Both used to go on every disconnect, so
     * reconnecting made every mirrored playlist again and counted the last 50 plays (and a re-imported download) twice
     * in Replay (audit 2026-11-28 #4).
     */
    fun disconnect() {
        cancelConnect()
        sync.disconnect()
        _message.value = null
        refresh()
    }

    /** Turning a feature on runs it once now, as the phone queues a run. */
    fun setOn(f: ForkSpotifyFeature, on: Boolean) {
        sync.setOn(f, on)
        refresh()
        if (on) launchRun { sync.runFeature(f, unmetered = true, scheduled = false) }
    }

    suspend fun dryRunLikes(): ForkSpotifyLikesPlan.Counts = sync.dryRunLikes()

    /** Every feature that is on, the full read whatever was due. */
    fun syncNow() = launchRun {
        ForkSpotifyFeature.entries.filter(sync::isOn).forEach { sync.runFeature(it, unmetered = true, scheduled = false) }
    }

    /** "Import Spotify data download": [file] is a zip or one JSON file from Spotify's privacy page. */
    fun importDownload(file: java.io.File) = launchRun {
        val (parsed, r) = ForkSpotifyWebFold.importFile(file)
        _message.value = if (parsed.plays.isEmpty()) {
            "No listening history in ${file.name}"
        } else {
            "Imported ${r.imported} plays (${r.countedPlays} counted, ${r.minutes} min) into Replay" +
                (if (r.duplicates > 0) "; ${r.duplicates} already there" else "") +
                (if (r.skipped > 0) "; ${r.skipped} skipped (empty or older than 3 years)" else "")
        }
    }

    private fun launchRun(block: suspend () -> Unit) = scope.launch {
        _busy.value = true
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _message.value = "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            _busy.value = false
            refresh()
        }
    }
}
