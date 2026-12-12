package com.music.bitchord.playback.smart.automixv2

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.ForkAddonStream
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.playback.smart.AnalysisLog
import com.music.bitchord.playback.smart.BeatSide
import com.music.bitchord.playback.smart.CurveWindow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Fork: the platform side of Apple Music's analysis (the extension's spec/automix/apple-analysis.md,
 * b89f347; the extension's `bg-apple-analysis.js` and `host.js` wiring, ae81f46) shared by the phone
 * and the PC. The rules themselves are [ForkAppleAnalysis] (pure).
 *
 * - Rule 1, the setting "Use Apple Music's analysis", on by default ([enabled]); kept as a one-line file in
 *   [DIR_NAME] so both apps share this one store without a settings layer each. Either way, no saved
 *   analysis is redone.
 * - Rule 2, finding the song ([lookup]): ISRC first (`ForkAddonStream.songIsrc`), of several the one
 *   closest in length; else a catalog search ranked by the addon track matcher ([TrackMatcher], the
 *   port of protocol.md §7); then `audio-analysis`. Through [ampGet], set by each app to its Apple Music
 *   canvas client's authenticated GET (the web player token, storefront `us`). The Apple song id, its
 *   length and the attributes are kept per video id on disk (`<id>.attrs.json`); a song not on Apple is
 *   remembered for the session only, a network failure not at all (tried again next time).
 * - Rules 3-5 inside each app's analyser: [prefetch] when the pass starts (the lookup runs alongside the
 *   decode, at most [WAIT_MS]), [check] on the DSP pass's whole-song mono buffer (the onset envelope and
 *   the offset check), then [take] in place of the beat model and the vocal model.
 * - Rule 5.7 / 6: what Apple made is kept as `<id>.json` (`appleAnalysis` and the mapped grids, beat
 *   tracks, key and vocal mask) under [VERSION]; Automix v2 lays it over the song's analysis
 *   ([applyOverlay], from `ForkV2Automix.analysisOf`). An overlay of another version is ignored.
 * - Rule 7: every failure is quiet, one log line (AnalysisLog) saying why, and the models run.
 */
object ForkAppleAnalysisStore {

    const val DIR_NAME = "automix_apple"

    /** Rule 6: raised with any change to rules 3-5 ([ForkAppleAnalysis.VERSION_SUFFIX]'s number). */
    const val VERSION = "apple3"

    /**
     * Rule 6 (2026-12-09, the extension's 50c28fc): an overlay made under `apple2` that rule 5.1's 0.6 floor changes
     * nothing in (its grid and tail grid both 0.6 or more, or no tail grid) is kept, not redone.
     */
    private const val APPLE2 = "apple2"

    internal fun keptApple2(m: Map<*, *>): Boolean {
        if (m["version"] != APPLE2) return false
        fun conf(o: Any?) = ((o as? Map<*, *>)?.get("gridConfidence") as? Number)?.toDouble()
        val g = conf(m["grid"]) ?: return false
        val t = m["tailGrid"]
        return g >= ForkAppleAnalysis.HEAD_GRID_WEAK && (t == null || (conf(t) ?: 0.0) >= ForkAppleAnalysis.HEAD_GRID_WEAK)
    }

    /**
     * Rule 6 with 5.8 (2026-11-28): a song whose saved analysis Apple's analysis made under an older [VERSION]
     * (its overlay file says so) is analysed again once: `AnalysisStore.load` drops it through this. The new pass
     * writes an overlay of this version, or removes the old one when Apple's isn't used, so it is not redone again.
     */
    fun staleAnalysis(id: String): Boolean {
        val d = dir ?: return false
        if (id.isBlank()) return false
        return staleIds.computeIfAbsent(id) {
            val f = File(d, "${safe(id)}.json")
            f.isFile && runCatching { (ForkV2Json.parse(f.readText()) as Map<*, *>).let { it["version"] != VERSION && !keptApple2(it) } }.getOrDefault(true)
        }
    }

    private val staleIds = ConcurrentHashMap<String, Boolean>()

    /** Rule 1's words, on both apps. */
    const val SETTING_TITLE = "Use Apple Music's analysis"
    const val SETTING_SUBTITLE = "Automix reads Apple Music's own beats, bars, key and vocals for a song it has, instead of running its models (about 4 times faster); its own analysis when Apple doesn't have the song"

    /** The extension's APPLE_WAIT_MS: the lookup's longest wait (the decode runs alongside). */
    const val WAIT_MS = 15_000L

    private const val STOREFRONT = "us"
    private const val AMP = "https://amp-api.music.apple.com/v1/catalog/$STOREFRONT"
    private const val SETTING_FILE = "setting.txt"

    @Volatile
    private var dir: File? = null

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /**
     * Each app's authenticated amp-api GET: a full URL → the body, null on any failure (no token, a
     * refusal, the network). Set by the phone's `AppleMusicCanvas` and the PC's `DesktopAppleMusicCanvas`.
     */
    @Volatile
    var ampGet: ((String) -> String?)? = null

    /** Keeps the store in [base]/[DIR_NAME] (the folder Automix v2's evidence is beside). Idempotent. */
    fun install(base: File) {
        val d = File(base, DIR_NAME)
        if (dir == d) return
        d.mkdirs()
        dir = d
        _enabled.value = runCatching { File(d, SETTING_FILE).readText().trim() != "off" }.getOrDefault(true)
        overlays.clear()
        noOverlay.clear()
        staleIds.clear()
        ForkAppleAnalysis.overlay = ::applyOverlay
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        dir?.let { d -> runCatching { File(d, SETTING_FILE).writeText(if (on) "on" else "off") } }
    }

    // ---------------------------------------------------------------------------------------------
    // what each app knows of a song (the analysers have only its id)

    class Meta(val title: String, val artist: String, val album: String?, val durationSec: Double)

    private val meta = ConcurrentHashMap<String, Meta>()

    /** Told a song's title, artist, album and length when its analysis is asked for (the lookup needs them). */
    fun noteSong(id: String, title: String?, artist: String?, album: String?, durationSec: Double) {
        if (id.isBlank() || title.isNullOrBlank()) return
        // Audit 2026-11-28 item 17: a note without a length (Best Mix's queue rows without `durationText`)
        // keeps the length a caller that knew it (the playing service) noted, instead of overwriting it with NaN.
        val length = if (durationSec > 0) durationSec else meta[id]?.durationSec?.takeIf { it > 0 } ?: durationSec
        meta[id] = Meta(title, artist.orEmpty(), album?.takeIf { it.isNotBlank() }, length)
        if (meta.size > 2000) meta.keys.take(500).forEach { meta.remove(it) }
    }

    fun noteSong(song: Song, durationSec: Double = Double.NaN) {
        val d = if (durationSec > 0) durationSec else TrackMatcher.secondsOf(song.durationText)?.toDouble() ?: Double.NaN
        noteSong(song.videoId, song.title, song.artist, song.albumName, d)
    }

    // ---------------------------------------------------------------------------------------------
    // rule 2: finding the song and its analysis

    /** The song on Apple: its id, its length (`durationInMillis`) and its analysis attributes. */
    class Found(val appleId: String, val durationSec: Double, val attrs: ForkAppleAnalysis.Attrs, val raw: Map<String, Any?>)

    private val found = ConcurrentHashMap<String, Found>()
    private val notOnApple = ConcurrentHashMap.newKeySet<String>()
    private val asks = ConcurrentHashMap<String, CompletableFuture<Found?>>()
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "fork-apple-analysis").apply { isDaemon = true } }

    private fun log(line: String) = AnalysisLog.warn("Apple analysis: $line")

    /** Starts [id]'s lookup in the background (when the setting is on); [check] waits for it. */
    fun prefetch(id: String) {
        if (!_enabled.value || id.isBlank()) return
        ask(id)
    }

    private fun ask(id: String): CompletableFuture<Found?> =
        asks.computeIfAbsent(id) { CompletableFuture.supplyAsync({ runCatching { lookup(id) }.getOrNull() }, pool) }
            .also { f -> f.whenComplete { _, _ -> asks.remove(id, f) } }

    /** [id]'s Apple analysis, waiting at most [WAIT_MS]; null: not found or failed (logged). */
    fun await(id: String): Found? = runCatching { ask(id).get(WAIT_MS, TimeUnit.MILLISECONDS) }
        .onFailure { log("$id: Apple took too long") }.getOrNull()

    /** Rule 2, blocking (network). Null: not found, no analysis, or a failure (each logged once). */
    fun lookup(id: String): Found? {
        found[id]?.let { f -> if (id !in guessed || !((meta[id]?.durationSec ?: 0.0) > 0)) return f }
        if (id in notOnApple) return null
        readFound(id)?.let { found[id] = it; return it }
        val get = ampGet ?: return null.also { log("$id: no Apple Music client") }
        val m = meta[id] ?: return null.also { log("$id: not looked for (no title)") }
        val song = findSong(get, id, m) ?: return null
        val body = get("$AMP/audio-analysis?ids=${enc(song.first)}") ?: return null.also { log("$id: the analysis request failed") }
        @Suppress("UNCHECKED_CAST")
        val raw = runCatching {
            val data = (ForkV2Json.parse(body) as Map<String, Any?>)["data"] as? List<Any?>
            data?.firstNotNullOfOrNull { (it as? Map<String, Any?>)?.takeIf { d -> d["id"]?.toString() == song.first }?.get("attributes") as? Map<String, Any?> }
        }.getOrNull()
        if (raw == null) {
            notOnApple += id
            log("$id: Apple has no analysis for ${song.first}")
            return null
        }
        val f = Found(song.first, song.second, ForkAppleAnalysis.Attrs.fromJson(raw), raw)
        found[id] = f
        if (m.durationSec > 0) {
            guessed -= id
            writeFound(id, f)
        } else {
            guessed += id
        }
        return f
    }

    /**
     * Ids whose [found] row was picked without a length (audit 2026-11-28 item 17): the ISRC path then takes the
     * first row and the matcher scores no length, so a single and its extended cut are a toss-up. Such a row is
     * kept for this session only, never written to `<id>.attrs.json`, and looked up again once a length is known;
     * written for good, the analyser's 2.5 s length gate refused the wrong cut on every later pass.
     */
    private val guessed = ConcurrentHashMap.newKeySet<String>()

    /** (Apple id, length in s), or null: ISRC first, else the search and the track matcher. */
    @Suppress("UNCHECKED_CAST")
    private fun findSong(get: (String) -> String?, id: String, m: Meta): Pair<String, Double>? {
        fun rows(body: String?, search: Boolean): List<Map<String, Any?>>? = runCatching {
            val root = ForkV2Json.parse(body ?: return null) as Map<String, Any?>
            val data = if (search) ((root["results"] as? Map<String, Any?>)?.get("songs") as? Map<String, Any?>)?.get("data") else root["data"]
            (data as? List<Any?>).orEmpty().mapNotNull { it as? Map<String, Any?> }
        }.getOrNull()
        fun attrs(r: Map<String, Any?>) = r["attributes"] as? Map<String, Any?> ?: emptyMap()
        fun lengthOf(r: Map<String, Any?>) = ((attrs(r)["durationInMillis"] as? Number)?.toDouble() ?: 0.0) / 1000
        val isrc = ForkAddonStream.songIsrc(id)
        if (!isrc.isNullOrBlank()) {
            val list = rows(get("$AMP/songs?filter%5Bisrc%5D=${enc(isrc.uppercase())}"), search = false)
            if (!list.isNullOrEmpty()) {
                val pick = if (m.durationSec > 0) list.minBy { abs(lengthOf(it) - m.durationSec) } else list.first()
                return (pick["id"]?.toString() ?: return null) to lengthOf(pick)
            }
        }
        val term = "${m.title} ${m.artist}".trim()
        val body = get("$AMP/search?term=${enc(term)}&types=songs&limit=10")
            ?: return null.also { log("$id: the Apple search failed") }
        // (audit 2026-11-28, the extension's 36ce434: a failed search is not "not on Apple Music". A failed
        // request already returned above; an answer that can't be read is a failure too, not kept either.)
        val list = rows(body, search = true) ?: return null.also { log("$id: the Apple search answer was unreadable") }
        val songs = list.mapNotNull { r ->
            val a = attrs(r)
            val appleId = r["id"]?.toString() ?: return@mapNotNull null
            val secs = lengthOf(r).roundToInt()
            Song(
                videoId = appleId,
                title = a["name"] as? String ?: "",
                artist = a["artistName"] as? String ?: "",
                thumbnailUrl = null,
                durationText = if (secs > 0) "${secs / 60}:${(secs % 60).toString().padStart(2, '0')}" else null,
                albumName = a["albumName"] as? String,
                isExplicit = (a["contentRating"] as? String)?.let { it == "explicit" },
            ) to lengthOf(r)
        }
        val target = TrackMatcher.Target(m.title, m.artist, m.durationSec.takeIf { it > 0 }?.roundToInt(), m.album, null, false, isrc)
        val best = TrackMatcher.best(songs.map { it.first }, target)
        if (best == null) {
            notOnApple += id
            log("$id: not on Apple Music")
            return null
        }
        return best.videoId to songs.first { it.first.videoId == best.videoId }.second
    }

    private fun enc(s: String) = URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun readFound(id: String): Found? {
        val f = dir?.let { File(it, "${safe(id)}.attrs.json") }?.takeIf { it.isFile } ?: return null
        @Suppress("UNCHECKED_CAST")
        return runCatching {
            val m = ForkV2Json.parse(f.readText()) as Map<String, Any?>
            val raw = m["attrs"] as Map<String, Any?>
            Found(m["appleId"].toString(), (m["durationSec"] as Number).toDouble(), ForkAppleAnalysis.Attrs.fromJson(raw), raw)
        }.getOrNull()
    }

    private fun writeFound(id: String, f: Found) {
        val d = dir ?: return
        runCatching { File(d, "${safe(id)}.attrs.json").writeText(ForkV2Json.write(linkedMapOf("appleId" to f.appleId, "durationSec" to f.durationSec, "attrs" to f.raw))) }
    }

    // ---------------------------------------------------------------------------------------------
    // rules 3-5 inside the analysers

    private class Checked(val found: Found, val check: ForkAppleAnalysis.Check)

    private val checked = ConcurrentHashMap<String, Checked>()

    /**
     * Rules 3 and 4 on the DSP pass's whole-song [mono] at [rate] Hz (the same buffer Automix v2's
     * evidence is measured on). Waits for [prefetch]'s lookup. Never throws.
     */
    fun check(id: String, mono: FloatArray, rate: Double, durationSec: Double) {
        checked.remove(id)
        if (!_enabled.value) return
        runCatching {
            val f = await(id) ?: return
            val env = ForkAppleAnalysis.onsetEnvelope(mono, rate)
            val c = ForkAppleAnalysis.checkOffset(f.attrs, env, durationSec, f.durationSec)
            if (!c.ok) log("$id: not used (${c.why}): our models") else checked[id] = Checked(f, c)
        }.onFailure { log("$id: not used (${it.message}): our models") }
    }

    /**
     * What replaces the models' output in the analyser's TrackAnalysis. Rule 5.8: a null field is one Apple
     * gives none of, and the analyser runs its model for it (a null [headSide] or, on a song over 59 s,
     * [tailSide]: the beat model on that span; null [vocalWindows]: the vocal model on its windows).
     */
    class Take(val headSide: BeatSide?, val tailSide: BeatSide?, val vocalWindows: List<CurveWindow>?, val source: ForkAppleAnalysis.Source)

    /** Whether [check] passed for [id] (the analyser then skips both models). */
    fun usable(id: String): Boolean = checked.containsKey(id)

    /**
     * Rule 5 for [id] after a passed [check]: the beat tracks and the vocal mask over [windows] (where
     * the app's vocal model would have run: (start, end) in seconds), and the overlay kept for Automix
     * v2. Null: the models' output stands; a stale overlay is then removed.
     */
    fun take(id: String, durationSec: Double, windows: List<Pair<Double, Double>>): Take? {
        val c = checked.remove(id)
        if (c == null) {
            dropOverlay(id)
            return null
        }
        return runCatching {
            val offset = c.check.offsetSec ?: 0.0
            val mapped = ForkAppleAnalysis.toAnalysis(c.found.attrs, offset, durationSec, windows.map { ForkAppleAnalysis.Window(it.first, it.second - it.first) })
                ?: return null.also { dropOverlay(id); log("$id: not used (${ForkAppleAnalysis.WHY_NO_GRID}): our models") }
            val source = ForkAppleAnalysis.Source(c.found.appleId, offset, c.check.why)
            mapped.appleAnalysis = source
            writeOverlay(id, mapped)
            log("$id: from Apple Music's analysis (${source.id}, ${source.why}, offset ${(offset * 1000).roundToInt()} ms)")
            val missing = ForkAppleAnalysis.missing(mapped, durationSec)
            if (missing.beats || missing.vocals) log("$id: Apple gives no ${listOfNotNull("beats".takeIf { missing.beats }, "vocals".takeIf { missing.vocals }).joinToString(" or ")} here: our model for those (rule 5.8)")
            Take(
                mapped.headBeats?.let(::side),
                // a short song's tail is its head, as the analysers' own spans; a long song's missing tail: the model's (5.8)
                (if (durationSec > ForkAppleAnalysis.BEAT_WINDOW_SEC) mapped.tailBeats else mapped.headBeats)?.let(::side),
                mapped.vocals?.map { CurveWindow(it.startSec, it.fps, it.curve) },
                source,
            )
        }.onFailure { dropOverlay(id); log("$id: not used (${it.message}): our models") }.getOrNull()
    }

    private fun side(s: ForkV2Analysis.BeatSide) = BeatSide(beats = s.beats.toList(), downbeats = s.downbeats.toList(), bpm = s.bpm, confidence = s.confidence)

    // ---------------------------------------------------------------------------------------------
    // the overlay Automix v2 reads (rules 5.1, 5.4, 5.7, 6)

    private val overlays = ConcurrentHashMap<String, ForkAppleAnalysis.Mapped>()
    private val noOverlay = ConcurrentHashMap.newKeySet<String>()

    /** [id]'s Apple-made fields onto [a] (Automix v2's view of its analysis); nothing when Apple didn't make it. */
    fun applyOverlay(id: String, a: ForkV2Analysis) {
        overlay(id)?.applyTo(a)
    }

    /** Whether [id]'s analysis came from Apple (rule 5.7), and how. */
    fun sourceOf(id: String): ForkAppleAnalysis.Source? = overlay(id)?.appleAnalysis

    fun overlay(id: String): ForkAppleAnalysis.Mapped? {
        if (id.isBlank()) return null
        overlays[id]?.let { return it }
        if (id in noOverlay) return null
        val read = readOverlay(id)
        if (read == null) noOverlay += id else overlays[id] = read
        return read
    }

    private fun dropOverlay(id: String) {
        staleIds.remove(id)
        overlays.remove(id)
        noOverlay += id
        dir?.let { runCatching { File(it, "${safe(id)}.json").delete() } }
    }

    private fun grid(g: ForkV2Analysis.LocalGrid?) = g?.let { linkedMapOf("bpm" to it.bpm, "beatIntervalSec" to it.beatIntervalSec, "firstDownbeatSec" to it.firstDownbeatSec, "gridConfidence" to it.gridConfidence) }

    private fun beats(s: ForkV2Analysis.BeatSide?) = s?.let { linkedMapOf("beats" to it.beats, "downbeats" to it.downbeats, "bpm" to it.bpm, "confidence" to it.confidence) }

    private fun writeOverlay(id: String, m: ForkAppleAnalysis.Mapped) {
        staleIds.remove(id)
        overlays[id] = m
        noOverlay.remove(id)
        val d = dir ?: return
        val src = m.appleAnalysis
        val json = linkedMapOf<String, Any?>(
            "version" to VERSION,
            "appleAnalysis" to src?.let { linkedMapOf("id" to it.id, "offsetSec" to it.offsetSec, "why" to it.why) },
            "grid" to grid(m.grid),
            "tailGrid" to grid(m.tailGrid),
            "headBeats" to beats(m.headBeats),
            "tailBeats" to beats(m.tailBeats),
            "key" to m.key?.let { linkedMapOf("keyName" to it.keyName, "num" to it.camelotNum, "letter" to it.camelotLetter.toString(), "keyConfidence" to it.keyConfidence) },
            "vocals" to m.vocals?.map { linkedMapOf("startSec" to it.startSec, "fps" to it.fps, "curve" to it.curve) },
        )
        runCatching { File(d, "${safe(id)}.json").writeText(ForkV2Json.write(json)) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun readOverlay(id: String): ForkAppleAnalysis.Mapped? {
        val f = dir?.let { File(it, "${safe(id)}.json") }?.takeIf { it.isFile } ?: return null
        return runCatching {
            val m = ForkV2Json.parse(f.readText()) as Map<String, Any?>
            if (m["version"] != VERSION && !keptApple2(m)) return null
            fun d(o: Any?) = (o as? Number)?.toDouble() ?: Double.NaN
            fun arr(o: Any?) = (o as? List<Any?>).orEmpty().map { d(it) }.toDoubleArray()
            fun g(o: Any?) = (o as? Map<String, Any?>)?.let {
                ForkV2Analysis.LocalGrid().apply { bpm = d(it["bpm"]); beatIntervalSec = d(it["beatIntervalSec"]); firstDownbeatSec = d(it["firstDownbeatSec"]); gridConfidence = d(it["gridConfidence"]) }
            }
            fun b(o: Any?) = (o as? Map<String, Any?>)?.let {
                ForkV2Analysis.BeatSide().apply { beats = arr(it["beats"]); downbeats = arr(it["downbeats"]); bpm = d(it["bpm"]); confidence = d(it["confidence"]) }
            }
            val k = m["key"] as? Map<String, Any?>
            val src = m["appleAnalysis"] as? Map<String, Any?>
            ForkAppleAnalysis.Mapped(
                grid = g(m["grid"]), // (null: Apple's grid under rule 5.1's floor, ours stands)
                tailGrid = g(m["tailGrid"]),
                headBeats = b(m["headBeats"]),
                tailBeats = b(m["tailBeats"]),
                key = k?.let { ForkAppleAnalysis.Key(it["keyName"] as String, d(it["num"]).toInt(), (it["letter"] as String)[0], d(it["keyConfidence"])) },
                vocals = (m["vocals"] as? List<Any?>)?.mapNotNull { o -> // (none: Apple gave no vocal activity, rule 5.8)
                    val w = o as? Map<String, Any?> ?: return@mapNotNull null
                    ForkV2Analysis.VocalWindow().apply {
                        startSec = d(w["startSec"]); fps = d(w["fps"])
                        curve = (w["curve"] as? List<Any?>).orEmpty().map { d(it).toFloat() }.toFloatArray()
                    }
                },
                appleAnalysis = src?.let { ForkAppleAnalysis.Source(it["id"].toString(), d(it["offsetSec"]), it["why"].toString()) },
            )
        }.getOrNull()
    }
}
