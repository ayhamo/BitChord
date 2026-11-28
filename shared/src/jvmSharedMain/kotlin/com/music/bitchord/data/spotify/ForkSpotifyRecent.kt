package com.music.bitchord.data.spotify

/** One play from Spotify's recently played list, as the platform folds it into BitChord's stats. */
data class ForkSpotifyPlay(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String?,
    /** Epoch ms. */
    val playedAt: Long,
    /** The song's length: Spotify doesn't say how long it was heard, so a play counts as the whole song (estimated). */
    val durationMs: Long,
)

/**
 * "Recent plays", ported from Prism's `SpotifyRecent.kt:21-56`: Spotify's recently played list (its last 50, all
 * the API gives) read at every run, each play handed over once.
 *
 * Prism de-duplicated against its database; BitChord has no import table, so a seen-cursor (the newest `played_at`
 * handed over, in [ForkSpotifyKv]) does it: only plays after it are returned, and the cursor moves only once the
 * platform's [fold] has taken them, so a crash between the two re-delivers rather than loses plays. Plays older than
 * the 50 the API keeps are gone for good; a run every few hours keeps up with ordinary listening.
 */
class ForkSpotifyRecent(private val api: ForkSpotifyApi, private val kv: ForkSpotifyKv) {
    val cursor: Long get() = kv.getLong(CURSOR, 0)

    /** Reads the list once, hands the new plays (oldest first) to [fold], then moves the cursor. Returns them. */
    suspend fun sync(fold: suspend (List<ForkSpotifyPlay>) -> Unit): List<ForkSpotifyPlay> {
        val plays = ForkSpotifyWebApiParse.recentlyPlayed(api.get("/me/player/recently-played", mapOf("limit" to "50")))
        val fresh = newSince(plays, cursor)
        if (fresh.isNotEmpty()) {
            fold(fresh)
            kv.putLong(CURSOR, fresh.maxOf { it.playedAt })
        }
        return fresh
    }

    fun forget() = kv.putLong(CURSOR, 0)

    companion object {
        const val CURSOR = "spotify_recent_cursor"

        /** Of [plays], those after [cursor], oldest first, each (uri, time) once. */
        fun newSince(plays: List<ForkSpotifyRecentPlay>, cursor: Long): List<ForkSpotifyPlay> = plays
            .filter { it.playedAt > cursor }
            .distinctBy { it.track.uri to it.playedAt }
            .sortedBy { it.playedAt }
            .map { ForkSpotifyPlay(it.track.uri, it.track.title, it.track.artist, it.track.album, it.playedAt, it.track.durationMs) }
    }
}
