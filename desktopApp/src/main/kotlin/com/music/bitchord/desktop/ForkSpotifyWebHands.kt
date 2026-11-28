package com.music.bitchord.desktop

import com.music.bitchord.data.LikeState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.PlaylistPrivacy
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.spotify.ForkSpotifyCopyCheck
import com.music.bitchord.data.spotify.ForkSpotifyExport
import com.music.bitchord.data.spotify.ForkSpotifyPlay
import com.music.bitchord.data.spotify.ForkSpotifyYtHands
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.min

/**
 * Fork: the YouTube Music account operations the Spotify Web API features need ([ForkSpotifyYtHands]), over the
 * same [YtMusicRepository] the rest of the PC uses (its session is whatever account the PC is signed in to).
 *
 * Every write first asks for a signed-in session: without one Innertube answers anonymously and a "created"
 * playlist would be nobody's; the throw lets the feature's guard back off instead.
 */
internal object ForkSpotifyWebHands : ForkSpotifyYtHands {

    /** Liked Music's pages, generously: a page is ~100 songs. */
    private const val LIKED_PAGES = 200

    private fun signedIn() = check(Innertube.cookie != null) { "Sign in to YouTube Music first" }

    override suspend fun createPlaylist(title: String, videoIds: List<String>): String {
        signedIn()
        return YtMusicRepository.createPlaylist(title, PlaylistPrivacy.PRIVATE, videoIds).getOrThrow().removePrefix("VL")
            .also(copies::made)
    }

    /** The phone's rules for when a copy is gone (a just-made one never is), shared (audit 2026-11-28 #2). */
    private val copies = ForkSpotifyCopyCheck()

    override suspend fun addToPlaylist(playlistId: String, videoIds: List<String>) {
        signedIn()
        if (videoIds.isEmpty()) return
        YtMusicRepository.addToPlaylist(playlistId.removePrefix("VL"), videoIds).getOrThrow()
    }

    override suspend fun removeFromPlaylist(playlistId: String, entries: List<Pair<String, String>>) {
        signedIn()
        if (entries.isEmpty()) return
        YtMusicRepository.removeFromPlaylist(playlistId.removePrefix("VL"), entries).getOrThrow()
    }

    override suspend fun renamePlaylist(playlistId: String, title: String) {
        signedIn()
        YtMusicRepository.renamePlaylist(playlistId.removePrefix("VL"), title).getOrThrow()
    }

    /**
     * Null only when the account's own playlists, read successfully, no longer hold it. A browse of a deleted
     * playlist doesn't fail in one recognisable way (it can come back as an empty page), so an empty or failed
     * read is checked against `userPlaylists()`; when that can't be read either, this throws rather than guess,
     * since null marks the copy deleted for good. As on the phone ([ForkSpotifyCopyCheck]): a copy made in the last
     * 30 minutes is never gone, and an empty playlist list is a feed that didn't load, not every copy deleted.
     */
    override suspend fun playlistEntries(playlistId: String): List<Song>? {
        signedIn()
        val id = playlistId.removePrefix("VL")
        return copies.entries(id, YtMusicRepository.playlistEntries("VL$id")) {
            YtMusicRepository.userPlaylists().getOrThrow().map { it.playlistId }
        }
    }

    override suspend fun accountKey(): String? = Innertube.forkAccountKey()

    /** Liked Music (VLLM), every page; a failed page throws, so a short list is never taken for the whole one. */
    override suspend fun likedSongs(): List<Song> {
        signedIn()
        val first = YtMusicRepository.browseSongs(YtMusicRepository.LIKED_MUSIC).getOrThrow()
        val out = LinkedHashMap<String, Song>()
        first.songs.forEach { out.putIfAbsent(it.videoId, it) }
        val seen = HashSet<String>()
        var next = first.continuation
        var pages = 1
        while (next != null && seen.add(next) && pages++ < LIKED_PAGES) {
            val page = YtMusicRepository.moreSongs(next).getOrThrow()
            page.songs.forEach { out.putIfAbsent(it.videoId, it) }
            next = page.continuation
        }
        return out.values.toList()
    }

    override suspend fun like(videoId: String) {
        signedIn()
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

/**
 * Fork: Spotify plays (recently played, and a data download's histories) into the PC's Replay
 * ([DesktopListeningStats]), at the time each was played — the port of the phone's `ForkSpotifyHistoryImport`
 * fold, reduced to the PC's buckets (per month: tracks by id, the hour spread, the per-day totals and the per-song
 * days of [ForkReplayWeek]; artists and albums are derived from the tracks when a Replay is drawn).
 *
 * [DesktopListeningStats.record] files every sample under *now*, so the buckets are read with `forkBuckets()`,
 * added to here, and handed back with `forkReplace()`. Listening the player records between that read and the write
 * (the merge only) is lost, the price of not editing the upstream file.
 *
 * A play lands on a row this PC already has for the same song (core title + main artist, [ForkSpotifyExport.songKey]),
 * else on `spotify:<song key>`, which Replay shows but can't play until something matches it to YouTube Music.
 *
 * The same play twice counts once: `history-seen.txt` (in [ForkSpotifyWebStore.Files]) keeps a hash of each folded
 * play's core title and its end time; a play of the same core title within 90 s of a remembered one is a duplicate
 * (Prism's ImportedIndex rule, as on the phone). Recent plays and the download share it, so a download that overlaps
 * what "Recent plays" already brought in adds only what is new.
 */
internal object ForkSpotifyWebFold {

    const val ID_PREFIX = "spotify:"
    private const val SEEN = "history-seen.txt"
    private const val WINDOW_MS = 90_000L
    private const val PLAY_FLOOR_MS = 30_000L
    private const val PLAY_CEILING_MS = 4 * 60 * 1000L
    private const val MAX_PLAY_MS = 6 * 3_600_000L
    /** As the phone: only the months a Replay keeps, so an account's first years don't crowd the store. */
    private const val KEEP_MONTHS = 36L

    data class Result(val read: Int, val imported: Int, val countedPlays: Int, val minutes: Long, val duplicates: Int, val skipped: Int)

    private class Item(val title: String, val artist: String, val album: String?, val playedAt: Long, val ms: Long, val play: Boolean)

    private val lock = Any()

    /** [ForkSpotifySync]'s `foldPlays`: a recently played entry is a whole play of the song (Spotify says no more). */
    suspend fun foldRecent(plays: List<ForkSpotifyPlay>) {
        fold(plays.map { Item(it.title, it.artist, it.album, it.playedAt, it.durationMs.coerceAtLeast(PLAY_FLOOR_MS), true) })
    }

    /** A data download's plays, counted as the phone's recorder counts: half the song or four minutes, never under 30 s. */
    fun foldExport(plays: List<ForkSpotifyExport.Play>): Result {
        val lengths = HashMap<String, Long>()
        plays.forEach { p -> if (p.full) lengths.merge(p.key, p.msPlayed) { a, b -> maxOf(a, b) } }
        return fold(plays.map { p ->
            val length = lengths[p.key] ?: 0L
            val threshold = if (length > 0) min(length / 2, PLAY_CEILING_MS).coerceAtLeast(PLAY_FLOOR_MS) else PLAY_FLOOR_MS
            Item(p.title, p.artist, p.album, p.playedAt, p.msPlayed, p.msPlayed >= threshold)
        })
    }

    /** Reads a picked zip or JSON file and folds its plays in. The library part of a download is not applied. */
    fun importFile(file: File): Pair<ForkSpotifyExport.Parsed, Result> {
        val parsed = file.inputStream().use { ForkSpotifyExport.read(file.name, it) }
        return parsed to foldExport(parsed.plays)
    }

    private fun fold(items: List<Item>): Result = synchronized(lock) {
        val zone = ZoneId.systemDefault()
        val oldest = YearMonth.now(zone).minusMonths(KEEP_MONTHS - 1)
        val seen = loadSeen()
        val newSeen = ArrayList<Pair<Long, Long>>()
        val buckets = DesktopListeningStats.forkBuckets().associateByTo(LinkedHashMap()) { it.month }
        val known = knownSongs(buckets.values)
        var imported = 0; var counted = 0; var ms = 0L; var dupes = 0; var skipped = 0
        for (p in items.sortedBy { it.playedAt }) {
            val played = p.ms.coerceIn(0, MAX_PLAY_MS)
            if (played <= 0 || p.title.isBlank()) { skipped++; continue }
            val at = Instant.ofEpochMilli(p.playedAt).atZone(zone)
            val month = YearMonth.from(at)
            if (month < oldest) { skipped++; continue }
            val titleHash = hash(ForkSpotifyExport.coreTitle(p.title))
            if (seen.claim(titleHash, p.playedAt)) { dupes++; continue }
            newSeen += titleHash to p.playedAt

            val key = ForkSpotifyExport.songKey(p.title, p.artist)
            val song = known[key] ?: Song(videoId = ID_PREFIX + key, title = p.title, artist = p.artist, thumbnailUrl = null, albumName = p.album)
            val bucket = buckets.getOrPut(month.toString()) { DesktopListeningStats.Bucket(month.toString()) }
            val previous = bucket.tracks[song.videoId]
            bucket.tracks[song.videoId] = DesktopReplayEntry(
                song = previous?.song ?: song,
                listenedMs = (previous?.listenedMs ?: 0L) + played,
                plays = (previous?.plays ?: 0) + if (p.play) 1 else 0,
            )
            bucket.hours[at.hour] += played
            val day = at.toLocalDate().toString()
            bucket.days[day] = (bucket.days[day] ?: 0L) + played
            ForkReplayWeek.record(bucket, song.videoId, day, played, p.play)
            imported++; ms += played; if (p.play) counted++
        }
        if (imported > 0) {
            DesktopListeningStats.forkReplace(buckets.values.sortedBy { it.month })
            appendSeen(newSeen)
        }
        Result(items.size, imported, counted, ms / 60_000, dupes, skipped)
    }

    /** The songs already in the buckets by song key; a real YouTube id wins over an earlier import's row. */
    private fun knownSongs(buckets: Collection<DesktopListeningStats.Bucket>): Map<String, Song> {
        val best = HashMap<String, Song>()
        buckets.forEach { b ->
            b.tracks.values.forEach { e ->
                val s = e.song
                if (s.title.isBlank() || s.artist.isBlank()) return@forEach
                val key = ForkSpotifyExport.songKey(s.title, s.artist)
                val current = best[key]
                if (current == null || (current.videoId.startsWith(ID_PREFIX) && !s.videoId.startsWith(ID_PREFIX))) best[key] = s
            }
        }
        return best
    }

    // ── The seen index ─────────────────────────────────────────────────────────────────────

    private class Seen(private val byTitle: MutableMap<Long, MutableList<Long>>) {
        /** True (and uses the remembered play up) when one of the same title ended within the window. */
        fun claim(title: Long, at: Long): Boolean {
            val times = byTitle[title] ?: return false
            val i = times.indexOfFirst { abs(it - at) <= WINDOW_MS }
            if (i < 0) return false
            times.removeAt(i)
            return true
        }
    }

    private fun loadSeen(): Seen {
        val map = HashMap<Long, MutableList<Long>>()
        ForkSpotifyWebStore.Files.read(SEEN)?.lineSequence()?.forEach { line ->
            val parts = line.split('\t')
            val h = parts.getOrNull(0)?.toLongOrNull() ?: return@forEach
            val t = parts.getOrNull(1)?.toLongOrNull() ?: return@forEach
            map.getOrPut(h) { ArrayList() }.add(t)
        }
        return Seen(map)
    }

    private fun appendSeen(rows: List<Pair<Long, Long>>) {
        val old = ForkSpotifyWebStore.Files.read(SEEN).orEmpty()
        val text = buildString {
            append(old)
            if (old.isNotEmpty() && !old.endsWith('\n')) append('\n')
            rows.forEach { (h, t) -> append(h).append('\t').append(t).append('\n') }
        }
        ForkSpotifyWebStore.Files.write(SEEN, text)
    }

    /** 64-bit FNV-1a of a core title: the side file holds no song names (as the phone's). */
    private fun hash(s: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (ch in s) { h = h xor ch.code.toLong(); h *= 0x100000001b3L }
        return h
    }
}
