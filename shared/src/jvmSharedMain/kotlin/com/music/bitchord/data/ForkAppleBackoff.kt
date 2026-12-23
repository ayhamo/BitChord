package com.music.bitchord.data

import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Fork: one pause for every Apple request after Apple says "too many" (bug check of 2026-12-02, after the
 * browser extension saw 429s at about 800 lookups in 20 minutes).
 *
 * Before this, each Apple caller (canvas, Apple's analysis, Best Mix's lookups, artist art and photos, the
 * iTunes catalogue check, PaxSenix lyrics, Navidrome's artist pictures) kept asking after a 429: the next
 * song, row or artist went out at once, and a canvas search tried up to 11 more hits while refused. Now a
 * 429 (or iTunes Search's 403, its own rate-limit answer) stops every Apple request for [FIRST_MS], the
 * pause doubles on each 429 after one, up to [MOST_MS], and the first good answer brings it back to
 * [FIRST_MS], as the extension does. A request during the pause gets a 429 back without going out, so
 * every caller treats it as the failed lookup it already handles (asked again later, never a cached miss).
 *
 * Covered by [interceptor] on `Http`'s shared OkHttp client (phone and PC) and, for the PC's canvas and
 * Apple analysis on `java.net.http`, by [open]/[report] in `DesktopCanvasSources`. Apple's media hosts
 * (artwork on mzstatic, previews) aren't counted.
 */
object ForkAppleBackoff {
    const val FIRST_MS = 5 * 60_000L
    const val MOST_MS = 60 * 60_000L

    /** For tests. */
    @Volatile
    var clock: () -> Long = System::currentTimeMillis

    private var until = 0L
    private var step = FIRST_MS

    fun isApple(host: String?): Boolean = when (host?.lowercase()) {
        "itunes.apple.com", "music.apple.com", "amp-api.music.apple.com", "amp-api-edge.music.apple.com" -> true
        else -> false
    }

    /** True when Apple may be asked now. */
    @Synchronized
    fun open(): Boolean = clock() >= until

    /** When the pause ends (0 when there is none). */
    @Synchronized
    fun pausedUntil(): Long = if (clock() < until) until else 0L

    /** An answer from [host] with [code]: a rate limit starts (or lengthens) the pause, a good answer resets it. */
    @Synchronized
    fun report(host: String?, code: Int) {
        if (!isApple(host)) return
        val now = clock()
        when {
            code == 429 || (code == 403 && host.equals("itunes.apple.com", ignoreCase = true)) -> {
                // answers to requests sent before the pause began don't lengthen it again
                if (now < until) return
                until = now + step
                DebugLog.d(TAG, "Apple said too many (HTTP $code): no Apple requests for ${step / 60_000} min")
                step = minOf(step * 2, MOST_MS)
            }
            code in 200..299 -> step = FIRST_MS
        }
    }

    /** Back to no pause. For tests. */
    @Synchronized
    fun reset() {
        until = 0L
        step = FIRST_MS
    }

    val interceptor = Interceptor { chain ->
        val request = chain.request()
        val host = request.url.host
        if (!isApple(host)) return@Interceptor chain.proceed(request)
        if (!open()) {
            return@Interceptor Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Apple paused after a rate limit (ForkAppleBackoff)")
                .body("".toResponseBody(null))
                .build()
        }
        chain.proceed(request).also { report(host, it.code) }
    }

    private const val TAG = "ForkAppleBackoff"
}
