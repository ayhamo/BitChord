package com.music.bitchord.data.spotify

import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/** Named text files the platform keeps for the Spotify features (the phone's files dir, the PC's app data dir). */
interface ForkSpotifyFiles {
    /** The file's text, or null when there is none. */
    fun read(name: String): String?
    /** Replaces the file (atomically where the platform can). */
    fun write(name: String, text: String)
    fun delete(name: String)
}

/**
 * How Spotify songs are named and compared, ported from Prism's `ImportKeys.kt`: one key per song from its core title
 * and main artist (so the same song from Liked Songs, a playlist and the top list is matched once), the title without
 * the brackets and tails that don't name the recording, and the words that do name another recording.
 *
 * [norm] is Prism's `SearchRank.norm` (lower case, punctuation dropped without a gap, "&" as "and") built on
 * BitChord's own [TrackMatcher.normalize] and [TrackMatcher.foldLatin] instead of a second copy: those already fold
 * NFKC, CJK brackets and Latin accents the way the source resolver compares titles. Unlike Prism, combining marks of
 * other scripts are kept, for the reason [TrackMatcher.foldLatin] gives (Hindi's matras tell words apart).
 */
object ForkSpotifyKeys {
    fun norm(s: String): String {
        val d = TrackMatcher.foldLatin(TrackMatcher.normalize(s))
        val out = StringBuilder(d.length)
        var space = false
        var i = 0
        while (i < d.length) {
            val cp = d.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isWhitespace(cp) -> space = true
                isWordPart(cp) -> {
                    if (space && out.isNotEmpty()) out.append(' ')
                    space = false
                    out.appendCodePoint(cp)
                }
                // Anything else goes without leaving a gap: "AC/DC" is "acdc".
            }
        }
        return out.toString()
    }

    private fun isWordPart(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER,
        Character.OTHER_LETTER, Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK -> true
        else -> false
    }

    /**
     * "A feat. B" / "A ft. B" / "A; B": the artists named. A comma, "&" and "x" stay inside a name (Earth, Wind & Fire;
     * Tyler, The Creator): Spotify gives one artist per entry already.
     */
    fun artists(credit: String): List<String> =
        credit.split(Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+|\\s*;\\s*", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotEmpty() }

    /** The main artist of a credit. A YouTube channel "Artist - Topic" is the artist. */
    fun mainArtist(credit: String): String = artists(credit.removeSuffix(" - Topic")).firstOrNull() ?: credit.trim()

    /** One key per song: its core title and main artist. */
    fun songKey(title: String, artist: String): String = core(title) + "|" + norm(mainArtist(artist))

    fun key(t: ForkSpotifyWebTrack): String = songKey(t.title, t.artist)

    private val FEAT = Regex("\\s*[(\\[](?:feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val BRACKETS = Regex("\\s*[(\\[][^)\\]]*[)\\]]")
    private val TAIL = Regex("\\s+[-–—]\\s+.*$")

    /** "Song (feat. X) - Remastered 2011" -> "song". */
    fun core(title: String): String = norm(title.replace(FEAT, "").replace(BRACKETS, "").replace(TAIL, "")).ifEmpty { norm(title) }

    /** The words that make a recording another version, only from the brackets and the tail ("Live Forever" isn't live). */
    fun versionMarks(title: String): Set<String> {
        val extra = (BRACKETS.findAll(title.replace(FEAT, "")).map { it.value } + TAIL.findAll(title).map { it.value }).joinToString(" ")
        val t = " " + norm(extra) + " "
        if (t.isBlank()) return emptySet()
        return MARKS.filter { (_, words) -> words.any { t.contains(" $it ") } }.keys
    }

    /** Version marks that are never the song itself: a candidate with one the track hasn't is a knock-off. */
    val KNOCKOFFS = setOf("karaoke", "cover", "instrumental", "sped up", "slowed", "tribute", "8d")

    private val MARKS: Map<String, List<String>> = linkedMapOf(
        "live" to listOf("live", "en vivo", "ao vivo", "en directo", "live at", "concert"),
        "acoustic" to listOf("acoustic", "acustico", "acoustique", "stripped"),
        "remaster" to listOf("remaster", "remastered", "remasterizado", "remasterise"),
        "demo" to listOf("demo"),
        // Not "mix" alone: "Original Mix" is the song.
        "remix" to listOf("remix", "rmx", "vip mix", "rework", "flip"),
        "edit" to listOf("edit", "radio edit"),
        "extended" to listOf("extended", "club mix"),
        "instrumental" to listOf("instrumental"),
        "unplugged" to listOf("unplugged"),
        "acapella" to listOf("acapella", "a cappella"),
        "orchestral" to listOf("orchestral", "symphonic"),
        "rerecorded" to listOf("taylors version", "rerecorded", "re recorded"),
        "sped up" to listOf("sped up", "speed up", "nightcore"),
        "slowed" to listOf("slowed", "reverb"),
        "karaoke" to listOf("karaoke", "made famous"),
        "cover" to listOf("cover"),
        "tribute" to listOf("tribute"),
        "8d" to listOf("8d"),
        "mono" to listOf("mono"),
        "clean" to listOf("clean"),
    )
}

enum class ForkSpotifyMatchStatus { PENDING, SURE, REVIEW, NONE }

/** A Spotify song to find on YouTube Music. Lengths in ms, 0 when unknown. */
data class ForkSpotifyTrackToMatch(
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0,
    /** The longest play of it: the song is at least this long. */
    val atLeastMs: Long = 0,
    val isrc: String? = null,
)

data class ForkSpotifyMatchResult(val status: ForkSpotifyMatchStatus, val song: Song?, val candidates: List<Song>)

/**
 * Prism's sure/unsure judge (`imports/TrackMatcher.kt:36-182`), kept apart from BitChord's [TrackMatcher] because it
 * answers a different question: not "which stream plays this", but "may this be liked, or put in a playlist, on the
 * listener's account without asking". A wrong like is visible on the account, so only [ForkSpotifyMatchStatus.SURE]
 * results are ever written anywhere.
 *
 * 1. The ISRC, when known, is searched first: a result with the right title and artist is the recording.
 * 2. Else "title main-artist" in YouTube Music's song search, each result held to the track: the same artist, the same
 *    core title, no knock-off the track isn't (karaoke, cover, sped up...), not shorter than its longest play.
 * 3. Then the bracket-less title once more, when the first query found nothing.
 *
 * The length decides: within [SURE_MS] sure, a remaster within [REMASTER_MS] sure, further off "review". Without a
 * length, the first result that fits every rule is sure.
 */
object ForkSpotifyJudge {
    const val SURE_MS = 3_000L
    const val LOOK_MS = 10_000L
    const val REMASTER_MS = 2_000L

    private val FEAT = Regex("\\s*[(\\[](?:feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val CREDIT_SPLIT = Regex("\\s*(?:,|&|•|\\s+x\\s+|\\s+and\\s+)\\s*", RegexOption.IGNORE_CASE)

    fun queryFor(t: ForkSpotifyTrackToMatch) = "${t.title.replace(FEAT, "").trim()} ${ForkSpotifyKeys.mainArtist(t.artist)}".trim()

    /** The second try, when the first finds nothing: the title without its brackets. */
    fun plainQuery(t: ForkSpotifyTrackToMatch) = "${ForkSpotifyKeys.core(t.title)} ${ForkSpotifyKeys.norm(ForkSpotifyKeys.mainArtist(t.artist))}".trim()

    /** Finds [t] through [search] (the caller wires YouTube Music's SONGS search). */
    suspend fun match(t: ForkSpotifyTrackToMatch, search: suspend (String) -> List<Song>): ForkSpotifyMatchResult {
        t.isrc?.takeIf { it.isNotBlank() }?.let { isrc ->
            val r = judge(t, runCatching { search(isrc) }.getOrDefault(emptyList()))
            if (r.status == ForkSpotifyMatchStatus.SURE) return r
        }
        val r = judge(t, search(queryFor(t)))
        // A title with words in brackets YouTube writes otherwise: once more with the title alone.
        if (r.status == ForkSpotifyMatchStatus.NONE && ForkSpotifyKeys.core(t.title) != ForkSpotifyKeys.norm(t.title)) {
            val again = judge(t, runCatching { search(plainQuery(t)) }.getOrDefault(emptyList()))
            if (again.status != ForkSpotifyMatchStatus.NONE) return again
        }
        return r
    }

    private fun artistKey(name: String) = ForkSpotifyKeys.norm(name).removePrefix("the ").replace(" ", "")

    private fun creditNames(song: Song): List<String> =
        song.artists.map { it.name }.ifEmpty { song.artist.split(CREDIT_SPLIT) } + song.artist

    private fun sameArtist(track: Set<String>, trackCredit: String, song: Song): Boolean = creditNames(song).any { name ->
        val k = artistKey(name)
        k.isNotEmpty() && (k in track || track.any { x -> x.length >= 4 && k.length >= 4 && (k.contains(x) || x.contains(k)) })
    } || TrackMatcher.sharesArtist(trackCredit, song.artist)

    /** 0..1: how alike two core titles are (word overlap; one inside the other for titles without spaces). */
    internal fun likeness(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val wa = a.split(" ").toSet()
        val wb = b.split(" ").toSet()
        val words = wa.intersect(wb).size.toDouble() / wa.union(wb).size
        val inside = if (a.contains(b) || b.contains(a)) minOf(a.length, b.length).toDouble() / maxOf(a.length, b.length) else 0.0
        return maxOf(words, inside)
    }

    private class Scored(
        val song: Song, val rank: Int, val artistOk: Boolean, val titleOk: Boolean, val titleNear: Boolean,
        val marksSame: Boolean, val onlyRemaster: Boolean, val knockoff: Boolean, val delta: Long?, val tooShort: Boolean,
        val extraNotes: Boolean, val explicit: Boolean,
    )

    /** Judges [candidates] (YouTube's order) against [t]. */
    fun judge(t: ForkSpotifyTrackToMatch, candidates: List<Song>): ForkSpotifyMatchResult {
        val tCore = ForkSpotifyKeys.core(t.title)
        val tMarks = ForkSpotifyKeys.versionMarks(t.title)
        val tArtists = (ForkSpotifyKeys.artists(t.artist) + t.artist).map(::artistKey).filter { it.isNotEmpty() }.toSet()
        val scored = candidates.distinctBy { it.videoId }.mapIndexed { i, s ->
            val cCore = ForkSpotifyKeys.core(s.title)
            val cMarks = ForkSpotifyKeys.versionMarks(s.title)
            val ms = (TrackMatcher.secondsOf(s.durationText) ?: 0) * 1000L
            Scored(
                song = s, rank = i, artistOk = sameArtist(tArtists, t.artist, s), titleOk = cCore == tCore,
                titleNear = likeness(cCore, tCore) >= 0.6,
                // Remasters of different years are different masters (Hey Jude's 2009 and 2015).
                marksSame = cMarks == tMarks && sameRemasterYear(s.title, t.title),
                onlyRemaster = (cMarks - "remaster") == (tMarks - "remaster") && sameRemasterYear(s.title, t.title),
                knockoff = (cMarks - tMarks).any { it in ForkSpotifyKeys.KNOCKOFFS },
                delta = if (t.durationMs > 0 && ms > 0) abs(ms - t.durationMs) else null,
                tooShort = t.atLeastMs > 0 && ms > 0 && ms < t.atLeastMs - SURE_MS,
                extraNotes = extraNotes(s.title, t.title),
                explicit = s.isExplicit == true,
            )
        }
        val fits = scored.filter { it.artistOk && it.titleNear && !it.knockoff && !it.tooShort }
        fun review(first: Scored?) = ForkSpotifyMatchResult(ForkSpotifyMatchStatus.REVIEW, first?.song, top3(first, fits.ifEmpty { scored }))
        val exact = fits.filter { it.titleOk && !it.song.isVideo && (it.marksSame || it.onlyRemaster) }
        if (exact.isNotEmpty()) {
            if (t.durationMs > 0) {
                val closest = exact.filter { it.delta != null }.minWithOrNull(
                    compareBy<Scored> { it.delta }.thenBy { if (it.marksSame) 0 else 1 }.thenBy { if (it.explicit) 0 else 1 }.thenBy { it.rank },
                )
                if (closest != null) {
                    val d = closest.delta!!
                    val sure = if (closest.marksSame) d <= SURE_MS else d <= REMASTER_MS
                    return if (sure) ForkSpotifyMatchResult(ForkSpotifyMatchStatus.SURE, closest.song, top3(closest, fits)) else review(closest)
                }
            }
            // No length to hold it to: the first that fits every rule (the explicit twin when YouTube lists both next
            // to each other). A title with more in its brackets than the track's isn't sure either.
            val plain = exact.filter { it.marksSame && !it.extraNotes }
            if (plain.isNotEmpty()) {
                val first = plain.first()
                val explicitTwin = plain.firstOrNull { it.explicit && it.rank <= first.rank + 2 && it.delta == first.delta }
                val pick = if (!first.explicit && explicitTwin != null) explicitTwin else first
                return ForkSpotifyMatchResult(ForkSpotifyMatchStatus.SURE, pick.song, top3(pick, fits))
            }
            return review(exact.first())
        }
        if (fits.isNotEmpty()) {
            val best = fits.sortedWith(
                compareBy<Scored> { if (it.titleOk) 0 else 1 }.thenBy { if (it.marksSame) 0 else 1 }.thenBy { it.delta ?: Long.MAX_VALUE }.thenBy { it.rank },
            ).first()
            return review(best)
        }
        // The right title under another name for the artist ("Ye" for Kanye West, a name in another script).
        val namedOtherwise = scored.firstOrNull { it.titleOk && !it.knockoff && !it.tooShort && it.marksSame && !it.song.isVideo }
        if (namedOtherwise != null) return ForkSpotifyMatchResult(ForkSpotifyMatchStatus.REVIEW, namedOtherwise.song, top3(namedOtherwise, scored))
        return ForkSpotifyMatchResult(ForkSpotifyMatchStatus.NONE, null, emptyList())
    }

    private val YEAR = Regex("\\b(19|20)\\d\\d\\b")

    /** Both name the year of their remaster and the years differ: false. */
    internal fun sameRemasterYear(a: String, b: String): Boolean {
        fun year(s: String) = s.takeIf { ForkSpotifyKeys.versionMarks(it).contains("remaster") }
            ?.let { Regex("[(\\[][^)\\]]*[)\\]]|\\s+[-–—]\\s+.*$").findAll(it).joinToString(" ") { m -> m.value } }
            ?.let { YEAR.find(it)?.value }
        val ya = year(a) ?: return true
        val yb = year(b) ?: return true
        return ya == yb
    }

    /** Notes that only say what a recording is (or where it's from): they don't make it another song. */
    private val NOTE_WORDS = setOf(
        "version", "edition", "remaster", "remastered", "original", "album", "single", "explicit", "clean", "mono", "stereo",
        "deluxe", "bonus", "track", "edit", "radio", "mix", "live", "acoustic", "remix", "demo", "instrumental", "taylors", "from", "the", "vault",
    )

    /** [candidate]'s brackets hold words that are neither in [track]'s title nor only notes ("feat. ...", "From ...", years). */
    internal fun extraNotes(candidate: String, track: String): Boolean {
        val trackWords = ForkSpotifyKeys.norm(track).split(" ").toSet()
        return Regex("[(\\[]([^)\\]]*)[)\\]]").findAll(candidate).map { ForkSpotifyKeys.norm(it.groupValues[1]) }
            .filterNot { it.startsWith("feat ") || it.startsWith("ft ") || it.startsWith("featuring ") || it.startsWith("with ") || it.startsWith("from ") }
            .any { note -> note.split(" ").any { w -> w.isNotEmpty() && w !in trackWords && w !in NOTE_WORDS && !w.all(Char::isDigit) } }
    }

    private fun top3(first: Scored?, rest: List<Scored>): List<Song> =
        (listOfNotNull(first) + rest.filter { it !== first }).map { it.song }.distinctBy { it.videoId }.take(3)

    /** Spotify tracks as [Song]s for judging Spotify's own search (the URI as the id), as Prism's `LikesPlan.asSongs`. */
    fun asSongs(tracks: List<ForkSpotifyWebTrack>): List<Song> = tracks.map {
        val sec = (it.durationMs / 1000).toInt()
        Song(
            videoId = it.uri, title = it.title, artist = it.artists.joinToString(", "), thumbnailUrl = it.image,
            durationText = if (sec > 0) "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}" else null,
            artists = it.artists.map { a -> ArtistRef(a) }, albumName = it.album, isExplicit = it.explicit,
        )
    }
}

/** One Spotify song's match bookkeeping. [videoId] is the pick for SURE, the best guess for REVIEW. */
@Serializable
data class ForkSpotifyMatch(
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0,
    val isrc: String? = null,
    val uri: String? = null,
    val status: ForkSpotifyMatchStatus = ForkSpotifyMatchStatus.PENDING,
    val videoId: String? = null,
    /** Up to three candidates for a REVIEW, so a UI can let the listener pick ([ForkSpotifyMatchCache.pick]). */
    val candidates: List<String> = emptyList(),
    val triedAt: Long = 0,
)

@Serializable
data class ForkSpotifyMatchBook(val matches: Map<String, ForkSpotifyMatch> = emptyMap())

/**
 * Prism's match bookkeeping (`SpotifyQueue.kt` over its `import_matches` table) as one JSON file: song key ->
 * [ForkSpotifyMatch]. Shared by likes, playlists and the top list, so a song is looked up on YouTube Music once
 * whichever feature brought it. Spotify's exact length and ISRC are kept, which [ForkSpotifyJudge] uses first; a NONE
 * is tried again after [RETRY_NONE_MS], or at once when an ISRC arrives later.
 */
class ForkSpotifyMatchCache(
    private val files: ForkSpotifyFiles,
    /** YouTube Music's SONGS search (the caller wires `YtMusicRepository.search(q, SearchFilter.SONGS)`). */
    private val search: suspend (String) -> List<Song>,
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    @Volatile private var book: ForkSpotifyMatchBook? = null

    private fun load(): ForkSpotifyMatchBook = book ?: (files.read(FILE)?.let {
        runCatching { json.decodeFromString(ForkSpotifyMatchBook.serializer(), it) }.getOrNull()
    } ?: ForkSpotifyMatchBook()).also { book = it }

    private fun edit(change: (MutableMap<String, ForkSpotifyMatch>) -> Unit) = synchronized(lock) {
        val m = load().matches.toMutableMap()
        change(m)
        val next = ForkSpotifyMatchBook(m)
        files.write(FILE, json.encodeToString(ForkSpotifyMatchBook.serializer(), next))
        book = next
    }

    fun all(): Map<String, ForkSpotifyMatch> = synchronized(lock) { load().matches }

    fun get(key: String): ForkSpotifyMatch? = all()[key]

    /** Lines [tracks] up for matching; songs already there get Spotify's length and ISRC if they hadn't them. */
    fun remember(tracks: List<ForkSpotifyWebTrack>) {
        val list = tracks.filter { it.artist.isNotBlank() }.distinctBy(ForkSpotifyKeys::key)
        if (list.isEmpty()) return
        val known = all()
        val changed = list.mapNotNull { t ->
            val k = ForkSpotifyKeys.key(t)
            val old = known[k] ?: return@mapNotNull k to ForkSpotifyMatch(
                t.title.take(MAX), t.artist.take(MAX), t.album?.take(MAX), t.durationMs, t.isrc, t.uri,
            )
            val gotIsrc = old.isrc == null && t.isrc != null
            val gotLength = old.durationMs <= 0 && t.durationMs > 0
            if (!gotIsrc && !gotLength && old.uri != null) return@mapNotNull null
            k to old.copy(
                isrc = old.isrc ?: t.isrc, durationMs = if (gotLength) t.durationMs else old.durationMs, uri = old.uri ?: t.uri,
                // Nothing was found by name: with an ISRC now, it's worth another look.
                status = if (gotIsrc && old.status == ForkSpotifyMatchStatus.NONE) ForkSpotifyMatchStatus.PENDING else old.status,
            )
        }
        if (changed.isNotEmpty()) edit { m -> changed.forEach { (k, v) -> m[k] = v } }
    }

    /** Of [keys], those due a lookup: never tried, or found nothing more than a week ago. */
    fun pending(keys: Collection<String>): Set<String> {
        val m = all()
        val t = now()
        return keys.filterTo(LinkedHashSet()) { k ->
            val e = m[k] ?: return@filterTo false
            e.status == ForkSpotifyMatchStatus.PENDING || (e.status == ForkSpotifyMatchStatus.NONE && t - e.triedAt >= RETRY_NONE_MS)
        }
    }

    /** The YouTube Music video ids [keys] were surely matched to (or the listener picked), by key. */
    fun matched(keys: Collection<String>): Map<String, String> {
        val m = all()
        return keys.mapNotNull { k -> m[k]?.takeIf { it.status == ForkSpotifyMatchStatus.SURE }?.videoId?.let { k to it } }.toMap()
    }

    /** Looks up to [limit] of [keys] that are due, [gapMs] apart; returns how many were looked up. */
    suspend fun matchPending(keys: Collection<String>, limit: Int, gapMs: Long = GAP_MS): Int {
        val todo = pending(keys).take(limit)
        var done = 0
        for (k in todo) {
            if (done > 0) pause(gapMs)
            matchOne(k)
            done++
        }
        return done
    }

    /** Looks one key up now. A failed search leaves it pending. */
    suspend fun matchOne(key: String): ForkSpotifyMatch? {
        val e = get(key) ?: return null
        val r = try {
            ForkSpotifyJudge.match(ForkSpotifyTrackToMatch(e.title, e.artist, e.album, e.durationMs, 0, e.isrc), search)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            return e
        }
        val next = e.copy(status = r.status, videoId = r.song?.videoId, candidates = r.candidates.map { it.videoId }, triedAt = now())
        edit { it[key] = next }
        return next
    }

    /** The listener chose [videoId] for a REVIEW (or overrode any match): it counts as sure from now on. */
    fun pick(key: String, videoId: String) = edit { m -> m[key]?.let { m[key] = it.copy(status = ForkSpotifyMatchStatus.SURE, videoId = videoId, triedAt = now()) } }

    fun counts(): Map<ForkSpotifyMatchStatus, Int> = all().values.groupingBy { it.status }.eachCount()

    fun forget() = synchronized(lock) { files.delete(FILE); book = null }

    companion object {
        const val FILE = "spotify_matches.json"
        const val GAP_MS = 400L
        const val RETRY_NONE_MS = 7 * 86_400_000L
        private const val MAX = 300
    }
}
