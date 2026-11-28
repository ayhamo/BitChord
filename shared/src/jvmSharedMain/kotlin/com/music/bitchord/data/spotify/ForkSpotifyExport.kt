package com.music.bitchord.data.spotify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.InputStream
import java.io.PushbackInputStream
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Fork: Spotify's data download (Privacy page → "Download your data"), read without the network,
 * ported from Prism's `data/imports/SpotifyExport.kt` (1.8.1, whole file) and the parts of its
 * `ImportFiles.kt` (:30-70) and `ImportModels.kt` (:57-98) it leans on.
 *
 * Spotify offers two downloads and either can be picked as the zip or as the files taken out of it:
 *
 * - **Extended streaming history**, `Streaming_History_Audio_*.json` (older downloads: `endsong_*.json`):
 *   every play since the account began. `ts` is when the play *ended* (UTC, to the second);
 *   `ms_played`, `master_metadata_track_name`, `master_metadata_album_artist_name` (the album's
 *   artist, not always the song's), `master_metadata_album_album_name`, `spotify_track_uri`,
 *   `reason_end`, `skipped`. Podcast and audiobook plays have no track name and are left out.
 *   A play is *skipped* when `skipped` says so or when `reason_end` is `"fwdbtn"` (older files
 *   leave `skipped` null and only the reason tells); it ran to its end when `reason_end` is
 *   `"trackdone"`, and then `ms_played` is the song's whole length — the only length the download
 *   ever states, which the phone uses for the play threshold (Prism's `HistoryImporter.kt:105`,
 *   `seed.full`).
 * - **Account data**, `StreamingHistory_music_*.json` (older: `StreamingHistory*.json`): one year.
 *   `endTime` is `"yyyy-MM-dd HH:mm"` in UTC, to the minute; `artistName`, `trackName`, `msPlayed`.
 *   "Unknown Track" by "Unknown Artist" is a file on the listener's phone Spotify knew nothing about
 *   and is dropped. `StreamingHistory_podcast_*` and `Streaming_History_Video_*` are not music.
 * - `YourLibrary.json`: `tracks` (Liked Songs: `track`, `artist`, `album`, `uri`), `albums`
 *   (`album`, `artist`), `artists` (followed: `name`).
 * - `Playlist*.json`: `playlists[{name, uri?, items[{track{trackName, artistName, albumName, trackUri}}]}]`.
 *   Episodes and local files have no `track` and are skipped.
 *
 * When one pick holds both histories the extended one is the whole story and the account data's
 * is the same plays again, to the minute: the account plays are dropped ([Parsed.plays]). Prism
 * decides this before reading (`HistoryImports.kt:211`, `zipHasExtended`); here the account plays
 * are held aside while reading and let go at the end, so one pass over the zip is enough.
 *
 * Platform-neutral on purpose (no Android types): the phone hands in a SAF stream, the PC a file,
 * and the tests strings. [read] streams a zip entry by entry so a long extended history (a dozen
 * files of ~12 MB each) is never all held as text at once; [parse] takes already-read entries.
 */
object ForkSpotifyExport {

    enum class FileKind { EXTENDED, ACCOUNT, LIBRARY, PLAYLISTS }

    /**
     * One play. [playedAt] is when it ended (epoch ms, UTC), as both histories state it; [uri] is
     * `spotify:track:…` (extended history only); [full] it ran to its end, so [msPlayed] is its length.
     */
    data class Play(
        val title: String,
        val artist: String,
        val album: String?,
        val uri: String?,
        val playedAt: Long,
        val msPlayed: Long,
        val skipped: Boolean,
        val full: Boolean,
    ) {
        val key: String get() = songKey(title, artist)
    }

    data class Track(val title: String, val artist: String, val album: String? = null, val uri: String? = null) {
        val key: String get() = songKey(title, artist)
    }

    data class Album(val title: String, val artist: String)

    /** [uri]: Spotify's own id for the playlist, when the download names it (a renamed list is still the same one). */
    data class Playlist(val name: String, val tracks: List<Track>, val uri: String? = null)

    data class Library(
        val liked: List<Track> = emptyList(),
        val albums: List<Album> = emptyList(),
        val artists: List<String> = emptyList(),
        val playlists: List<Playlist> = emptyList(),
    ) {
        val isEmpty: Boolean get() = liked.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()

        operator fun plus(o: Library) = Library(
            liked = (liked + o.liked).distinctBy { it.key },
            albums = (albums + o.albums).distinctBy { norm(it.title) + "|" + norm(it.artist) },
            artists = (artists + o.artists).distinctBy { norm(it) },
            playlists = playlists + o.playlists,
        )
    }

    /**
     * What a pick held. [plays] oldest first; [kinds] which of Spotify's files were in it;
     * [droppedAccountPlays] account-data plays let go because the extended history was there too;
     * [skippedFiles] JSON files that are none of the above (podcasts, Wrapped, account details…).
     */
    data class Parsed(
        val plays: List<Play>,
        val library: Library,
        val kinds: Set<FileKind>,
        val droppedAccountPlays: Int,
        val skippedFiles: Int,
    )

    /** Which of Spotify's files [fileName] is (only its last path segment counts), or null. */
    fun kindOf(fileName: String): FileKind? {
        val n = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.ROOT)
        if (!n.endsWith(".json")) return null
        return when {
            n.startsWith("streaming_history_audio") || n.startsWith("endsong") -> FileKind.EXTENDED
            n.startsWith("streaminghistory_music") -> FileKind.ACCOUNT
            // Podcasts and video histories aren't music (Prism SpotifyExport.kt:44).
            n.startsWith("streaminghistory_podcast") || n.startsWith("streaming_history_video") -> null
            n.startsWith("streaminghistory") -> FileKind.ACCOUNT
            n == "yourlibrary.json" -> FileKind.LIBRARY
            n.startsWith("playlist") -> FileKind.PLAYLISTS
            else -> null
        }
    }

    /** [parse] over entries already in memory. */
    fun parse(entries: List<Pair<String, String>>): Parsed = parse(entries.asSequence())

    /**
     * Parses (fileName, text) entries. A sequence so a zip can be fed one entry at a time ([read]):
     * each file's text is parsed and released before the next is read.
     */
    fun parse(entries: Sequence<Pair<String, String>>): Parsed {
        val extended = ArrayList<Play>()
        val account = ArrayList<Play>()
        var library = Library()
        val kinds = LinkedHashSet<FileKind>()
        var skipped = 0
        for ((name, text) in entries) {
            when (val kind = kindOf(name)) {
                FileKind.EXTENDED -> { kinds += kind; rows(text).forEach { o -> extendedPlay(o)?.let(extended::add) } }
                FileKind.ACCOUNT -> { kinds += kind; rows(text).forEach { o -> accountPlay(o)?.let(account::add) } }
                FileKind.LIBRARY -> { kinds += kind; library += yourLibrary(objectOf(text)) }
                FileKind.PLAYLISTS -> { kinds += kind; library += playlists(objectOf(text)) }
                null -> if (name.endsWith(".json", ignoreCase = true)) skipped++
            }
        }
        // Both histories in one pick: the extended one alone (Prism HistoryImports.kt:210, :252).
        val useExtended = FileKind.EXTENDED in kinds
        val plays = (if (useExtended) extended else extended + account).sortedBy { it.playedAt }
        return Parsed(plays, library, kinds, if (useExtended) account.size else 0, skipped)
    }

    /**
     * Reads a picked file: a zip (sniffed by its "PK" signature, not its name — SAF often names a
     * download "document" or drops the extension) or one JSON file named [name].
     */
    fun read(name: String, input: InputStream): Parsed {
        val buffered = PushbackInputStream(input.buffered(), 4)
        val head = ByteArray(4)
        val n = buffered.read(head).coerceAtLeast(0)
        if (n > 0) buffered.unread(head, 0, n)
        val isZip = n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
        return if (isZip) parse(zipEntries(buffered)) else parse(sequenceOf(name to text(buffered)))
    }

    /**
     * A zip's JSON entries Spotify's files are among, as (last path segment, text), read lazily: only
     * entries [kindOf] knows are decoded (the rest are named with empty text so they are counted as
     * skipped without reading what may be a large unrelated file). The caller owns [input]; the
     * sequence must be consumed while it is open.
     */
    fun zipEntries(input: InputStream): Sequence<Pair<String, String>> = sequence {
        val zip = ZipInputStream(input)
        while (true) {
            val e = zip.nextEntry ?: break
            if (!e.isDirectory) {
                val name = e.name.substringAfterLast('/')
                when {
                    kindOf(name) != null -> yield(name to text(zip))
                    name.endsWith(".json", ignoreCase = true) -> yield(name to "")
                }
            }
            zip.closeEntry()
        }
    }

    // ── Rows ───────────────────────────────────────────────────────────────────────────────

    /** An extended-history play; null for podcasts, audiobooks and entries with no song (Prism SpotifyExport.kt:67). */
    internal fun extendedPlay(o: JsonObject): Play? {
        val title = o.str("master_metadata_track_name") ?: return null
        val artist = o.str("master_metadata_album_artist_name") ?: return null
        val end = o.str("ts")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
        val ms = (o.long("ms_played") ?: return null).coerceAtLeast(0)
        val reasonEnd = o.str("reason_end")
        return Play(
            title = title, artist = artist, album = o.str("master_metadata_album_album_name"),
            uri = o.str("spotify_track_uri"), playedAt = end, msPlayed = ms,
            skipped = o.bool("skipped") == true || reasonEnd == "fwdbtn",
            full = reasonEnd == "trackdone",
        )
    }

    private val ACCOUNT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** An account-data play ("endTime" to the minute, UTC); null for "Unknown Track" by "Unknown Artist" (Prism :85). */
    internal fun accountPlay(o: JsonObject): Play? {
        val title = o.str("trackName") ?: return null
        val artist = o.str("artistName") ?: return null
        if (title == "Unknown Track" && artist == "Unknown Artist") return null
        val end = o.str("endTime")?.let { t ->
            runCatching { LocalDateTime.parse(t.take(16), ACCOUNT_TIME).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
                ?: runCatching { Instant.parse(t).toEpochMilli() }.getOrNull()
        } ?: return null
        val ms = (o.long("msPlayed") ?: return null).coerceAtLeast(0)
        return Play(title, artist, album = null, uri = null, playedAt = end, msPlayed = ms, skipped = false, full = false)
    }

    internal fun yourLibrary(o: JsonObject?): Library {
        o ?: return Library()
        val tracks = (o["tracks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { t ->
            Track(t.str("track") ?: return@mapNotNull null, t.str("artist") ?: return@mapNotNull null, t.str("album"), t.str("uri"))
        }
        val albums = (o["albums"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { a ->
            Album(a.str("album") ?: return@mapNotNull null, a.str("artist") ?: return@mapNotNull null)
        }
        val artists = (o["artists"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") }
        return Library(liked = tracks.distinctBy { it.key }, albums = albums, artists = artists.distinct())
    }

    internal fun playlists(o: JsonObject?): Library {
        val lists = (o?.get("playlists") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { p ->
            val name = p.str("name") ?: return@mapNotNull null
            val tracks = (p["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { item ->
                // Episodes and the phone's own files ("localTrack") aren't songs to find.
                val t = item["track"] as? JsonObject ?: return@mapNotNull null
                Track(t.str("trackName") ?: return@mapNotNull null, t.str("artistName") ?: return@mapNotNull null, t.str("albumName"), t.str("trackUri"))
            }
            Playlist(name, tracks, p.str("uri"))
        }
        return Library(playlists = lists)
    }

    // ── Keys ───────────────────────────────────────────────────────────────────────────────

    /**
     * One key per song: its core title and its main artist (Prism `ImportKeys.songKey`). Letters of
     * every script are kept — the app's `normalizeForMatch` folds to ASCII and empties an Arabic or
     * CJK title, which would make every such song one key.
     */
    fun songKey(title: String, artist: String): String = coreTitle(title) + "|" + norm(mainArtist(artist))

    private val FEAT = Regex("\\s*[(\\[](?:feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val BRACKETS = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private val TAIL = Regex("\\s+[-–—]\\s+.*$")
    private val ARTIST_SPLIT = Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+|\\s*;\\s*", RegexOption.IGNORE_CASE)
    private val MARKS = Regex("\\p{M}+")

    /** "Song (feat. X) - Remastered 2011" → "song" (Prism `ImportKeys.core`). */
    fun coreTitle(title: String): String =
        norm(title.replace(FEAT, "").replace(BRACKETS, "").replace(TAIL, "")).ifEmpty { norm(title) }

    /**
     * "A feat. B" / "A; B" → "A". A comma and "&" stay inside the name: Spotify gives one artist per
     * play (Earth, Wind & Fire; Tyler, The Creator), as Prism's `ImportKeys.artists` notes.
     */
    fun mainArtist(credit: String): String =
        credit.split(ARTIST_SPLIT).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: credit.trim()

    /** Lowercased, accents off, anything but letters and digits to single spaces. */
    fun norm(s: String): String {
        val d = MARKS.replace(Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
        val out = StringBuilder(d.length)
        var space = false
        for (ch in d) {
            if (ch.isLetterOrDigit()) {
                if (space && out.isNotEmpty()) out.append(' ')
                out.append(ch); space = false
            } else space = true
        }
        return out.toString()
    }

    // ── JSON ───────────────────────────────────────────────────────────────────────────────

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** A file's array elements; nothing for a file cut short or not an array (Prism ImportFiles.kt:47 stops quietly too). */
    private fun rows(text: String): List<JsonObject> =
        (element(text) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun objectOf(text: String): JsonObject? = element(text) as? JsonObject

    private fun element(text: String): JsonElement? =
        if (text.isBlank()) null else runCatching { json.parseToJsonElement(text.removePrefix("﻿")) }.getOrNull()

    /** The whole of [input] as UTF-8 (BOM taken off by [element]); [input] is not closed (a zip entry). */
    private fun text(input: InputStream): String = input.readBytes().decodeToString()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }
}
