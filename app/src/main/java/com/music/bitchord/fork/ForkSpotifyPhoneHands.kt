package com.music.bitchord.fork

import com.music.bitchord.data.LikeState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.PlaylistPrivacy
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.spotify.ForkSpotifyCopyCheck
import com.music.bitchord.data.spotify.ForkSpotifyYtHands

/**
 * Fork: the YouTube Music account operations the Spotify features need ([ForkSpotifyYtHands]), over the app's one
 * [YtMusicRepository] (an object: MainViewModel and PlaybackService use it the same way). Each repository call is a
 * `Result`; failures are thrown so the feature's guard counts them.
 */
object ForkSpotifyPhoneHands : ForkSpotifyYtHands {

    /**
     * When a copy counts as gone: a copy made here in the last 30 minutes never does (YouTube's library feed can take a
     * while to list a new playlist, and null marks a copy deleted for good). Shared with the PC since audit 2026-11-28 #2.
     */
    private val copies = ForkSpotifyCopyCheck()

    /** Liked Music pages read at most (YouTube pages ~100 songs). */
    private const val LIKED_PAGES = 100

    override suspend fun createPlaylist(title: String, videoIds: List<String>): String =
        YtMusicRepository.createPlaylist(title, PlaylistPrivacy.PRIVATE, videoIds).getOrThrow().removePrefix("VL")
            .also(copies::made)

    override suspend fun addToPlaylist(playlistId: String, videoIds: List<String>) {
        if (videoIds.isEmpty()) return
        YtMusicRepository.addToPlaylist(playlistId, videoIds).getOrThrow()
    }

    override suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>) {
        if (entries.isEmpty()) return
        YtMusicRepository.removeFromPlaylist(playlistId, entries).getOrThrow()
    }

    override suspend fun renamePlaylist(playlistId: String, title: String) {
        YtMusicRepository.renamePlaylist(playlistId, title).getOrThrow()
    }

    /**
     * The copy's entries; null only when the account's own playlists (read successfully) don't list it and it wasn't
     * just made here. An empty or failed read of a playlist that is still listed is an empty list or a throw, never
     * "gone": a wrong null would stop the copy from ever being made again.
     */
    override suspend fun playlistEntries(playlistId: String): List<Song>? =
        copies.entries(playlistId, YtMusicRepository.playlistEntries("VL$playlistId")) {
            YtMusicRepository.userPlaylists().getOrThrow().map { it.playlistId }
        }

    override suspend fun accountKey(): String? = Innertube.forkAccountKey()

    /** Liked Music (VLLM), every page; a page that fails fails the whole read (a part list would look like unlikes). */
    override suspend fun likedSongs(): List<Song> {
        val out = LinkedHashMap<String, Song>()
        var page = YtMusicRepository.browseSongs(YtMusicRepository.LIKED_MUSIC).getOrThrow()
        var n = 1
        while (true) {
            page.songs.forEach { out.putIfAbsent(it.videoId, it) }
            val token = page.continuation ?: break
            if (n++ >= LIKED_PAGES) break
            page = YtMusicRepository.moreSongs(token).getOrThrow()
        }
        return out.values.toList()
    }

    override suspend fun like(videoId: String) {
        YtMusicRepository.rate(videoId, LikeStatus.LIKE).getOrThrow()
        LikeState.set(videoId, LikeStatus.LIKE)
    }

    override suspend fun searchSongs(query: String): List<Song> =
        YtMusicRepository.search(query, SearchFilter.SONGS).getOrThrow().mapNotNull {
            when (it) {
                is SearchResult.TopTrack -> it.song
                is SearchResult.Track -> it.song
                else -> null
            }
        }
}
