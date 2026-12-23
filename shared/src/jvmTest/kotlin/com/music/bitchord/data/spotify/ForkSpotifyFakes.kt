package com.music.bitchord.data.spotify

import com.music.bitchord.data.model.Song
import java.net.URLDecoder

internal class ForkFakeKv : ForkSpotifyKv {
    val longs = HashMap<String, Long>()
    val strings = HashMap<String, String>()
    override fun getLong(key: String, default: Long) = longs[key] ?: default
    override fun putLong(key: String, value: Long) { longs[key] = value }
    override fun getString(key: String) = strings[key]
    override fun putString(key: String, value: String?) { if (value == null) strings.remove(key) else strings[key] = value }
}

internal class ForkFakeFiles : ForkSpotifyFiles {
    val texts = HashMap<String, String>()
    override fun read(name: String) = texts[name]
    override fun write(name: String, text: String) { texts[name] = text }
    override fun delete(name: String) { texts.remove(name) }
}

internal class ForkFakeTokens(
    var tokens: ForkSpotifyTokens? = ForkSpotifyTokens("access-1", "refresh-1", Long.MAX_VALUE),
) : ForkSpotifyTokenStore {
    override fun loadTokens() = tokens
    override fun saveTokens(tokens: ForkSpotifyTokens?) { this.tokens = tokens }
    override var clientId: String = "0123456789abcdef0123456789abcdef"
    override var revoked: Boolean = false
}

/** Answers by a handler; records every request as "METHOD url" (url decoded, for easy asserts). */
internal class ForkFakeHttp(
    var token: (Map<String, String>) -> ForkSpotifyHttpResponse = {
        ForkSpotifyHttpResponse(200, """{"access_token":"access-2","expires_in":3600}""")
    },
    var handler: (method: String, url: String) -> ForkSpotifyHttpResponse = { _, _ -> ForkSpotifyHttpResponse(404, "{}") },
) : ForkSpotifyHttp {
    val requests = ArrayList<String>()
    val forms = ArrayList<Map<String, String>>()
    val bearers = ArrayList<String>()

    override suspend fun postForm(url: String, form: Map<String, String>): ForkSpotifyHttpResponse {
        forms += form
        return token(form)
    }

    override suspend fun request(method: String, url: String, bearer: String): ForkSpotifyHttpResponse {
        val decoded = URLDecoder.decode(url, "UTF-8")
        requests += "$method $decoded"
        bearers += bearer
        return handler(method, decoded)
    }
}

internal fun ok(body: String) = ForkSpotifyHttpResponse(200, body)

internal fun trackJson(id: String, name: String, artist: String, ms: Long, isrc: String? = null) =
    """{"type":"track","uri":"spotify:track:$id","name":"$name","artists":[{"name":"$artist"}],"duration_ms":$ms,""" +
        (if (isrc != null) """"external_ids":{"isrc":"$isrc"},""" else "") + """"album":{"name":"Al","images":[]}}"""

internal fun song(id: String, title: String, artist: String, duration: String? = "3:20", setId: String? = null) =
    Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = duration, setVideoId = setId)

internal class ForkFakeHands(
    var search: (String) -> List<Song> = { emptyList() },
) : ForkSpotifyYtHands {
    val liked = ArrayList<Song>()
    val catalog = HashMap<String, Song>()
    val likeCalls = ArrayList<String>()
    val searches = ArrayList<String>()
    val playlists = LinkedHashMap<String, MutableList<String>>()
    val names = HashMap<String, String>()
    val created = ArrayList<String>()
    val renames = ArrayList<Pair<String, String>>()
    val removes = ArrayList<String>()
    private var nextId = 1
    /** Thrown by the create that would make this id (then cleared), to stop a run halfway. */
    var throwOnCreate: Pair<String, Throwable>? = null
    /** Thrown by every add while set. */
    var addFails: Exception? = null
    var account: String? = null

    override suspend fun createPlaylist(title: String, videoIds: List<String>): String {
        val id = "yt${nextId++}"
        throwOnCreate?.takeIf { it.first == id }?.let { throwOnCreate = null; throw it.second }
        playlists[id] = videoIds.toMutableList()
        names[id] = title
        created += id
        return id
    }

    override suspend fun addToPlaylist(playlistId: String, videoIds: List<String>) {
        addFails?.let { throw it }
        playlists.getValue(playlistId) += videoIds
    }

    override suspend fun accountKey(): String? = account

    override suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>) {
        removes += playlistId
        val list = playlists.getValue(playlistId)
        val ids = entries.map { it.first }.toSet()
        val kept = list.filterIndexed { i, v -> "s$i-$v" !in ids }
        list.clear()
        list += kept
    }

    override suspend fun renamePlaylist(playlistId: String, title: String) { renames += playlistId to title; names[playlistId] = title }

    override suspend fun playlistEntries(playlistId: String): List<Song>? =
        playlists[playlistId]?.mapIndexed { i, v -> song(v, v, "x", setId = "s$i-$v") }

    override suspend fun likedSongs(): List<Song> = liked.toList()

    override suspend fun like(videoId: String) {
        likeCalls += videoId
        liked += catalog[videoId] ?: song(videoId, "liked-$videoId", "x")
    }

    override suspend fun searchSongs(query: String): List<Song> {
        searches += query
        return search(query).also { found -> found.forEach { catalog[it.videoId] = it } }
    }
}
