package com.music.bitchord.data.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What [ForkSpotifySync.beginConnect] hands the platform: open [url] in a browser, listen on [redirectUri]. */
data class ForkSpotifyConnectRequest(val url: String, val state: String, val redirectUri: String)

data class ForkSpotifyFeatureStatus(
    val on: Boolean,
    val state: ForkSpotifyGuard.State,
    val pausedUntil: Long,
    val lastRunAt: Long,
    val lastError: String?,
)

/** Everything a settings card shows. */
data class ForkSpotifyStatus(
    val connected: Boolean,
    /** Access was taken back (or the developer app deleted): the listener must connect again. */
    val revoked: Boolean,
    val userName: String?,
    val lastRun: Long,
    val features: Map<ForkSpotifyFeature, ForkSpotifyFeatureStatus>,
    val likedHere: Int,
    val likedOnSpotify: Int,
    val likesWaiting: Int,
    val mirrored: Int,
    val followed: List<ForkSpotifyWebPlaylist>,
    val topFetchedAt: Long,
    val recentCursor: Long,
    val matches: Map<ForkSpotifyMatchStatus, Int>,
)

/**
 * The fork's Spotify Web API features in one place, ported from Prism's `Spotify.kt` (cadence at `:544-575`), shared by
 * the phone and the PC: each wires the five interfaces ([ForkSpotifyHttp] has a default over the app's OkHttp client)
 * and calls [run] from its own scheduler (WorkManager every few hours on the phone, a timer on the PC).
 *
 * Why it needs the listener's own developer app: since February 2026 Spotify's Development Mode allows an app's owner
 * plus 5 hand-added users, needs the owner to have Premium, and answers 403 for the items of playlists the user
 * doesn't own; followed playlists are therefore only listed. Everything here is per account, nothing is shared.
 *
 * Cadence per scheduled [run], each feature behind its own switch (all OFF by default) and its own [ForkSpotifyGuard]:
 * - RECENT every run.
 * - TOP weekly.
 * - PLAYLISTS: a full read when [DAILY_MS] (20 h) passed and the network is unmetered; otherwise only songs matched
 *   since are put in their copies (no Spotify request).
 * - LIKES: the same: a full two-way run daily on unmetered, else [ForkSpotifyLikes.placeMatched].
 * A manual run ([runFeature] with `scheduled = false`) does the full read whatever the network.
 */
class ForkSpotifySync(
    private val tokens: ForkSpotifyTokenStore,
    private val kv: ForkSpotifyKv,
    files: ForkSpotifyFiles,
    private val hands: ForkSpotifyYtHands,
    /** Recent plays to fold into BitChord's stats; the cursor moves only after this returns. */
    private val foldPlays: suspend (List<ForkSpotifyPlay>) -> Unit,
    http: ForkSpotifyHttp = ForkSpotifyOkHttp(),
    private val now: () -> Long = System::currentTimeMillis,
    pause: suspend (Long) -> Unit = { delay(it) },
    private val log: (String) -> Unit = {},
) {
    val api = ForkSpotifyApi(http, tokens, now, pause)
    val cache = ForkSpotifyMatchCache(files, { q -> hands.searchSongs(q) }, now, pause)
    val likes = ForkSpotifyLikes(api, hands, cache, files)
    val playlists = ForkSpotifyPlaylistMirror(api, hands, cache, files)
    val recent = ForkSpotifyRecent(api, kv)
    val top = ForkSpotifyTop(api, files, cache)
    private val guards = ForkSpotifyFeature.entries.associateWith { ForkSpotifyGuard(kv, it, now, log) }
    private val running = ForkSpotifyFeature.entries.associateWith { Mutex() }

    fun guard(f: ForkSpotifyFeature): ForkSpotifyGuard = guards.getValue(f)

    // ---- Connection

    val connected: Boolean get() = tokens.loadTokens() != null && !tokens.revoked
    val userId: String? get() = kv.getString(USER_ID)
    val userName: String? get() = kv.getString(USER_NAME)

    /**
     * Starts a sign-in with the listener's own [clientId]: a fresh verifier and state are kept (in [ForkSpotifyKv])
     * for [finishConnect]. Throws [IllegalArgumentException] for a Client ID that isn't 32 hex characters.
     */
    fun beginConnect(clientId: String): ForkSpotifyConnectRequest {
        require(ForkSpotifyOAuth.validClientId(clientId)) { "a Client ID is 32 hexadecimal characters" }
        val verifier = ForkSpotifyPkce.verifier()
        val state = ForkSpotifyPkce.state()
        kv.putString(PENDING_VERIFIER, verifier)
        kv.putString(PENDING_STATE, state)
        kv.putString(PENDING_CLIENT, clientId.trim())
        val url = ForkSpotifyOAuth.authorizeUrl(clientId, state, ForkSpotifyPkce.challenge(verifier))
        return ForkSpotifyConnectRequest(url, state, ForkSpotifyOAuth.REDIRECT_URI)
    }

    /** The redirect's whole query string: null when it isn't this sign-in's answer (wrong state), else connects. */
    suspend fun finishConnectFromRedirect(query: String?): ForkSpotifyProfile? {
        val expected = kv.getString(PENDING_STATE) ?: return null
        return when (val cb = ForkSpotifyOAuth.parseCallback(query, expected)) {
            is ForkSpotifyOAuth.Callback.Code -> finishConnect(cb.code, expected)
            is ForkSpotifyOAuth.Callback.Refused -> { clearPending(); throw ForkSpotifyError.Forbidden(cb.error) }
            ForkSpotifyOAuth.Callback.WrongState -> null
            ForkSpotifyOAuth.Callback.Invalid -> throw IllegalArgumentException("no code in the redirect")
        }
    }

    /** Swaps [code] for tokens, after holding [state] to the pending sign-in's. Returns the connected account. */
    suspend fun finishConnect(code: String, state: String): ForkSpotifyProfile {
        val expected = kv.getString(PENDING_STATE) ?: throw IllegalStateException("no sign-in in progress")
        check(ForkSpotifyOAuth.constantTimeEquals(state, expected)) { "not this sign-in's answer" }
        val verifier = kv.getString(PENDING_VERIFIER) ?: throw IllegalStateException("no sign-in in progress")
        val clientId = kv.getString(PENDING_CLIENT) ?: throw IllegalStateException("no sign-in in progress")
        val profile = api.exchange(clientId, code, verifier)
        clearPending()
        // Another account than the one the kept data is for: its likes, playlists and history are not this one's.
        // Asked of DATA_USER, which a disconnect keeps (USER_ID goes with the tokens), so a disconnect followed by
        // another account's connect still forgets (audit 2026-11-28 #4).
        val owner = kv.getString(DATA_USER) ?: userId
        if (owner != null && owner != profile.id) forgetData()
        kv.putString(DATA_USER, profile.id)
        kv.putString(USER_ID, profile.id)
        kv.putString(USER_NAME, profile.name)
        guards.values.forEach { it.reset() }
        return profile
    }

    private fun clearPending() {
        kv.putString(PENDING_VERIFIER, null)
        kv.putString(PENDING_STATE, null)
        kv.putString(PENDING_CLIENT, null)
    }

    /**
     * Forgets the tokens. What the features kept stays, tied to the Spotify account it is for, unless [forgetData]:
     * both apps used to forget it on every disconnect, so reconnecting the same account made every mirrored playlist a
     * second time on YouTube Music and folded the last plays into Replay again (audit 2026-11-28 #4). It is forgotten
     * when [finishConnect] sees another account. Copies on YouTube Music stay either way.
     */
    fun disconnect(forgetData: Boolean = false) {
        tokens.saveTokens(null)
        tokens.revoked = false
        clearPending()
        kv.putString(USER_ID, null)
        kv.putString(USER_NAME, null)
        guards.values.forEach { it.reset() }
        if (forgetData) forgetData()
    }

    private fun forgetData() {
        likes.forget(); playlists.forget(); recent.forget(); top.forget(); cache.forget()
        ForkSpotifyFeature.entries.forEach { kv.putString(errKey(it), null); kv.putLong(lastKey(it), 0); kv.putString(ytKey(it), null) }
        kv.putString(DATA_USER, null)
    }

    // ---- Switches

    fun isOn(f: ForkSpotifyFeature): Boolean = kv.getLong(onKey(f), 0) == 1L

    fun setOn(f: ForkSpotifyFeature, on: Boolean) {
        // Turned back on after it stopped for another YouTube Music account: the listener starts over in this one.
        if (on && kv.getString(errKey(f)) == ForkSpotifyError.OTHER_YT_ACCOUNT) {
            when (f) {
                ForkSpotifyFeature.LIKES -> likes.forget()
                ForkSpotifyFeature.PLAYLISTS -> playlists.forget()
                else -> Unit
            }
            kv.putString(ytKey(f), null)
            kv.putString(errKey(f), null)
        }
        kv.putLong(onKey(f), if (on) 1 else 0)
        if (on) guard(f).reset()
    }

    /**
     * The likes and the playlists write to one YouTube Music account: the first run notes which ([ForkSpotifyYtHands.accountKey],
     * hashed), and a later run as another account or brand channel stops with [ForkSpotifyError.OtherYouTubeAccount]
     * instead of marking every copy deleted, sending that account's likes to Spotify and making copies in the wrong
     * library (audit 2026-11-28 #6). An account that can't be told passes, as before.
     */
    private suspend fun checkYtAccount(f: ForkSpotifyFeature) {
        val current = hands.accountKey()?.takeIf { it.isNotBlank() }?.let(::accountHash) ?: return
        when (kv.getString(ytKey(f))) {
            null -> kv.putString(ytKey(f), current)
            current -> Unit
            else -> throw ForkSpotifyError.OtherYouTubeAccount()
        }
    }

    /** The counts shown before "Liked songs both ways" is turned on. */
    suspend fun dryRunLikes(): ForkSpotifyLikesPlan.Counts = likes.dryRun()

    // ---- Running

    /** One scheduled run of every feature that is on, with Prism's cadence. Returns the status after it. */
    suspend fun run(now: Long = this.now(), unmetered: Boolean): ForkSpotifyStatus {
        if (connected) {
            for (f in ForkSpotifyFeature.entries) {
                if (!connected) break
                runFeature(f, now, unmetered, scheduled = true)
            }
            kv.putLong(LAST_RUN, now)
        }
        return status()
    }

    /** Runs [f] once if connected, on and not paused; its guard hears how it went. */
    suspend fun runFeature(f: ForkSpotifyFeature, now: Long = this.now(), unmetered: Boolean = true, scheduled: Boolean = false) =
        running.getValue(f).withLock {
            if (!connected || !isOn(f)) return@withLock
            val guard = guard(f)
            if (!guard.mayRun()) return@withLock
            val daily = !scheduled || unmetered
            try {
                if (f in YT_WRITERS) checkYtAccount(f)
                when (f) {
                    ForkSpotifyFeature.RECENT -> recent.sync(foldPlays)
                    ForkSpotifyFeature.TOP -> if (!scheduled || top.due(now)) top.refresh(now)
                    ForkSpotifyFeature.PLAYLISTS ->
                        if (daily && (!scheduled || now - playlists.state().listedAt >= DAILY_MS)) playlists.refreshAll(userId.orEmpty(), now)
                        else playlists.reapply()
                    ForkSpotifyFeature.LIKES ->
                        if (daily && (!scheduled || now - likes.state().lastRun >= DAILY_MS)) likes.sync(now)
                        else likes.placeMatched()
                }
                guard.succeeded()
                kv.putString(errKey(f), null)
                kv.putLong(lastKey(f), now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ForkSpotifyError.Revoked) {
                log("${f.key}: access taken back")
                tokens.revoked = true
                kv.putString(errKey(f), e.message)
            } catch (e: ForkSpotifyError.NotConnected) {
                kv.putString(errKey(f), e.message)
            } catch (e: ForkSpotifyError.OtherYouTubeAccount) {
                kv.putString(errKey(f), e.message)
            } catch (e: Exception) {
                guard.failed(e)
                kv.putString(errKey(f), "${e.javaClass.simpleName}: ${e.message}")
            }
        }

    /** Songs matched since are put in their copies and liked, without asking Spotify (cheap; any time). */
    suspend fun placeMatched() {
        if (!connected) return
        if (isOn(ForkSpotifyFeature.PLAYLISTS)) running.getValue(ForkSpotifyFeature.PLAYLISTS).withLock { runCatching { checkYtAccount(ForkSpotifyFeature.PLAYLISTS); playlists.reapply() } }
        if (isOn(ForkSpotifyFeature.LIKES)) running.getValue(ForkSpotifyFeature.LIKES).withLock { runCatching { checkYtAccount(ForkSpotifyFeature.LIKES); likes.placeMatched() } }
    }

    fun status(): ForkSpotifyStatus {
        val l = likes.state()
        val p = playlists.state()
        return ForkSpotifyStatus(
            connected = connected, revoked = tokens.revoked, userName = userName, lastRun = kv.getLong(LAST_RUN, 0),
            features = ForkSpotifyFeature.entries.associateWith { f ->
                val g = guard(f)
                ForkSpotifyFeatureStatus(isOn(f), g.state(), g.pausedUntil, kv.getLong(lastKey(f), 0), kv.getString(errKey(f)))
            },
            likedHere = l.likedHere, likedOnSpotify = l.likedOnSpotify, likesWaiting = l.waitingHere.size,
            mirrored = p.entries.values.count { !it.deleted && it.ytPlaylistId != null }, followed = p.followed,
            topFetchedAt = top.items().fetchedAt, recentCursor = recent.cursor, matches = cache.counts(),
        )
    }

    companion object {
        const val DAILY_MS = 20 * 3_600_000L
        private const val USER_ID = "spotify_user_id"
        private const val USER_NAME = "spotify_user_name"
        /** The Spotify account the kept feature data is for; kept across a disconnect (audit 2026-11-28 #4). */
        private const val DATA_USER = "spotify_data_user"
        private val YT_WRITERS = setOf(ForkSpotifyFeature.LIKES, ForkSpotifyFeature.PLAYLISTS)
        private fun ytKey(f: ForkSpotifyFeature) = "spotify_yt_account_${f.key}"

        /** The account key as stored: a hash, so the preferences hold no account id. */
        internal fun accountHash(key: String): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
                .take(12).joinToString("") { "%02x".format(it) }
        private const val LAST_RUN = "spotify_last_run"
        private const val PENDING_VERIFIER = "spotify_pending_verifier"
        private const val PENDING_STATE = "spotify_pending_state"
        private const val PENDING_CLIENT = "spotify_pending_client"
        fun onKey(f: ForkSpotifyFeature) = "spotify_on_${f.key}"
        private fun errKey(f: ForkSpotifyFeature) = "spotify_error_${f.key}"
        private fun lastKey(f: ForkSpotifyFeature) = "spotify_last_${f.key}"
    }
}
