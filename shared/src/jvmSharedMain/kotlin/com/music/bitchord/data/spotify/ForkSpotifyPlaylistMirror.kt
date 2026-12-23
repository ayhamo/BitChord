package com.music.bitchord.data.spotify

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The YouTube Music account operations the Spotify features need, supplied by the platform over
 * `YtMusicRepository` (each a `Result` there: the platform calls `getOrThrow()`), and faked by tests.
 */
interface ForkSpotifyYtHands {
    /** `createPlaylist(title, PlaylistPrivacy.PRIVATE, videoIds)`; returns the new playlist id (no "VL"). */
    suspend fun createPlaylist(title: String, videoIds: List<String>): String
    suspend fun addToPlaylist(playlistId: String, videoIds: List<String>)
    /** [entries] are (setVideoId, videoId) pairs, as `removeFromPlaylist` takes them. */
    suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>)
    suspend fun renamePlaylist(playlistId: String, title: String)
    /**
     * The playlist's entries in order, each with its setVideoId (`playlistEntries("VL" + id)`). Null only when
     * YouTube Music says the playlist doesn't exist any more (the listener deleted it); throw on any other failure.
     */
    suspend fun playlistEntries(playlistId: String): List<Song>?
    /** The account's liked songs (the VLLM list). */
    suspend fun likedSongs(): List<Song>
    /** `rate(videoId, LikeStatus.LIKE)` (and `LikeState.set` so the UI paints it). */
    suspend fun like(videoId: String)
    /** `search(query, SearchFilter.SONGS)`, the songs of it. */
    suspend fun searchSongs(query: String): List<Song>

    /**
     * Which YouTube Music account and channel the writes above act as (`Innertube.forkAccountKey()`), so the likes' and
     * playlists' state is never applied to another one; null when it can't be told (then nothing is checked, as before).
     */
    suspend fun accountKey(): String? = null
}

/** One mirrored Spotify playlist: its YouTube Music copy and what was last written there. */
@Serializable
data class ForkSpotifyMirrorEntry(
    val spotifyId: String,
    val name: String,
    val snapshot: String = "",
    val ytPlaylistId: String? = null,
    /** The title last written on YouTube Music, so a rename is sent only when Spotify's changed. */
    val ytName: String? = null,
    /** The listener deleted the YouTube Music copy: it is never made again. */
    val deleted: Boolean = false,
    /** The playlist's songs as [ForkSpotifyKeys] keys, in Spotify's order. */
    val trackKeys: List<String> = emptyList(),
    /** The video ids last written to the copy. */
    val written: List<String> = emptyList(),
    val readAt: Long = 0,
    val lastError: String? = null,
)

@Serializable
data class ForkSpotifyMirrorState(
    val entries: Map<String, ForkSpotifyMirrorEntry> = emptyMap(),
    /** Playlists the listener follows but doesn't own: listed only, their items answer 403 since February 2026. */
    val followed: List<ForkSpotifyWebPlaylist> = emptyList(),
    val listedAt: Long = 0,
)

/**
 * "Your Spotify playlists", ported from Prism's `SpotifyPlaylists.kt:49-321` but mirrored as PRIVATE YouTube Music
 * playlists on the account (Prism made local playlists; BitChord's library is the account's).
 *
 * - The playlists the listener owns or collaborates on are read (their items, `item ?: track`), each song matched
 *   through [ForkSpotifyMatchCache], and the copy is made on first sight with the songs matched so far.
 * - When Spotify's snapshot changes the items are read again; the copy's contents are replaced (only the tail added
 *   when the old contents are a prefix, the usual case while matches arrive) and it is renamed if Spotify's name changed.
 * - A copy the listener deleted on YouTube Music stays deleted ([ForkSpotifyMirrorEntry.deleted]).
 * - A playlist gone from Spotify is forgotten here but its copy is left on the account: deleting the listener's
 *   playlists is not this sync's call (Prism deleted its local ones).
 * - Followed playlists (Lofi Girl's, Spotify's own mixes) are listed only: since February 2026 a Development Mode app
 *   gets their names but answers 403 for their items. A collaborative one that answers 403 is listed with them.
 *
 * YouTube may file an added video under another id (its counterpart); such a copy then differs from [written] and
 * is replaced again at the next daily check, which is harmless but costs a few requests.
 */
class ForkSpotifyPlaylistMirror(
    private val api: ForkSpotifyApi,
    private val hands: ForkSpotifyYtHands,
    private val cache: ForkSpotifyMatchCache,
    private val files: ForkSpotifyFiles,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    fun state(): ForkSpotifyMirrorState =
        files.read(FILE)?.let { runCatching { json.decodeFromString(ForkSpotifyMirrorState.serializer(), it) }.getOrNull() } ?: ForkSpotifyMirrorState()

    private fun save(s: ForkSpotifyMirrorState) = files.write(FILE, json.encodeToString(ForkSpotifyMirrorState.serializer(), s))

    fun forget() = files.delete(FILE)

    /** The YouTube Music playlist ids that are Spotify copies (for a mark in the library). */
    fun mirroredIds(): Set<String> = state().entries.values.filter { !it.deleted }.mapNotNull { it.ytPlaylistId }.toSet()

    /**
     * Reads the playlist list and, of each that changed, its songs; matches a few and brings the copies up to date
     * (checking each copy still exists). [userId]: the connected account (its own playlists are the readable ones).
     */
    suspend fun refreshAll(userId: String, now: Long) = lock.withLock {
        val all = listPlaylists()
        val (yours, others) = all.partition { isYours(it, userId) }
        val start = state()
        val old = start.entries
        // What is on disk while this runs (audit 2026-11-28 #3): each playlist read, and each copy made, is saved as it
        // happens, so a stopped worker, a closed PC app or a 429 halfway keeps what was done (above all the new copies'
        // ids: lost, the next run would make every copy again on the account). Playlists not reached yet keep their
        // old entries, and [ForkSpotifyMirrorState.listedAt] stays old until the run ends, so the next run is a full one.
        var saved = start
        val keep: (String, ForkSpotifyMirrorEntry) -> Unit = { id, e -> saved = saved.copy(entries = saved.entries + (id to e)); save(saved) }
        val refused = ArrayList<ForkSpotifyWebPlaylist>()
        val lists = LinkedHashMap<String, ForkSpotifyMirrorEntry>()
        for (p in yours) {
            val before = old[p.id]
            // Unchanged, or its copy was deleted (never made again, so its songs needn't be read).
            if (before != null && ((before.snapshot == p.snapshot && before.readAt > 0) || before.deleted)) {
                lists[p.id] = before.copy(name = p.name)
                continue
            }
            val items = try {
                readItems(p.id)
            } catch (_: ForkSpotifyError.Forbidden) {
                // One Spotify won't let this app read (a collaborative one it treats as another's): listed, not mirrored.
                refused += p
                before?.let { lists[p.id] = it }
                continue
            }
            cache.remember(items)
            lists[p.id] = (before ?: ForkSpotifyMirrorEntry(p.id, p.name)).copy(
                name = p.name, snapshot = p.snapshot, trackKeys = items.map(ForkSpotifyKeys::key), readAt = now,
            )
            keep(p.id, lists.getValue(p.id))
        }
        cache.matchPending(lists.values.flatMap { it.trackKeys }, AT_ONCE, ForkSpotifyMatchCache.GAP_MS)
        val applied = apply(lists, verify = true, keep)
        save(ForkSpotifyMirrorState(applied, others + refused.filter { it.id !in applied }, now))
    }

    /** Songs matched since (a few more matched now) are put in their copies; nothing is asked of Spotify. */
    suspend fun reapply(matchBudget: Int = AT_ONCE) = lock.withLock {
        val s = state()
        if (s.entries.isEmpty()) return@withLock
        if (matchBudget > 0) cache.matchPending(s.entries.values.filter { !it.deleted }.flatMap { it.trackKeys }, matchBudget, ForkSpotifyMatchCache.GAP_MS)
        var saved = s
        save(s.copy(entries = apply(s.entries, verify = false) { id, e -> saved = saved.copy(entries = saved.entries + (id to e)); save(saved) }))
    }

    private suspend fun listPlaylists(): List<ForkSpotifyWebPlaylist> {
        val out = ArrayList<ForkSpotifyWebPlaylist>()
        var page = ForkSpotifyWebApiParse.playlists(api.get("/me/playlists", mapOf("limit" to "50")))
        out += page.items
        var pages = 1
        while (page.next != null && pages++ < MAX_LIST_PAGES) {
            page = ForkSpotifyWebApiParse.playlists(api.next(page.next!!))
            out += page.items
        }
        return out
    }

    /** A playlist's songs, page by page (owned or collaborative ones only answer; others 403). */
    private suspend fun readItems(id: String): List<ForkSpotifyWebTrack> {
        val out = ArrayList<ForkSpotifyWebTrack>()
        var page = ForkSpotifyWebApiParse.playlistItems(
            api.get("/playlists/${ForkSpotifyOAuth.enc(id)}/items", mapOf("limit" to "50", "additional_types" to "track", "fields" to ITEM_FIELDS)),
        )
        out += page.items.filterNotNull()
        var pages = 1
        while (page.next != null && pages++ < MAX_ITEM_PAGES) {
            page = ForkSpotifyWebApiParse.playlistItems(api.next(page.next!!))
            out += page.items.filterNotNull()
        }
        return out
    }

    /**
     * The copies made or brought up to date. [verify]: read every copy (does it still exist, does it hold what was
     * written); otherwise only copies whose matched songs or name changed are touched.
     */
    private suspend fun apply(
        lists: Map<String, ForkSpotifyMirrorEntry>,
        verify: Boolean,
        /** Saves one entry at once (a new copy's id, a copy about to be emptied). */
        keep: (String, ForkSpotifyMirrorEntry) -> Unit,
    ): Map<String, ForkSpotifyMirrorEntry> {
        val matched = cache.matched(lists.values.flatMap { it.trackKeys })
        val out = LinkedHashMap<String, ForkSpotifyMirrorEntry>()
        for ((id, l) in lists) {
            out[id] = if (l.deleted) l else try {
                applyOne(l, songsOf(l.trackKeys, matched), verify) { keep(id, it) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Unsure) {
                e.entry.copy(lastError = "${e.cause!!.javaClass.simpleName}: ${e.cause!!.message}")
            } catch (e: Exception) {
                l.copy(lastError = "${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return out
    }

    /** A write to the copy failed after it was read; [entry] says what the copy is known to hold now. */
    private class Unsure(val entry: ForkSpotifyMirrorEntry, cause: Exception) : Exception(cause)

    private suspend fun applyOne(
        l: ForkSpotifyMirrorEntry,
        target: List<String>,
        verify: Boolean,
        keep: (ForkSpotifyMirrorEntry) -> Unit,
    ): ForkSpotifyMirrorEntry {
        val yt = l.ytPlaylistId ?: return withContext(NonCancellable) {
            // Made and saved as one step (audit 2026-11-28 #3): a copy made but not noted would be made again next run.
            l.copy(ytPlaylistId = hands.createPlaylist(l.name, target), ytName = l.name, written = target, lastError = null).also(keep)
        }
        if (!verify && target == l.written && l.name == l.ytName) return l
        // The listener deleted the copy on YouTube Music: left deleted.
        val entries = hands.playlistEntries(yt) ?: return l.copy(deleted = true, lastError = null)
        val current = entries.map { it.videoId }
        if (current != target) {
            if (current.size < target.size && current == target.take(current.size)) {
                try {
                    hands.addToPlaylist(yt, target.drop(current.size))
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    throw Unsure(l.copy(written = current), e)
                }
            } else {
                // Noted as empty before the copy is emptied (audit 2026-11-28 #12): when the add after the remove fails
                // (or the run stops between them) the copy is empty, and a `written` still holding the old songs would
                // make every [reapply] return early (target == written) until the next daily check.
                val emptied = l.copy(written = emptyList())
                val pairs = entries.mapNotNull { s -> s.setVideoId?.let { it to s.videoId } }
                if (pairs.isNotEmpty()) keep(emptied)
                try {
                    if (pairs.isNotEmpty()) hands.removeFromPlaylist(yt, pairs)
                    if (target.isNotEmpty()) hands.addToPlaylist(yt, target)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    throw Unsure(emptied, e)
                }
            }
        }
        if (l.name != l.ytName) hands.renamePlaylist(yt, l.name)
        return l.copy(ytName = l.name, written = target, lastError = null)
    }

    companion object {
        const val FILE = "spotify_playlists.json"
        private const val MAX_LIST_PAGES = 10
        private const val MAX_ITEM_PAGES = 40
        const val AT_ONCE = 25

        fun isYours(p: ForkSpotifyWebPlaylist, userId: String) = p.ownerId == userId || p.collaborative

        /** [keys]' matched videos in their order, each once. */
        fun songsOf(keys: List<String>, matched: Map<String, String>): List<String> = keys.mapNotNull { matched[it] }.distinct()

        /** Only what a song needs, from each entry (both the new "item" and the old "track"). */
        private const val TRACK_FIELDS = "type,uri,name,duration_ms,explicit,is_local,external_ids(isrc),artists(name),album(name,images)"
        const val ITEM_FIELDS = "next,total,items(is_local,item($TRACK_FIELDS),track($TRACK_FIELDS))"
    }
}
