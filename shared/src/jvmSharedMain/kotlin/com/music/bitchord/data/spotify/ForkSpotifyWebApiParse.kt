package com.music.bitchord.data.spotify

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * A Spotify track as the Web API features keep it: what matching needs (the ISRC above all) and what a list shows.
 * Named apart from the web-player [SpotifyTrack] in this package, which comes from a different (GraphQL) source.
 */
@Serializable
data class ForkSpotifyWebTrack(
    val uri: String,
    val title: String,
    /** Its artists in Spotify's order; the first is the main one. */
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long = 0,
    val isrc: String? = null,
    val explicit: Boolean = false,
    val image: String? = null,
) {
    val artist: String get() = artists.firstOrNull().orEmpty()
}

data class ForkSpotifyProfile(val id: String, val name: String)
data class ForkSpotifyRecentPlay(val track: ForkSpotifyWebTrack, val playedAt: Long)
data class ForkSpotifySavedTrack(val track: ForkSpotifyWebTrack, val addedAt: Long)

@Serializable
data class ForkSpotifyTopArtist(val name: String, val image: String? = null)

@Serializable
data class ForkSpotifyWebPlaylist(
    val id: String,
    val name: String,
    val ownerId: String,
    val collaborative: Boolean = false,
    val snapshot: String = "",
    val image: String? = null,
    val total: Int = 0,
    val description: String = "",
    /** Its owner as Spotify shows them ("Lofi Girl", "Spotify"); the id when they have no name. */
    val ownerName: String = "",
)

/** One page of a Spotify list and where the next one is (null: the last). */
data class ForkSpotifyPage<T>(val items: List<T>, val next: String?, val total: Int = items.size)

/**
 * Readers for the Web API's answers, ported from Prism's `SpotifyParse.kt:63-169` (November 2026 shapes).
 *
 * Fields Spotify deprecated (popularity, markets, previews) aren't read. Since February 2026 a playlist's entries
 * carry the track under "item" and the playlist's count under "items"; "track"/"tracks" are still read for older
 * answers. Episodes and local files are left out: there is nothing to match them to.
 */
object ForkSpotifyWebApiParse {
    private val json = Json { ignoreUnknownKeys = true }

    private fun obj(body: String) = json.parseToJsonElement(body).jsonObject
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.o(k: String) = this[k]?.takeIf { it !is JsonNull } as? JsonObject
    private fun JsonObject.arr(k: String) = (this[k]?.takeIf { it !is JsonNull } as? JsonArray).orEmpty()
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

    fun time(s: String?): Long = s?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

    /** The biggest picture is listed first; a mid-sized one is enough for a list. */
    private fun image(images: List<JsonElement>): String? =
        images.mapNotNull { it as? JsonObject }.let { list -> (list.getOrNull(1) ?: list.firstOrNull())?.str("url") }

    fun profile(body: String): ForkSpotifyProfile {
        val o = obj(body)
        val id = o.str("id") ?: throw IllegalArgumentException("no user id")
        return ForkSpotifyProfile(id, o.str("display_name")?.takeIf { it.isNotBlank() } ?: id)
    }

    /** A track object; null for an episode, a local file or a track without a name. */
    fun track(e: JsonElement?): ForkSpotifyWebTrack? {
        val o = e?.takeIf { it !is JsonNull } as? JsonObject ?: return null
        if (o.str("type") != null && o.str("type") != "track") return null
        if (o.bool("is_local") == true) return null
        val uri = o.str("uri")?.takeIf { it.startsWith("spotify:track:") } ?: return null
        val title = o.str("name")?.takeIf { it.isNotBlank() } ?: return null
        val artists = o.arr("artists").mapNotNull { (it as? JsonObject)?.str("name") }.filter { it.isNotBlank() }
        val album = o.o("album")
        return ForkSpotifyWebTrack(
            uri = uri, title = title, artists = artists, album = album?.str("name"),
            durationMs = (o["duration_ms"] as? JsonPrimitive)?.longOrNull ?: 0,
            isrc = o.o("external_ids")?.str("isrc")?.takeIf { it.isNotBlank() }?.uppercase(),
            explicit = o.bool("explicit") ?: false,
            image = album?.let { image(it.arr("images")) },
        )
    }

    fun recentlyPlayed(body: String): List<ForkSpotifyRecentPlay> = obj(body).arr("items").mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val t = track(o["track"]) ?: return@mapNotNull null
        val at = time(o.str("played_at")).takeIf { it > 0 } ?: return@mapNotNull null
        ForkSpotifyRecentPlay(t, at)
    }

    fun topTracks(body: String): List<ForkSpotifyWebTrack> = obj(body).arr("items").mapNotNull { track(it) }

    fun topArtists(body: String): List<ForkSpotifyTopArtist> = obj(body).arr("items").mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        ForkSpotifyTopArtist(name, image(o.arr("images")))
    }

    fun playlists(body: String): ForkSpotifyPage<ForkSpotifyWebPlaylist> {
        val o = obj(body)
        val list = o.arr("items").mapNotNull { e ->
            val p = e as? JsonObject ?: return@mapNotNull null
            val id = p.str("id") ?: return@mapNotNull null
            val owner = p.o("owner")
            ForkSpotifyWebPlaylist(
                id = id, name = p.str("name").orEmpty().ifBlank { id }, ownerId = owner?.str("id").orEmpty(),
                ownerName = owner?.str("display_name")?.takeIf { it.isNotBlank() } ?: owner?.str("id").orEmpty(),
                collaborative = p.bool("collaborative") ?: false, snapshot = p.str("snapshot_id").orEmpty(),
                image = image(p.arr("images")),
                total = (p.o("items") ?: p.o("tracks"))?.int("total") ?: 0,
                description = p.str("description").orEmpty(),
            )
        }
        return ForkSpotifyPage(list, o.str("next"), o.int("total") ?: list.size)
    }

    /** One playlist's snapshot id and name (GET /playlists/{id}?fields=snapshot_id,name). */
    fun playlistSnapshot(body: String): Pair<String, String?> {
        val o = obj(body)
        return (o.str("snapshot_id") ?: throw IllegalArgumentException("no snapshot")) to o.str("name")
    }

    /** A page of a playlist's entries: the track of each (`item ?: track`), null where it isn't one, so positions count. */
    fun playlistItems(body: String): ForkSpotifyPage<ForkSpotifyWebTrack?> {
        val o = obj(body)
        val list = o.arr("items").map { e ->
            val it = e as? JsonObject
            if (it?.bool("is_local") == true) null else track(it?.get("item")?.takeIf { x -> x !is JsonNull } ?: it?.get("track"))
        }
        return ForkSpotifyPage(list, o.str("next"), o.int("total") ?: list.size)
    }

    fun savedTracks(body: String): ForkSpotifyPage<ForkSpotifySavedTrack> {
        val o = obj(body)
        val list = o.arr("items").mapNotNull { e ->
            val it = e as? JsonObject ?: return@mapNotNull null
            val t = track(it["track"] ?: it["item"]) ?: return@mapNotNull null
            ForkSpotifySavedTrack(t, time(it.str("added_at")))
        }
        return ForkSpotifyPage(list, o.str("next"), o.int("total") ?: list.size)
    }

    fun searchTracks(body: String): List<ForkSpotifyWebTrack> = obj(body).o("tracks")?.arr("items")?.mapNotNull { track(it) }.orEmpty()

    /** An error answer's message ({"error":{"status":403,"message":"..."}}), for diagnostics. */
    fun errorMessage(body: String): String? = runCatching {
        val e = obj(body)["error"]
        (e as? JsonObject)?.str("message") ?: (e as? JsonPrimitive)?.contentOrNull
    }.getOrNull()

    /** The daily quota's own 429 (July 2026: "reason": "QUOTA_EXCEEDED"). */
    fun quotaExceeded(body: String): Boolean = runCatching { obj(body).o("error")?.str("reason") == "QUOTA_EXCEEDED" }.getOrDefault(false)
}
