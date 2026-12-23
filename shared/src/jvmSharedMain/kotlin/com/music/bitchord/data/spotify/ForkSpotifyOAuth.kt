package com.music.bitchord.data.spotify

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PKCE (RFC 7636) for the fork's Spotify Web API connection, ported from Prism's `SpotifyAuth.kt:19-35`.
 *
 * The app keeps a random verifier and sends only its SHA-256 (the challenge) to Spotify's authorize page; the code
 * that comes back is worth nothing without the verifier, so no client secret is ever shipped in the phone or PC app.
 *
 * Why the listener brings their own Client ID: since Spotify's February 2026 Development Mode rules an app that isn't
 * extended-quota is limited to its owner plus 5 users added by hand in the dashboard, and the owner must have Premium.
 * A shared BitChord app would therefore work for nobody but its owner, so each listener registers their own app and
 * pastes its Client ID ([ForkSpotifyOAuth.validClientId]).
 */
object ForkSpotifyPkce {
    private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private val random = SecureRandom()

    /** A verifier of [length] characters (43 to 128 of the unreserved ones RFC 7636 allows); 64 by default. */
    fun verifier(length: Int = 64): String {
        require(length in 43..128)
        return buildString(length) { repeat(length) { append(CHARS[random.nextInt(CHARS.length)]) } }
    }

    /** S256: base64url (no padding) of the verifier's SHA-256. */
    fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** 16 random bytes for one sign-in, checked when Spotify comes back so another page can't hand the app a code. */
    fun state(): String = ByteArray(16).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
}

/**
 * Tokens from Spotify's token endpoint. [expiresAt] is this device's clock when the access token should be treated as
 * expired: 60 s before Spotify's own `expires_in`, so a request never leaves with a token about to run out.
 */
@Serializable
data class ForkSpotifyTokens(val access: String, val refresh: String?, val expiresAt: Long, val scope: String = "")

/**
 * Spotify's Authorization Code with PKCE flow, ported from Prism's `SpotifyAuth.kt:44-140`.
 *
 * The redirect is a loopback address with a fixed port. Spotify's rules allow `http://127.0.0.1` without a port, but
 * its dashboard refused that as "not secure" (Prism owner, 2026-11-02) while accepting one with a port; custom schemes
 * are refused for new apps. The platform opens a one-shot listener on [PORT] (phone) or the same port on the PC.
 */
object ForkSpotifyOAuth {
    const val AUTHORIZE = "https://accounts.spotify.com/authorize"
    const val TOKEN = "https://accounts.spotify.com/api/token"
    const val API = "https://api.spotify.com/v1"

    /** High and unassigned, so another app is unlikely to hold it. */
    const val PORT = 43827

    /** What the listener registers in their developer app's dashboard, exactly. */
    const val REDIRECT_URI = "http://127.0.0.1:$PORT/callback"

    /**
     * Prism's six scopes: recently played (history), top items (taste), the listener's playlists (read, owned and
     * collaborative), Liked Songs (read, and save for "Liked songs both ways"). Nothing that controls playback or
     * changes Spotify playlists.
     */
    val SCOPES = listOf(
        "user-read-recently-played", "user-top-read", "playlist-read-private", "playlist-read-collaborative",
        "user-library-read", "user-library-modify",
    )

    private val CLIENT_ID = Regex("[0-9a-fA-F]{32}")

    /** A Client ID as the dashboard shows it: 32 hexadecimal characters. */
    fun validClientId(id: String): Boolean = CLIENT_ID.matches(id.trim())

    fun authorizeUrl(clientId: String, state: String, challenge: String, redirect: String = REDIRECT_URI, scopes: List<String> = SCOPES): String =
        AUTHORIZE + "?" + query(
            "client_id" to clientId.trim(), "response_type" to "code", "redirect_uri" to redirect,
            "code_challenge_method" to "S256", "code_challenge" to challenge, "state" to state,
            "scope" to scopes.joinToString(" "),
        )

    /** The token request's form fields for the code Spotify sent back (PKCE: no secret). */
    fun codeForm(clientId: String, code: String, verifier: String, redirect: String = REDIRECT_URI): Map<String, String> = linkedMapOf(
        "grant_type" to "authorization_code", "code" to code, "redirect_uri" to redirect,
        "client_id" to clientId.trim(), "code_verifier" to verifier,
    )

    /** The refresh request's form fields (PKCE: the Client ID, no secret). */
    fun refreshForm(clientId: String, refresh: String): Map<String, String> = linkedMapOf(
        "grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to clientId.trim(),
    )

    /** What came back to the redirect. */
    sealed interface Callback {
        data class Code(val code: String) : Callback
        /** The listener said no, or Spotify refused ([error] as Spotify names it: "access_denied"...). */
        data class Refused(val error: String) : Callback
        /** Not this sign-in's answer (another state, or none): ignored. */
        data object WrongState : Callback
        data object Invalid : Callback
    }

    /** Reads the redirect's query string ("code=...&state=..."), held to [expectedState]. */
    fun parseCallback(query: String?, expectedState: String): Callback {
        val q = parseQuery(query.orEmpty())
        val state = q["state"]
        // The state is checked first: an error from another page isn't this sign-in's either.
        if (state == null || !constantTimeEquals(state, expectedState)) return Callback.WrongState
        q["error"]?.let { return Callback.Refused(it) }
        val code = q["code"]?.takeIf { it.isNotBlank() } ?: return Callback.Invalid
        return Callback.Code(code)
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The token endpoint's answer. A refresh may come without a new refresh token: then [keepRefresh] stays (Spotify:
     * "keep using the existing one").
     */
    fun parseTokens(body: String, now: Long, keepRefresh: String? = null): ForkSpotifyTokens {
        val o = json.parseToJsonElement(body).jsonObject
        val access = o["access_token"]?.jsonPrimitive?.contentOrNull ?: throw IllegalArgumentException("no access token")
        val expires = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
        val refresh = o["refresh_token"]?.jsonPrimitive?.contentOrNull ?: keepRefresh
        return ForkSpotifyTokens(access, refresh, now + (expires - 60).coerceAtLeast(30) * 1000, o["scope"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }

    /** The token endpoint's error code ("invalid_grant": the refresh token was taken back or ran out). */
    fun tokenError(body: String): String? =
        runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull()

    /** Errors that mean the grant is gone for good: the listener removed access, or the developer app was deleted. */
    fun isRevoking(error: String?): Boolean = error == "invalid_grant" || error == "invalid_client" || error == "unauthorized_client"

    fun query(vararg pairs: Pair<String, String>): String = pairs.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun parseQuery(q: String): Map<String, String> = q.removePrefix("?").split("&").filter { it.isNotEmpty() }.associate { part ->
        val i = part.indexOf('=')
        val k = if (i < 0) part else part.substring(0, i)
        val v = if (i < 0) "" else part.substring(i + 1)
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }

    fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
}
