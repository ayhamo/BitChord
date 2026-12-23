package com.music.bitchord.data.spotify

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Spotify's top songs and artists by its three time ranges, as last read. */
@Serializable
data class ForkSpotifyTopItems(
    val fetchedAt: Long = 0,
    val tracks: Map<String, List<ForkSpotifyWebTrack>> = emptyMap(),
    val artists: Map<String, List<ForkSpotifyTopArtist>> = emptyMap(),
)

/**
 * "Top songs and artists", ported from Prism's `SpotifyTop.kt:28-114`: Spotify's own measure of the listener's taste
 * over about four weeks, six months and a year, read when connected and then weekly ([due]), kept in [FILE]. Prism fed
 * it to its mixes as weighted plays; here it is exposed as lists plus [weight]/[songWeights]/[artistWeights] for
 * whatever the platform wants to seed with it. Never counted as plays in stats (it isn't plays).
 */
class ForkSpotifyTop(private val api: ForkSpotifyApi, private val files: ForkSpotifyFiles, private val cache: ForkSpotifyMatchCache? = null) {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cached: ForkSpotifyTopItems? = null

    fun items(): ForkSpotifyTopItems = cached ?: (files.read(FILE)?.let {
        runCatching { json.decodeFromString(ForkSpotifyTopItems.serializer(), it) }.getOrNull()
    } ?: ForkSpotifyTopItems()).also { cached = it }

    fun tracks(range: String): List<ForkSpotifyWebTrack> = items().tracks[range].orEmpty()
    fun artists(range: String): List<ForkSpotifyTopArtist> = items().artists[range].orEmpty()

    /** Old enough to read again (a week). */
    fun due(now: Long) = now - items().fetchedAt >= WEEK_MS

    suspend fun refresh(now: Long): ForkSpotifyTopItems {
        val tracks = LinkedHashMap<String, List<ForkSpotifyWebTrack>>()
        val artists = LinkedHashMap<String, List<ForkSpotifyTopArtist>>()
        for (range in RANGES) {
            tracks[range] = ForkSpotifyWebApiParse.topTracks(api.get("/me/top/tracks", mapOf("time_range" to range, "limit" to "50")))
            artists[range] = ForkSpotifyWebApiParse.topArtists(api.get("/me/top/artists", mapOf("time_range" to range, "limit" to "50")))
        }
        val top = ForkSpotifyTopItems(now, tracks, artists)
        // Lined up for matching like any other Spotify song, so a platform can offer them once matched.
        cache?.remember(tracks.values.flatten())
        files.write(FILE, json.encodeToString(ForkSpotifyTopItems.serializer(), top))
        cached = top
        return top
    }

    fun forget() { files.delete(FILE); cached = null }

    companion object {
        const val FILE = "spotify_top.json"
        val RANGES = listOf("short_term", "medium_term", "long_term")
        private val RANGE_WEIGHT = mapOf("short_term" to 3, "medium_term" to 2, "long_term" to 1)
        const val WEEK_MS = 7 * 86_400_000L
        /** What one counted play stands for, so the top weighs like plays do (by time heard). */
        const val AVERAGE_PLAY_MS = 200_000L

        /** A place in a range's top as plays: the top of the last four weeks as 12, the 50th of the year as 1. */
        fun weight(range: String, rank: Int, of: Int): Int {
            val w = RANGE_WEIGHT[range] ?: 1
            return Math.round(w * 4 * (1.0 - rank.toDouble() / of.coerceAtLeast(1))).toInt().coerceAtLeast(1)
        }

        /** Each song's plays over the three ranges, by song key. */
        fun songWeights(top: ForkSpotifyTopItems): Map<String, Int> {
            val out = LinkedHashMap<String, Int>()
            top.tracks.forEach { (range, list) -> list.forEachIndexed { i, t -> out.merge(ForkSpotifyKeys.key(t), weight(range, i, list.size), Int::plus) } }
            return out
        }

        /** Each artist's plays over the three ranges, most first. */
        fun artistWeights(top: ForkSpotifyTopItems): List<Pair<ForkSpotifyTopArtist, Int>> {
            val out = LinkedHashMap<String, Pair<ForkSpotifyTopArtist, Int>>()
            top.artists.forEach { (range, list) ->
                list.forEachIndexed { i, a ->
                    val k = ForkSpotifyKeys.norm(a.name)
                    val w = weight(range, i, list.size)
                    out[k] = out[k]?.let { (old, n) -> old.copy(image = old.image ?: a.image) to n + w } ?: (a to w)
                }
            }
            return out.values.sortedByDescending { it.second }
        }
    }
}
