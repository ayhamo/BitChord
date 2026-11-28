package com.music.bitchord.data.spotify

import com.music.bitchord.data.model.Song
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork: when a mirrored playlist's YouTube Music copy counts as gone, for both apps' [ForkSpotifyYtHands.playlistEntries]
 * (moved here from the phone's `ForkSpotifyPhoneHands`, audit 2026-11-28 #2).
 *
 * Null from `playlistEntries` marks a copy deleted for good ([ForkSpotifyMirrorEntry.deleted]: never made or filled
 * again), so it is answered only on evidence: the read came back empty or failed, the copy is older than [YOUNG_MS], and
 * the account's own playlists, read successfully and not empty, don't list it. The PC had neither the age guard nor the
 * empty-list throw: with "Mirror playlists" on, most copies are made empty (25 songs are matched a run), and YouTube's
 * library feed takes a while to list a new playlist, so "Sync now" flagged them deleted and they were never filled.
 *
 * The ages are kept in memory only, as the phone always did: a copy made by an earlier process is past the window anyway
 * by the time a later run reads it, at least on the phone's 3-hour cadence.
 */
class ForkSpotifyCopyCheck(private val now: () -> Long = System::currentTimeMillis) {

    private val made = ConcurrentHashMap<String, Long>()

    /** Called with each copy just made (its id, with or without "VL"). */
    fun made(playlistId: String) {
        made[playlistId.removePrefix("VL")] = now()
    }

    private fun young(id: String) = made[id]?.let { now() - it < YOUNG_MS } == true

    /**
     * [read]: the copy's entries as YouTube answered; [ownPlaylistIds]: the account's own playlists (throws when they
     * can't be read). The entries, or null when the copy is gone; throws when that can't be told.
     */
    suspend fun entries(playlistId: String, read: Result<List<Song>>, ownPlaylistIds: suspend () -> List<String>): List<Song>? {
        val songs = read.getOrNull()
        if (!songs.isNullOrEmpty()) return songs
        val id = playlistId.removePrefix("VL")
        if (young(id)) return songs ?: throw read.exceptionOrNull() ?: IllegalStateException("playlist not readable yet")
        val own = ownPlaylistIds()
        return when {
            own.any { it.removePrefix("VL") == id } -> songs ?: throw read.exceptionOrNull() ?: IllegalStateException("playlist not readable")
            // An account with no playlists listed at all is more likely a feed that didn't load than every copy gone.
            own.isEmpty() -> throw IllegalStateException("no playlists listed")
            else -> null
        }
    }

    companion object {
        const val YOUNG_MS = 30 * 60_000L
    }
}
