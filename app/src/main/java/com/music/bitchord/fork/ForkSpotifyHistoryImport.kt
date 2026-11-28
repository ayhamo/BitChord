package com.music.bitchord.fork

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.spotify.ForkSpotifyExport
import com.music.bitchord.data.spotify.ForkSpotifyPlay
import com.music.bitchord.data.stats.DayStats
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.NameEntry
import com.music.bitchord.data.stats.StoredBucket
import com.music.bitchord.data.stats.TrackEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Fork: Spotify's data download into this phone's Replay ([ListeningStats]), ported from Prism's
 * "Bring your history" (`data/imports/HistoryImports.kt:200-280` preview/bring, `HistoryImporter.kt`
 * Session, `ImportedIndex.kt` repeat-import index; UI entry `ui/screens/BringHistoryScreen.kt:176`).
 *
 * ## Why it folds into the month buckets instead of keeping rows
 *
 * Prism stores every imported play as a database row, matched to a YouTube Music song in the
 * background, and lets the listener choose whether Replay counts them. BitChord's Replay has no rows
 * to add to: [ListeningStats] keeps only per-month sums (see its class note, "Aggregates, not an
 * event log"). So each play is added on the way in, exactly as [ListeningStats.record] adds the
 * app's own: its `ms_played` to the track, its lead artist, its album, the day and the hour, and a
 * *play* only when it clears [com.music.bitchord.data.stats.ListeningRecorder]'s rule — half the
 * song or four minutes, never under thirty seconds. A song's length is only known from a play that
 * ran to its end (`reason_end == "trackdone"`: its `ms_played` *is* the length, as Prism's
 * `HistoryImporter.kt:105` `seed.full` reads it); with none, the thirty-second floor alone applies,
 * as the recorder does for a track with no stated runtime.
 *
 * [ListeningStats.record] can't be called for this: it files every sample under *now*. And
 * [ListeningStats.importAll] replaces everything (a restore). So the existing months are read with
 * [ListeningStats.exportAll], the imported months are added into them here, and the whole set is
 * handed back to [ListeningStats.importAll], which also drops its open month and cached summary so
 * the Replay redraws. Listening sampled between that read and that write (well under a second,
 * the merge only — the export is read and folded before) is lost; an import is a rare, deliberate
 * act and that is the price of not editing the upstream file.
 *
 * ## Which track a play is
 *
 * Buckets key a track by [TrackEntry.id], which is a YouTube video id for the app's own plays (the
 * Replay row builds a `Song(videoId = id)` from it). A Spotify play has none. The play's song key
 * (core title + main artist, [ForkSpotifyExport.songKey]) is looked up among the tracks already in
 * the buckets: a song this phone has played keeps its row, id, album and art, so the imported plays
 * land on the same chart line as the app's. A song never played here is filed under
 * `spotify:<song key>` — keyed by the name, not by `spotify_track_uri`, so the account-data history
 * (which has no uri) and the extended one (which does) fall on the same row. Such a row has no
 * YouTube id: tapping it in Replay cannot play it until something matches it to YouTube Music (as
 * Prism's `ImportMatchWorker` does); that is not done here.
 *
 * ## Only the months the Replay keeps
 *
 * [ListeningStats] keeps 36 month files and, on opening a month, deletes the oldest beyond that.
 * An extended history reaches back to the account's first day; folding all of it in would make the
 * next month-open delete the oldest of them — and what survives would be chosen by count, not by
 * date. So only plays in the 36 calendar months ending this one are folded in; older ones are
 * counted as [Result.tooOld]. The per-month caps (600 tracks, 400 artists or albums, by time played)
 * that [ListeningStats] applies to the month it opens are applied here to each month imported into.
 *
 * ## Importing the same download twice counts once
 *
 * Sums can't be told apart afterwards, so what was folded in is remembered in a side file,
 * `filesDir/fork-spotify-history/seen.txt`: one line per play, `<core-title hash>\t<end epoch ms>`.
 * A new play is a duplicate when a remembered play of the same core title ended within 90 s of it,
 * each remembered play standing for one new play at most (Prism `ImportedIndex.kt:88`, WINDOW_MS:
 * the account data's times are to the minute, the extended ones to the second, and the two histories
 * may credit a different artist — the account data the song's, the extended the album's — so the
 * title, not the artist, is what is matched). That covers the same zip again, a newer download that
 * overlaps an older one, and the account data followed later by the extended history.
 *
 * The side file is not in backups. A Replay restored onto another phone and the same download
 * imported there again would count twice.
 */
object ForkSpotifyHistoryImport {

    private const val TAG = "BitChordSpotifyImport"
    private const val DIRECTORY = "fork-spotify-history"
    private const val SEEN = "seen.txt"

    /** As Prism's ImportedIndex.WINDOW_MS. */
    private const val WINDOW_MS = 90_000L

    /** ListeningRecorder.PLAY_FLOOR_MS and PLAY_CEILING_MS (private there). */
    private const val PLAY_FLOOR_MS = 30_000L
    private const val PLAY_CEILING_MS = 4 * 60 * 1000L

    /** ListeningStats.KEEP_MONTHS, MAX_TRACKS, MAX_NAMES (private there). */
    private const val KEEP_MONTHS = 36L
    private const val MAX_TRACKS = 600
    private const val MAX_NAMES = 400

    /** A single play longer than this is a clock fault, not listening (Prism HistoryImporter MAX_PLAY_MS). */
    private const val MAX_PLAY_MS = 6 * 3_600_000L

    /** As ListeningStats.ALBUM_KEY_SEPARATOR: ASCII 0x1F. */
    private val SEPARATOR = Char(31).toString()

    const val ID_PREFIX = "spotify:"

    private val lock = Mutex()

    /**
     * What an import did. [read] plays in the pick (after the extended-over-account rule);
     * [imported] folded in, of which [countedPlays] cleared the play threshold (the rest add minutes
     * only, as a skipped song does in the app); [duplicates] already imported before; [tooOld] older
     * than the months Replay keeps; [empty] played for 0 ms. [library] is parsed and not yet applied.
     */
    data class Result(
        val read: Int,
        val imported: Int,
        val countedPlays: Int,
        val minutes: Long,
        val duplicates: Int,
        val tooOld: Int,
        val empty: Int,
        val months: Int,
        val droppedAccountPlays: Int,
        val kinds: Set<ForkSpotifyExport.FileKind>,
        val skippedFiles: Int,
        val library: LibraryCounts,
    ) {
        val skipped: Int get() = tooOld + empty
    }

    data class LibraryCounts(val liked: Int, val albums: Int, val artists: Int, val playlists: Int, val playlistTracks: Int)

    /** Reads [uri] (a zip or one JSON file from the SAF picker) and folds its plays into the Replay. */
    suspend fun import(context: Context, uri: Uri): Result = lock.withLock {
        withContext(Dispatchers.IO) {
            val name = displayName(context, uri) ?: uri.lastPathSegment.orEmpty()
            val parsed = context.contentResolver.openInputStream(uri)?.use { ForkSpotifyExport.read(name, it) }
                ?: error("Could not open $uri")
            val seenFile = File(File(context.filesDir, DIRECTORY), SEEN)
            fold(parsed, seenFile).also { Log.d(TAG, "Spotify import: $it") }
        }
    }

    /**
     * The Web API's "Recent plays" ([com.music.bitchord.data.spotify.ForkSpotifyRecent]) folded in by the same rules
     * and the same seen-index as a data download, so a play brought by both (the live list now, the download later)
     * counts once. Spotify's list doesn't say how long a play was heard: each counts as the whole song (its length,
     * or [AVERAGE_PLAY_MS] when unknown), as the shared code documents, so each clears the play threshold.
     */
    internal suspend fun foldRecent(context: Context, plays: List<ForkSpotifyPlay>): Result = lock.withLock {
        withContext(Dispatchers.IO) {
            val parsed = ForkSpotifyExport.Parsed(
                plays = plays.map { p ->
                    val length = p.durationMs.takeIf { it > 0 } ?: AVERAGE_PLAY_MS
                    ForkSpotifyExport.Play(
                        title = p.title, artist = p.artist, album = p.album, uri = p.uri,
                        playedAt = p.playedAt, msPlayed = length, skipped = false, full = true,
                    )
                },
                library = ForkSpotifyExport.Library(),
                kinds = emptySet(),
                droppedAccountPlays = 0,
                skippedFiles = 0,
            )
            fold(parsed, File(File(context.filesDir, DIRECTORY), SEEN)).also { Log.d(TAG, "Spotify recent plays: ${it.imported} folded in, ${it.duplicates} already there") }
        }
    }

    private const val AVERAGE_PLAY_MS = 200_000L

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private suspend fun fold(parsed: ForkSpotifyExport.Parsed, seenFile: File): Result {
        val zone = ZoneId.systemDefault()
        val oldest = YearMonth.now(zone).minusMonths(KEEP_MONTHS - 1)
        val seen = SeenIndex.load(seenFile)

        // A song's length, from its plays that ran to their end.
        val lengths = HashMap<String, Long>()
        parsed.plays.forEach { p -> if (p.full) lengths.merge(p.key, p.msPlayed) { a, b -> maxOf(a, b) } }

        // Which row a song lands on: one this phone already has, by song key, else its own.
        val known = knownTracks(ListeningStats.exportAll())

        val delta = HashMap<String, Delta>()
        val newSeen = ArrayList<Pair<Long, Long>>()
        var imported = 0; var counted = 0; var ms = 0L; var dupes = 0; var old = 0; var empty = 0

        for (p in parsed.plays) {
            val played = p.msPlayed.coerceIn(0, MAX_PLAY_MS)
            if (played <= 0) { empty++; continue }
            val at = Instant.ofEpochMilli(p.playedAt).atZone(zone)
            val month = YearMonth.from(at)
            if (month < oldest) { old++; continue }
            val titleHash = hash(ForkSpotifyExport.coreTitle(p.title))
            if (seen.claim(titleHash, p.playedAt)) { dupes++; continue }
            newSeen += titleHash to p.playedAt

            val length = lengths[p.key] ?: 0L
            val threshold = if (length > 0) min(length / 2, PLAY_CEILING_MS).coerceAtLeast(PLAY_FLOOR_MS) else PLAY_FLOOR_MS
            val countsAsPlay = played >= threshold
            val base = known[p.key]
            val track = TrackEntry(
                id = base?.id ?: (ID_PREFIX + p.key),
                title = base?.title ?: p.title,
                artist = base?.artist ?: p.artist,
                album = base?.album ?: p.album,
                albumId = base?.albumId,
                artistId = base?.artistId,
                art = base?.art,
            )
            delta.getOrPut(month.toString()) { Delta(month.toString()) }.add(track, played, countsAsPlay, p.playedAt, at.dayOfMonth, at.hour)
            imported++; ms += played; if (countsAsPlay) counted++
        }

        if (delta.isNotEmpty()) {
            // Read again just before writing, so the window in which the player's samples could be
            // lost is the merge alone (see the class note).
            val existing = ListeningStats.exportAll().associateBy { it.month }
            val merged = (existing.keys + delta.keys).map { key ->
                val d = delta[key]
                val base = existing[key]
                when {
                    d == null -> base!!
                    else -> d.into(base ?: StoredBucket(month = key))
                }
            }
            ListeningStats.importAll(merged)
            seen.append(seenFile, newSeen)
        }

        val lib = parsed.library
        return Result(
            read = parsed.plays.size, imported = imported, countedPlays = counted, minutes = ms / 60_000,
            duplicates = dupes, tooOld = old, empty = empty, months = delta.size,
            droppedAccountPlays = parsed.droppedAccountPlays, kinds = parsed.kinds, skippedFiles = parsed.skippedFiles,
            library = LibraryCounts(lib.liked.size, lib.albums.size, lib.artists.size, lib.playlists.size, lib.playlists.sumOf { it.tracks.size }),
        )
    }

    /** The tracks already in the buckets, by song key; where several rows are one song, the most played one with a real id. */
    private fun knownTracks(buckets: List<StoredBucket>): Map<String, TrackEntry> {
        val best = HashMap<String, TrackEntry>()
        buckets.flatMap { it.tracks }.forEach { t ->
            if (t.title.isBlank() || t.artist.isBlank()) return@forEach
            val key = ForkSpotifyExport.songKey(t.title, t.artist)
            val current = best[key]
            val better = current == null ||
                (current.id.startsWith(ID_PREFIX) && !t.id.startsWith(ID_PREFIX)) ||
                (current.id.startsWith(ID_PREFIX) == t.id.startsWith(ID_PREFIX) && t.ms > current.ms)
            if (better) best[key] = t
        }
        return best
    }

    /**
     * One month's imported listening, filed with [ListeningStats.record]'s keys: tracks by id,
     * artists by lead artist lowercased, albums by album id or name + credit.
     */
    private class Delta(val month: String) {
        val tracks = LinkedHashMap<String, TrackEntry>()
        val artists = LinkedHashMap<String, NameEntry>()
        val albums = LinkedHashMap<String, NameEntry>()
        val hours = LongArray(24)
        val days = HashMap<Int, Long>()
        val trackDays = HashMap<String, DayStats>()
        val artistDays = HashMap<String, DayStats>()
        val albumDays = HashMap<String, DayStats>()

        fun add(song: TrackEntry, ms: Long, play: Boolean, at: Long, day: Int, hour: Int) {
            val dayKey = month + "-" + "%02d".format(Locale.ROOT, day)
            val p = if (play) 1 else 0
            val track = tracks.getOrPut(song.id) { song }
            track.ms += ms; track.plays += p; track.last = maxOf(track.last, at)
            track.days.bump(dayKey, ms, p)
            trackDays.bump(dayKey, ms, p)

            ListeningStats.primaryArtist(song.artist)?.let { name ->
                val artist = artists.getOrPut(name.lowercase(Locale.ROOT)) { NameEntry(name = name, art = song.art, id = song.artistId) }
                artist.ms += ms; artist.plays += p
                artist.days.bump(dayKey, ms, p)
                artistDays.bump(dayKey, ms, p)
            }
            song.album?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
                val key = song.albumId ?: (name.lowercase(Locale.ROOT) + SEPARATOR + song.artist.lowercase(Locale.ROOT))
                val album = albums.getOrPut(key) { NameEntry(name = name, sub = song.artist, art = song.art, id = song.albumId) }
                album.ms += ms; album.plays += p
                album.days.bump(dayKey, ms, p)
                albumDays.bump(dayKey, ms, p)
            }
            hours[hour] += ms
            days[day] = (days[day] ?: 0L) + ms
        }

        /** [base] with this month added in, capped as [ListeningStats] caps the month it opens. */
        fun into(base: StoredBucket): StoredBucket {
            val t = LinkedHashMap<String, TrackEntry>()
            base.tracks.forEach { e -> t.merge(e.id, e.copy(days = e.days.deepCopy())) { a, b -> a.also { it.absorb(b) } } }
            tracks.values.forEach { e -> t.merge(e.id, e) { a, b -> a.also { it.absorb(b) } } }

            fun names(stored: List<NameEntry>, mine: Map<String, NameEntry>, keyOf: (NameEntry) -> String): List<NameEntry> {
                val m = LinkedHashMap<String, NameEntry>()
                stored.forEach { e -> m.merge(keyOf(e), e.copy(days = e.days.deepCopy())) { a, b -> a.also { it.absorb(b) } } }
                mine.forEach { (k, e) -> m.merge(k, e) { a, b -> a.also { it.absorb(b) } } }
                return m.entries.sortedByDescending { it.value.ms }.take(MAX_NAMES).map { (k, e) -> e.copy(key = k) }
            }
            val artistList = names(base.artists, artists) { e ->
                (ListeningStats.primaryArtist(e.name) ?: e.name).lowercase(Locale.ROOT)
            }
            val albumList = names(base.albums, albums) { e ->
                e.id ?: (e.name.lowercase(Locale.ROOT) + SEPARATOR + e.sub.orEmpty().lowercase(Locale.ROOT))
            }

            fun subs(stored: Map<String, DayStats>?, mine: Map<String, DayStats>): Map<String, DayStats> {
                val m = HashMap<String, DayStats>()
                stored?.forEach { (k, v) -> m[k] = v.copy() }
                mine.forEach { (k, v) -> m.bump(k, v.ms, v.plays) }
                return m
            }
            val dayMap = HashMap(base.days).also { m -> days.forEach { (d, v) -> m[d] = (m[d] ?: 0L) + v } }
            return base.copy(
                tracks = t.values.sortedByDescending { it.ms }.take(MAX_TRACKS),
                artists = artistList,
                albums = albumList,
                hours = List(24) { base.hours.getOrElse(it) { 0L } + hours[it] },
                days = dayMap,
                trackDays = subs(base.trackDays, trackDays),
                artistDays = subs(base.artistDays, artistDays),
                albumDays = subs(base.albumDays, albumDays),
            )
        }
    }

    private fun MutableMap<String, DayStats>.bump(key: String, ms: Long, plays: Int) {
        val d = getOrPut(key) { DayStats() }
        d.ms += ms; d.plays += plays
    }

    private fun MutableMap<String, DayStats>.deepCopy(): MutableMap<String, DayStats> =
        mapValuesTo(LinkedHashMap()) { it.value.copy() }

    /** 64-bit FNV-1a of a core title: the side file holds no song names. */
    internal fun hash(s: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (ch in s) { h = h xor ch.code.toLong(); h *= 0x100000001b3L }
        return h
    }

    /**
     * Plays imported before, by core-title hash, each claimable once ([claim]): a play of the same
     * title within [WINDOW_MS] is the same play.
     */
    internal class SeenIndex private constructor(private val byTitle: Map<Long, Times>) {
        class Times(val at: LongArray) { val used = BooleanArray(at.size) }

        fun claim(title: Long, at: Long): Boolean {
            val t = byTitle[title] ?: return false
            var i = java.util.Arrays.binarySearch(t.at, at - WINDOW_MS).let { if (it < 0) -it - 1 else it }
            var best = -1
            var gap = Long.MAX_VALUE
            while (i < t.at.size && t.at[i] <= at + WINDOW_MS) {
                val d = abs(t.at[i] - at)
                if (!t.used[i] && d < gap) { best = i; gap = d }
                i++
            }
            if (best < 0) return false
            t.used[best] = true
            return true
        }

        fun append(file: File, plays: List<Pair<Long, Long>>) {
            if (plays.isEmpty()) return
            runCatching {
                file.parentFile?.mkdirs()
                file.appendText(plays.joinToString("") { (h, at) -> java.lang.Long.toHexString(h) + "\t" + at + "\n" })
            }.onFailure { Log.d(TAG, "Spotify import: could not note what was imported: ${it.message}") }
        }

        companion object {
            fun load(file: File): SeenIndex {
                val map = HashMap<Long, MutableList<Long>>()
                if (file.exists()) runCatching {
                    file.forEachLine { line ->
                        val tab = line.indexOf('\t')
                        if (tab <= 0) return@forEachLine
                        // One torn line (a kill mid-append) costs that line, not the whole index.
                        val h = runCatching { java.lang.Long.parseUnsignedLong(line.substring(0, tab), 16) }.getOrNull() ?: return@forEachLine
                        val at = line.substring(tab + 1).trim().toLongOrNull() ?: return@forEachLine
                        map.getOrPut(h) { ArrayList(2) } += at
                    }
                }
                return SeenIndex(map.mapValues { (_, v) -> Times(v.sorted().toLongArray()) })
            }
        }
    }
}
