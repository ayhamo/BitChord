package com.music.bitchord.data.spotify

import com.music.bitchord.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI

/** Why a Spotify request didn't work. Each feature's guard turns these into "not answering", "paused" or "reconnect". */
sealed class ForkSpotifyError(message: String) : IOException(message) {
    class NotConnected : ForkSpotifyError("not connected")

    /** The refresh token was refused (the listener removed access, or the developer app was deleted). */
    class Revoked(why: String) : ForkSpotifyError("access taken back: $why")

    /** Too many requests: not before [retryAfterMs] from now. [quota]: Spotify's daily app quota ("QUOTA_EXCEEDED"). */
    class RateLimited(val retryAfterMs: Long, val quota: Boolean) : ForkSpotifyError("rate limited for ${retryAfterMs / 1000} s")

    /**
     * 403. In Development Mode (February 2026): an account that isn't the developer app's owner or one of its 5 users,
     * an owner whose Premium lapsed, or a followed playlist's items (only owned/collaborative ones are readable).
     */
    class Forbidden(why: String) : ForkSpotifyError("refused: $why")

    class Unavailable(val code: Int, why: String) : ForkSpotifyError("HTTP $code: $why")

    /**
     * The YouTube Music account (or brand channel) signed in now isn't the one the likes' or playlists' state was made
     * in (audit 2026-11-28 #6): running would mark every copy deleted, send that account's likes to Spotify and put new
     * copies in the wrong library. Not a failure of Spotify's, so the guard doesn't count it.
     */
    class OtherYouTubeAccount : ForkSpotifyError(OTHER_YT_ACCOUNT)

    companion object {
        const val OTHER_YT_ACCOUNT = "signed in to another YouTube Music account or channel than this was set up in: " +
            "switch back, or turn it off and on to start over in this one"
    }
}

/** One HTTP answer, as much of it as the API layer reads. */
data class ForkSpotifyHttpResponse(val code: Int, val body: String, val retryAfter: String? = null)

/** The network, kept behind an interface so tests can answer with canned bodies. */
interface ForkSpotifyHttp {
    /** POST an `application/x-www-form-urlencoded` [form] to [url] (the token endpoint). */
    suspend fun postForm(url: String, form: Map<String, String>): ForkSpotifyHttpResponse

    /** [method] (GET or PUT, PUT with an empty body) to [url] with `Authorization: Bearer <bearer>`. */
    suspend fun request(method: String, url: String, bearer: String): ForkSpotifyHttpResponse
}

/** [ForkSpotifyHttp] over the app's shared OkHttp client ([Http.client]), as the canvas providers do. */
class ForkSpotifyOkHttp(private val client: OkHttpClient = Http.client) : ForkSpotifyHttp {
    override suspend fun postForm(url: String, form: Map<String, String>): ForkSpotifyHttpResponse = withContext(Dispatchers.IO) {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        client.newCall(Request.Builder().url(url).post(body).build()).execute().use { r ->
            ForkSpotifyHttpResponse(r.code, r.body?.string().orEmpty(), r.header("Retry-After"))
        }
    }

    override suspend fun request(method: String, url: String, bearer: String): ForkSpotifyHttpResponse = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("Authorization", "Bearer $bearer").apply {
            if (method == "PUT") put(ByteArray(0).toRequestBody(null))
        }.build()
        client.newCall(req).execute().use { r -> ForkSpotifyHttpResponse(r.code, r.body?.string().orEmpty(), r.header("Retry-After")) }
    }
}

/**
 * Where the platform keeps the connection: tokens, the listener's Client ID and the "access taken back" flag. The phone
 * keeps them in its private preferences, the PC in its settings file; neither is ever logged.
 */
interface ForkSpotifyTokenStore {
    fun loadTokens(): ForkSpotifyTokens?
    /** Null clears them (disconnect). */
    fun saveTokens(tokens: ForkSpotifyTokens?)
    var clientId: String
    var revoked: Boolean
}

/**
 * Spotify's Web API for the connected account, ported from Prism's `SpotifyApi.kt:38-139`: the access token added to
 * each request and renewed when it runs out (one refresh at a time under a [Mutex]), a 401 answered by one forced
 * refresh and one retry, requests spaced at least [GAP_MS] apart, a 429's Retry-After honoured by every feature
 * ([quietUntil]), and a refused refresh marked as revoked. Only accounts.spotify.com and api.spotify.com are asked.
 *
 * The spacing and the shared quiet period matter more than usual because a Development Mode app (February 2026) has a
 * small rolling rate limit and, since July 2026, a daily quota whose 429 says "QUOTA_EXCEEDED".
 */
class ForkSpotifyApi(
    private val http: ForkSpotifyHttp,
    private val store: ForkSpotifyTokenStore,
    private val now: () -> Long = System::currentTimeMillis,
    /** Spaces requests (a test passes a no-op). */
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val tokenLock = Mutex()
    private val paceLock = Mutex()
    @Volatile private var lastAt = 0L

    /** No request before this (a 429 said so). */
    @Volatile var quietUntil = 0L
        private set

    /**
     * The code from the redirect, swapped for tokens; returns the account they're for (GET /me).
     *
     * The new tokens are kept only once `/me` has answered (audit 2026-11-28 #7): when it fails (the network, or a 403
     * for an account that isn't on the developer app's user list) the store goes back to what it held before, so the
     * app is never "connected" with no account id, and [ForkSpotifySync.finishConnect]'s account-change check, which
     * needs that id, can't be skipped while another account's state runs on these tokens.
     */
    suspend fun exchange(clientId: String, code: String, verifier: String, redirect: String = ForkSpotifyOAuth.REDIRECT_URI): ForkSpotifyProfile {
        val t = tokenCall(ForkSpotifyOAuth.codeForm(clientId, code, verifier, redirect), keepRefresh = null)
        val before = Triple(store.loadTokens(), store.clientId, store.revoked)
        store.clientId = clientId.trim()
        store.revoked = false
        store.saveTokens(t)
        return try {
            me()
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                store.saveTokens(before.first)
                store.clientId = before.second
                store.revoked = before.third
            }
            throw e
        }
    }

    /** The connected account. */
    suspend fun me(): ForkSpotifyProfile = ForkSpotifyWebApiParse.profile(get("/me"))

    /** A token fit to use: the kept one, or a new one when it's about to run out (or [force]). */
    private suspend fun accessToken(force: Boolean = false): String = tokenLock.withLock {
        if (store.revoked) throw ForkSpotifyError.Revoked("earlier")
        val t = store.loadTokens() ?: throw ForkSpotifyError.NotConnected()
        if (!force && t.expiresAt > now()) return t.access
        val refresh = t.refresh ?: run { store.revoked = true; throw ForkSpotifyError.Revoked("no refresh token") }
        // Not cancellable once sent (audit 2026-11-28 #8): Spotify may rotate the refresh token in its answer and retire
        // the old one, so a worker stopped mid-POST that dropped the answer would leave only a dead token behind
        // (`invalid_grant` at the next refresh, the listener reconnecting).
        val fresh = withContext(NonCancellable) {
            tokenCall(ForkSpotifyOAuth.refreshForm(store.clientId, refresh), keepRefresh = refresh).also(store::saveTokens)
        }
        fresh.access
    }

    private suspend fun tokenCall(form: Map<String, String>, keepRefresh: String?): ForkSpotifyTokens {
        val r = http.postForm(ForkSpotifyOAuth.TOKEN, form)
        if (r.code in 200..299) return ForkSpotifyOAuth.parseTokens(r.body, now(), keepRefresh)
        if (r.code == 429) throw rateLimited(r.retryAfter, r.body)
        val error = ForkSpotifyOAuth.tokenError(r.body)
        if (ForkSpotifyOAuth.isRevoking(error)) {
            // Only a refused refresh takes the connection away; a bad code just fails this sign-in.
            if (form["grant_type"] == "refresh_token") store.revoked = true
            throw ForkSpotifyError.Revoked(error!!)
        }
        throw ForkSpotifyError.Unavailable(r.code, error ?: "token request failed")
    }

    suspend fun get(path: String, query: Map<String, String> = emptyMap()): String = send("GET", url(path, query))

    /** PUT with the query only (Spotify's library takes its uris there). */
    suspend fun put(path: String, query: Map<String, String>): String = send("PUT", url(path, query))

    /** A page's "next" link (already a whole address); refused unless it is on api.spotify.com. */
    suspend fun next(url: String): String {
        val host = runCatching { URI(url).host }.getOrNull()
        require(host == "api.spotify.com" && url.startsWith("https://")) { "not Spotify's API: $host" }
        return send("GET", url)
    }

    private fun url(path: String, query: Map<String, String>): String {
        val q = query.entries.joinToString("&") { (k, v) -> ForkSpotifyOAuth.enc(k) + "=" + ForkSpotifyOAuth.enc(v) }
        return ForkSpotifyOAuth.API + path + if (q.isEmpty()) "" else "?$q"
    }

    private suspend fun send(method: String, url: String, retried: Boolean = false): String {
        pace()
        val token = accessToken()
        val r = http.request(method, url, token)
        return when {
            r.code in 200..299 -> r.body
            // The token ran out early (or was renewed elsewhere): once more with a new one.
            r.code == 401 && !retried -> { accessToken(force = true); send(method, url, retried = true) }
            r.code == 401 -> throw ForkSpotifyError.Revoked("401 after a new token")
            r.code == 429 -> throw rateLimited(r.retryAfter, r.body)
            r.code == 403 -> throw ForkSpotifyError.Forbidden(ForkSpotifyWebApiParse.errorMessage(r.body) ?: "403")
            else -> throw ForkSpotifyError.Unavailable(r.code, ForkSpotifyWebApiParse.errorMessage(r.body).orEmpty())
        }
    }

    private fun rateLimited(header: String?, body: String): ForkSpotifyError.RateLimited {
        val ms = retryAfterMs(header)
        quietUntil = maxOf(quietUntil, now() + ms)
        return ForkSpotifyError.RateLimited(ms, ForkSpotifyWebApiParse.quotaExceeded(body))
    }

    /** At most one request every [GAP_MS], and none while a 429's wait lasts. */
    private suspend fun pace() = paceLock.withLock {
        val wait = quietUntil - now()
        if (wait > 0) throw ForkSpotifyError.RateLimited(wait, false)
        val gap = lastAt + GAP_MS - now()
        if (gap > 0) pause(gap)
        lastAt = now()
    }

    companion object {
        const val GAP_MS = 350L

        /** Retry-After in seconds; a minute without one; held to 1 s .. 1 day. */
        fun retryAfterMs(header: String?): Long = (header?.trim()?.toLongOrNull() ?: 60L).coerceIn(1, 86_400) * 1000
    }
}
