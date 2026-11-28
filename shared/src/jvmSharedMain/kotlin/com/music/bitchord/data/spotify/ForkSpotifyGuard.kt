package com.music.bitchord.data.spotify

/** The Spotify Web API features, each with its own switch, guard and status line. */
enum class ForkSpotifyFeature(val key: String) {
    RECENT("recent"), TOP("top"), PLAYLISTS("playlists"), LIKES("likes");
}

/**
 * A small key-value store the platform supplies (the phone's preferences, the PC's settings). Removing a value is
 * writing 0 / null.
 */
interface ForkSpotifyKv {
    fun getLong(key: String, default: Long = 0L): Long
    fun putLong(key: String, value: Long)
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

/**
 * One feature's kill switch, ported from Prism's `SpotifyGuard.kt:19-85`: a failure counts, a success clears the
 * count, and [LIMIT] failures in a row pause the feature for a day, so a broken Spotify (or a lapsed Development Mode
 * app: the owner's Premium ended, the account isn't one of the app's 5 users) is not asked again and again. A 429
 * pauses it until Spotify's Retry-After. Kept in [ForkSpotifyKv] so a restart doesn't reset it.
 */
class ForkSpotifyGuard(
    private val kv: ForkSpotifyKv,
    val feature: ForkSpotifyFeature,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    enum class State { OK, NOT_ANSWERING, PAUSED }

    private fun k(name: String) = "spotify_guard_${feature.key}_$name"

    val failures: Int get() = kv.getLong(k("failures"), 0).toInt()
    val pausedUntil: Long get() = kv.getLong(k("paused_until"), 0)

    /** The feature may ask Spotify now. */
    fun mayRun(): Boolean = pausedUntil <= now()

    fun state(): State = when {
        pausedUntil > now() -> State.PAUSED
        failures > 0 -> State.NOT_ANSWERING
        else -> State.OK
    }

    fun succeeded() {
        if (failures != 0) kv.putLong(k("failures"), 0)
        if (pausedUntil != 0L) kv.putLong(k("paused_until"), 0)
    }

    /** A run failed with [e]. Returns true when that paused the feature. */
    fun failed(e: Throwable): Boolean = when (e) {
        is ForkSpotifyError.RateLimited -> {
            kv.putLong(k("paused_until"), now() + e.retryAfterMs)
            log("${feature.key}: rate limited, quiet for ${e.retryAfterMs / 1000} s${if (e.quota) " (quota)" else ""}")
            true
        }
        else -> {
            val n = failures + 1
            if (n >= LIMIT) {
                kv.putLong(k("paused_until"), now() + DAY_MS)
                kv.putLong(k("failures"), 0)
                log("${feature.key}: $n failures in a row, paused for a day (last: ${e.javaClass.simpleName}: ${e.message})")
                true
            } else {
                kv.putLong(k("failures"), n.toLong())
                log("${feature.key}: failed ($n of $LIMIT): ${e.javaClass.simpleName}: ${e.message}")
                false
            }
        }
    }

    /** Disconnect, or the listener turning the feature off and on again. */
    fun reset() {
        kv.putLong(k("failures"), 0)
        kv.putLong(k("paused_until"), 0)
    }

    companion object {
        const val LIMIT = 5
        const val DAY_MS = 86_400_000L
    }
}
