package com.music.bitchord.playback.smart.automixv2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Fork: Apple Music's own audio analysis read in place of the beat and vocal models, the extension's
 * spec/automix/apple-analysis.md (b89f347, blob 2c527ac9) ported from its `src/automix/apple-analysis.js`
 * (ae81f46). Pure: no network, no files ([ForkAppleAnalysisStore] in jvmSharedMain does those).
 *
 * - [onsetEnvelope]: rule 3, our copy's onset envelope (spectral flux of log magnitude, 10 ms hop,
 *   ~46 ms Hann frames, its 0.5 s moving mean taken off, over its mean, 11 ms late).
 * - [checkOffset]: rule 4, where Apple's beats sit on our copy (refusals, the comb score, the peak's
 *   flat-top middle, then the four steps in order).
 * - [toAnalysis]: rule 5, Apple's beats, bars, key and vocal activity moved by the offset into the
 *   fields our models give: the least-squares grid (5.1), the 59 s beat tracks (5.2), the key (5.4),
 *   the vocal mask (5.5) and `appleAnalysis` (5.7).
 *
 * Times are seconds on our (YouTube) copy unless named Apple's: YouTube time = Apple time + offset.
 * The JS rounds with Math.round (half up); [jsRound] does the same, so the lags and indices agree.
 */
object ForkAppleAnalysis {

    // ── rule 3 ──
    const val ENV_STEP_SEC = 0.01
    const val ENV_FRAME_SEC = 0.046
    const val ENV_MEAN_SEC = 0.5
    const val ENV_LATE_SEC = 0.011

    // ── rule 4 ──
    const val NEAR_SEC = 0.02
    const val SHIFT_RATIO = 1.7
    const val AGREE_SEC = 0.05
    const val EDGE_SEC = 60.0
    const val MIN_BEATS = 16
    const val MAX_DURATION_GAP_SEC = 2.5

    // ── rule 5 ──
    const val BEAT_WINDOW_SEC = 59.0
    const val GRID_TOL_BEATS = 0.1
    const val MAX_CONFIDENCE = 0.95
    const val KEY_CONFIDENCE = 0.8
    const val VOCAL_FPS = 10.0

    /** Rule 5.5: Apple's strengths on our vocal mask's scale (sung from 0.25, the planner's VOCAL_SUNG). */
    val VOCAL_LEVEL = mapOf("none" to 0.0, "very-low" to 0.05, "low" to 0.3, "medium" to 0.4, "high" to 0.7, "very-high" to 0.9)

    /** Rule 5.6's analysis-version suffix (rule 6): a change to rule 3, 4 or 5 raises it. */
    // +apple2 (2026-11-28): rule 5.8, a field Apple doesn't give keeps ours. +apple3 (2026-12-09, the extension's
    // 50c28fc): rule 5.1's 0.6 floor, a weak grid is the first 59 s' or none; an +apple2 one whose grids are both
    // 0.6 or more is kept (ForkAppleAnalysisStore.keptApple2).
    const val VERSION_SUFFIX = "+apple3"

    /**
     * Rule 5.1 (2026-12-09, the extension's 50c28fc): a grid under this gives way to the same fit over the first
     * 59 s, and under it that too is none (the beat model gives it); a tail grid under it is none. A song whose
     * tempo moves (I Like To Move It: 127.4 BPM at the start, 130 at the end) fits no one grid (0.14), so the next
     * song came in on it without beat match.
     */
    const val HEAD_GRID_WEAK = 0.6

    /**
     * Lays a song's Apple-made fields (rule 5.1 grid, 5.2 beat tracks, 5.4 key, 5.5 vocals) over its
     * analysis as Automix v2 reads it; set by `ForkAppleAnalysisStore.install`, called from
     * [ForkV2Automix.analysisOf] after the evidence is merged (so Apple's key, 0.8, wins over the evidence's).
     */
    @kotlin.concurrent.Volatile
    var overlay: ((String, ForkV2Analysis) -> Unit)? = null

    private val NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    internal val CAMELOT_MINOR = intArrayOf(5, 12, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10)
    internal val CAMELOT_MAJOR = intArrayOf(8, 3, 10, 5, 12, 7, 2, 9, 4, 11, 6, 1)

    // ---------------------------------------------------------------------------------------------
    // Apple's attributes (rule 2's table)

    class VocalSpan(val startMs: Double, val endMs: Double, val strength: String)

    /** `beginning` / `ending` / `main` of bpm, loudness (its `.value`) and energy; NaN where absent. */
    class Sections(val beginning: Double = Double.NaN, val ending: Double = Double.NaN, val main: Double = Double.NaN) {
        operator fun get(name: String): Double = when (name) {
            "beginning" -> beginning
            "ending" -> ending
            else -> main
        }
    }

    /** One song's `attributes` from amp-api's audio-analysis (rule 2). */
    class Attrs(
        val beatsMs: DoubleArray = DoubleArray(0),
        val barsMs: DoubleArray = DoubleArray(0),
        val keyTonic: String? = null,
        val keyMode: String? = null,
        /** null: Apple gave no `vocalActivity` list at all. */
        val vocalActivity: List<VocalSpan>? = null,
        val bpm: Sections = Sections(),
        val loudness: Sections = Sections(),
        val energy: Sections = Sections(),
    ) {
        companion object {
            /** From the parsed JSON ([ForkV2Json.parse]) of one `attributes` object. */
            @Suppress("UNCHECKED_CAST")
            fun fromJson(m: Map<String, Any?>?): Attrs {
                if (m == null) return Attrs()
                fun nums(o: Any?): DoubleArray = (o as? List<Any?>)?.mapNotNull { (it as? Number)?.toDouble() }?.toDoubleArray() ?: DoubleArray(0)
                fun sec(o: Any?, inner: Boolean): Sections {
                    val s = o as? Map<String, Any?> ?: return Sections()
                    fun v(k: String): Double {
                        val x = s[k]
                        return ((if (inner && x is Map<*, *>) x["value"] else x) as? Number)?.toDouble() ?: Double.NaN
                    }
                    return Sections(v("beginning"), v("ending"), v("main"))
                }
                val beats = m["beats"] as? Map<String, Any?>
                val main = (m["key"] as? Map<String, Any?>)?.get("main") as? Map<String, Any?>
                val vocal = (m["vocalActivity"] as? List<Any?>)?.mapNotNull { o ->
                    val s = o as? Map<String, Any?> ?: return@mapNotNull null
                    val a = (s["startInMilliseconds"] as? Number)?.toDouble() ?: return@mapNotNull null
                    val b = (s["endInMilliseconds"] as? Number)?.toDouble() ?: return@mapNotNull null
                    VocalSpan(a, b, s["strength"] as? String ?: "none")
                }
                return Attrs(
                    beatsMs = nums(beats?.get("beatsInMilliseconds")),
                    barsMs = nums(beats?.get("barsInMilliseconds")),
                    keyTonic = main?.get("tonic") as? String,
                    keyMode = main?.get("mode") as? String,
                    vocalActivity = vocal,
                    bpm = sec(m["bpm"], inner = false),
                    loudness = sec(m["loudness"], inner = true),
                    energy = sec(m["energy"], inner = false),
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // rule 3: the onset envelope

    /** Value i stands for time [start] + i · [step]. */
    class Envelope(val start: Double, val step: Double, val values: FloatArray)

    /** In-place radix-2 FFT, length a power of two. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
                    val nr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Rule 3: [mono] at [rate] Hz (any rate: the frame is the power of two at or over 46 ms, the hop
     * 10 ms). Both apps pass their DSP pass's 11 025 Hz buffer (512-point frames), the extension 22 050 Hz.
     */
    fun onsetEnvelope(mono: FloatArray, rate: Double): Envelope {
        var n = 1
        while (n < ENV_FRAME_SEC * rate) n = n shl 1
        val hop = max(1, jsRound(ENV_STEP_SEC * rate).toInt())
        val frames = max(0, (mono.size - n) / hop + 1)
        val bins = n / 2 + 1
        val win = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / n) }
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        var prev: DoubleArray? = null
        var cur = DoubleArray(bins)
        val flux = DoubleArray(frames)
        for (f in 0 until frames) {
            val o = f * hop
            for (i in 0 until n) { re[i] = mono[o + i] * win[i]; im[i] = 0.0 }
            fft(re, im)
            var s = 0.0
            for (k in 0 until bins) {
                cur[k] = ln(1 + 1000 * hypot(re[k], im[k]))
                if (prev != null) { val d = cur[k] - prev[k]; if (d > 0) s += d }
            }
            flux[f] = s
            val swap = prev ?: DoubleArray(bins)
            prev = cur
            cur = swap
        }
        val k = jsRound(ENV_MEAN_SEC / ENV_STEP_SEC).toInt()
        val half = k shr 1
        val out = FloatArray(frames)
        var acc = 0.0
        var sum = 0.0
        for (i in 0 until min(frames, half)) acc += flux[i]
        for (i in 0 until frames) {
            if (i + half < frames) acc += flux[i + half]
            if (i - half - 1 >= 0) acc -= flux[i - half - 1]
            val v = max(0.0, flux[i] - acc / k)
            out[i] = v.toFloat()
            sum += v
        }
        val mean = (sum / max(1, frames)).let { if (it == 0.0 || it.isNaN()) 1.0 else it }
        for (i in 0 until frames) out[i] = (out[i] / mean).toFloat()
        return Envelope((n / 2.0 - hop / 2.0) / rate + ENV_LATE_SEC, hop / rate, out)
    }

    // ---------------------------------------------------------------------------------------------
    // rule 4: the offset check

    /** The comb score at [lag]: the mean, over the beats moved by it, of the strongest of the three nearest values. */
    fun comb(env: Envelope, beats: DoubleArray, lag: Double): Double {
        val v = env.values
        var s = 0.0
        var c = 0
        for (b in beats) {
            val i = jsRound((b + lag - env.start) / env.step).toInt()
            if (i < 1 || i >= v.size - 1) continue
            s += max(v[i - 1], max(v[i], v[i + 1]))
            c++
        }
        return if (c >= 8) s / c else Double.NaN
    }

    private class Peak(val lag: Double, val score: Double)

    /** The best lag from −[halfSpan] to +[halfSpan] in 5 ms steps; on a flat top, its middle. */
    private fun peak(env: Envelope, beats: DoubleArray, halfSpan: Double): Peak {
        val steps = floor(2 * halfSpan / 0.005 + 1e-9).toInt()
        val lags = DoubleArray(steps + 1)
        val scores = DoubleArray(steps + 1)
        var best = Double.NEGATIVE_INFINITY
        var at = 0.0
        for (k in 0..steps) {
            val lag = -halfSpan + k * 0.005
            val s = comb(env, beats, lag)
            lags[k] = lag
            scores[k] = s
            if (s > best) { best = s; at = lag }
        }
        var sum = 0.0
        var n = 0
        for (k in lags.indices) if (abs(lags[k] - at) <= 0.015 + 1e-9 && scores[k] >= 0.99 * best) { sum += lags[k]; n++ }
        return Peak(jsRound((if (n > 0) sum / n else at) * 1000) / 1000, best)
    }

    /** Apple's beat times in seconds, sorted, without repeats or negatives. */
    fun beatsOf(a: Attrs): DoubleArray = clean(a.beatsMs)

    fun barsOf(a: Attrs): DoubleArray = clean(a.barsMs)

    private fun clean(ms: DoubleArray): DoubleArray = ms.filter { it.isFinite() && it >= 0 }.distinct().sorted().map { it / 1000 }.toDoubleArray()

    /** The median gap with gaps more than 20% off the rough median left out (when at least 4 are left). */
    private fun interval(beats: DoubleArray): Double {
        val gaps = DoubleArray(max(0, beats.size - 1)) { beats[it + 1] - beats[it] }
        val rough = median(gaps)
        val kept = gaps.filter { abs(it - rough) <= rough * 0.2 }.toDoubleArray()
        return median(if (kept.size >= 4) kept else gaps)
    }

    /** Rule 4's answer; YouTube time = Apple time + [offsetSec]. [ok] false: the models run instead. */
    class Check(
        val ok: Boolean,
        val offsetSec: Double?,
        val why: String,
        val peakSec: Double = Double.NaN,
        val peakScore: Double = Double.NaN,
        val ownScore: Double = Double.NaN,
    )

    const val WHY_ON_TIMES = "on Apple's times"
    const val WHY_MOVED = "moved"
    const val WHY_OWN_TIMES = "Apple's own times"
    const val WHY_NO_GRID = "Apple has no beat grid"
    const val WHY_TEMPO = "Apple tempo out of range"
    const val WHY_NOT_ON_COPY = "Apple's beats are not on our copy"

    /** Rule 4. [durationSec]: our copy's length; [appleDurationSec]: Apple's (`durationInMillis`); NaN: unknown. */
    fun checkOffset(a: Attrs, env: Envelope, durationSec: Double = Double.NaN, appleDurationSec: Double = Double.NaN): Check {
        val beats = beatsOf(a)
        if (beats.size < MIN_BEATS) return Check(false, null, WHY_NO_GRID)
        val ib = interval(beats)
        if (!(ib > 0) || 60 / ib < 40 || 60 / ib > 220) return Check(false, null, WHY_TEMPO)
        if (durationSec.isFinite() && appleDurationSec.isFinite() && abs(durationSec - appleDurationSec) > MAX_DURATION_GAP_SEC) {
            return Check(false, null, "another length (${fixed1(durationSec)} s, Apple ${fixed1(appleDurationSec)} s)")
        }
        val half = ib / 2
        val best = peak(env, beats, half)
        val s0 = comb(env, beats, 0.0)
        fun res(offset: Double?, why: String) = Check(offset != null, offset, why, best.lag, r3(best.score), r3(s0))
        if (!best.score.isFinite()) return res(null, "our copy is too short")
        if (abs(best.lag) <= NEAR_SEC) return res(best.lag, WHY_ON_TIMES)
        val end = env.values.size * env.step + env.start
        val head = beats.filter { it < EDGE_SEC }.toDoubleArray()
        val tail = beats.filter { it > end - EDGE_SEC }.toDoubleArray()
        if (best.score >= SHIFT_RATIO * s0 && head.size >= MIN_BEATS && tail.size >= MIN_BEATS) {
            val h = peak(env, head, half).lag
            val t = peak(env, tail, half).lag
            var d = abs(h - t) % ib
            d = min(d, ib - d)
            if (d <= AGREE_SEC) return res(best.lag, WHY_MOVED)
        }
        if (s0 >= comb(env, beats, half)) return res(0.0, WHY_OWN_TIMES)
        return res(null, WHY_NOT_ON_COPY)
    }

    // ---------------------------------------------------------------------------------------------
    // rule 5: into our analysis

    /** Rule 5.1: a constant grid through the beats (least squares over their indices), the bar phase from Apple's bars. */
    fun fitGrid(beats: DoubleArray, bars: DoubleArray): ForkV2Analysis.LocalGrid? {
        if (beats.size < MIN_BEATS) return null
        val rough = interval(beats)
        val n = beats.size
        val idx = IntArray(n)
        for (i in 1 until n) idx[i] = idx[i - 1] + max(1, jsRound((beats[i] - beats[i - 1]) / rough).toInt())
        val mx = idx.sum().toDouble() / n
        val my = beats.sum() / n
        var sxy = 0.0
        var sxx = 0.0
        for (i in 0 until n) { sxy += (idx[i] - mx) * (beats[i] - my); sxx += (idx[i] - mx) * (idx[i] - mx) }
        val ib = if (sxx > 0) sxy / sxx else rough
        val a = my - ib * mx
        var fit = 0
        for (i in 0 until n) if (abs(beats[i] - (a + ib * idx[i])) <= GRID_TOL_BEATS * ib) fit++
        val votes = IntArray(4)
        for (bar in bars) {
            if (bar < beats[0] - ib / 2 || bar > beats[n - 1] + ib / 2) continue
            val k = jsRound((bar - a) / ib).toInt()
            votes[((k % 4) + 4) % 4]++
        }
        val top = votes.max()
        val phase = votes.indexOfFirst { it == top }
        var k0 = ceil((beats[0] - a) / ib - 0.5).toInt()
        while (((k0 % 4) + 4) % 4 != phase) k0++
        val g = ForkV2Analysis.LocalGrid()
        g.bpm = 60 / ib
        g.beatIntervalSec = ib
        g.firstDownbeatSec = a + ib * k0
        g.gridConfidence = min(1.0, fit.toDouble() / n)
        return g
    }

    /** Rule 5.2: Apple's beats over [from]..[to] as a beat track, each bar on its nearest beat. Null under 8 beats. */
    fun track(beats: DoubleArray, bars: DoubleArray, from: Double, to: Double): ForkV2Analysis.BeatSide? {
        val b = beats.filter { it >= from && it <= to }.toDoubleArray()
        if (b.size < 8) return null
        val ib = interval(b)
        val down = LinkedHashSet<Double>()
        for (bar in bars) {
            var best = b[0]
            for (t in b) if (abs(t - bar) < abs(best - bar)) best = t
            // (audit 2026-11-28, apple-analysis.md 5.2, blob 66b20551; the extension's 36ce434): a bar counts
            // only when a beat of the window is within half a beat of it. The old test kept every bar within
            // half a beat of the window's span, so a bar just outside a window that starts or ends off the
            // first or last beat was moved onto that edge beat, a false downbeat.
            if (abs(best - bar) <= ib / 2) down.add(best)
        }
        var regular = 0
        for (i in 1 until b.size) if (abs(b[i] - b[i - 1] - ib) <= ib * 0.1) regular++
        val side = ForkV2Analysis.BeatSide()
        side.beats = DoubleArray(b.size) { r3(b[it]) }
        side.downbeats = down.map(::r3).toDoubleArray()
        side.bpm = 60 / ib
        side.confidence = min(MAX_CONFIDENCE, 0.35 + 0.6 * regular / (b.size - 1))
        return side
    }

    /** Rule 5.4's key: `keyName` in the spellings C … B, its Camelot number and letter, confidence 0.8. */
    class Key(val keyName: String, val camelotNum: Int, val camelotLetter: Char, val keyConfidence: Double)

    private val TONIC = Regex("^([A-Ga-g])([#♯b♭]*)$")

    fun keyOf(a: Attrs): Key? = keyOf(a.keyTonic, a.keyMode)

    fun keyOf(tonic: String?, mode: String?): Key? {
        val m = TONIC.find((tonic ?: "").trim()) ?: return null
        if (mode != "major" && mode != "minor") return null
        val base = when (m.groupValues[1].uppercase()) { "C" -> 0; "D" -> 2; "E" -> 4; "F" -> 5; "G" -> 7; "A" -> 9; else -> 11 }
        var shift = 0
        for (c in m.groupValues[2]) shift += if (c == '#' || c == '♯') 1 else -1
        val pc = (((base + shift) % 12) + 12) % 12
        val minor = mode == "minor"
        return Key("${NAMES[pc]} $mode", (if (minor) CAMELOT_MINOR else CAMELOT_MAJOR)[pc], if (minor) 'A' else 'B', KEY_CONFIDENCE)
    }

    /** A vocal window of the app's own (where its vocal model would have run). */
    class Window(val startSec: Double, val lengthSec: Double)

    /** Rule 5.5: Apple's vocal activity, moved by [offsetSec], as our mask over [windows], 10 values a second. */
    fun vocalsOf(a: Attrs, offsetSec: Double, windows: List<Window>): List<ForkV2Analysis.VocalWindow> {
        val list = a.vocalActivity ?: return emptyList()
        class S(val a: Double, val b: Double, val v: Double)
        val spans = list.map { S(it.startMs / 1000 + offsetSec, it.endMs / 1000 + offsetSec, VOCAL_LEVEL[it.strength] ?: 0.0) }.filter { it.b > it.a }
        return windows.map { w ->
            val count = floor(w.lengthSec * VOCAL_FPS).toInt() + 1
            val curve = FloatArray(count)
            for (i in 0 until count) {
                val t = w.startSec + i / VOCAL_FPS
                var v = 0.0
                for (s in spans) if (t >= s.a && t < s.b && s.v > v) v = s.v
                curve[i] = v.toFloat()
            }
            val out = ForkV2Analysis.VocalWindow()
            out.startSec = w.startSec
            out.fps = VOCAL_FPS
            out.curve = curve
            out
        }
    }

    /** Rule 5.7: where an analysis's grids, beats, key and vocals came from. */
    class Source(val id: String, val offsetSec: Double, val why: String)

    /** Rule 5's fields; [key] null when Apple gave no usable `key.main`. */
    class Mapped(
        /** Null: Apple's grid is under [HEAD_GRID_WEAK] over the whole song and its first 59 s (rule 5.1): ours stands. */
        val grid: ForkV2Analysis.LocalGrid?,
        val tailGrid: ForkV2Analysis.LocalGrid?,
        val headBeats: ForkV2Analysis.BeatSide?,
        val tailBeats: ForkV2Analysis.BeatSide?,
        val key: Key?,
        /** Null: Apple gives no `vocalActivity` (our vocal model's mask stands, rule 5.8). */
        val vocals: List<ForkV2Analysis.VocalWindow>?,
        var appleAnalysis: Source? = null,
    ) {
        /**
         * These fields onto [a] (the rest of [a] is our own copy's, rule 5.6). Rule 5.8 (2026-11-28, the
         * extension's 60bdfe9 `merge`): a field Apple gives none of (no usable key, too few beats for
         * `tailGrid` or a beat track, no vocal activity) is left as ours, and the key's three fields go
         * together. Before, a missing key or tail grid cleared ours.
         */
        fun applyTo(a: ForkV2Analysis) {
            // (rule 5.1: no grid of Apple's at 0.6 or more, the whole-song grid is ours, as the extension's merge)
            if (grid != null) {
                a.bpm = grid.bpm
                a.beatIntervalSec = grid.beatIntervalSec
                a.firstDownbeatSec = grid.firstDownbeatSec
                a.gridConfidence = grid.gridConfidence
            }
            if (tailGrid != null) {
                a.tailGrid = tailGrid
                a.tailGridKnown = true
            }
            headBeats?.let { a.headBeats = it }
            tailBeats?.let { a.tailBeats = it }
            if (key != null) {
                a.keyName = key.keyName
                a.camelotNum = key.camelotNum
                a.camelotLetter = key.camelotLetter
                a.keyConfidence = key.keyConfidence
            }
            if (!vocals.isNullOrEmpty()) a.vocals = vocals.toMutableList()
        }
    }

    /** Rule 5.8: which of our models still run for a song of [durationSec] Apple's analysis [m] was taken for. */
    class Missing(val beats: Boolean, val vocals: Boolean)

    /** Rule 5.8 (the extension's `missing`): the beat model when a beat field is none, the vocal model when the vocals are. */
    fun missing(m: Mapped, durationSec: Double): Missing {
        val long = durationSec > BEAT_WINDOW_SEC
        return Missing(
            beats = m.headBeats == null || (long && (m.tailGrid == null || m.tailBeats == null)),
            vocals = m.vocals == null,
        )
    }

    /** Rule 5: Apple's analysis moved by [offsetSec] over a song of [durationSec]; null when it has no grid. */
    fun toAnalysis(a: Attrs, offsetSec: Double, durationSec: Double, vocalWindows: List<Window> = emptyList()): Mapped? {
        val beats = beatsOf(a).map { it + offsetSec }.filter { it >= 0 && it <= durationSec }.toDoubleArray()
        val bars = barsOf(a).map { it + offsetSec }.toDoubleArray()
        val whole = fitGrid(beats, bars) ?: return null
        // Rule 5.1's floor: a weak whole-song grid gives way to the first 59 s' (the grid the next song comes in
        // on, the beat model's head window); under the floor that too, no grid and no head beats (the model's)
        val headTo = min(durationSec, BEAT_WINDOW_SEC)
        val head = if (whole.gridConfidence < HEAD_GRID_WEAK) fitGrid(beats.filter { it <= headTo }.toDoubleArray(), bars.filter { it <= headTo }.toDoubleArray()) else null
        val grid = if (head != null && head.gridConfidence >= HEAD_GRID_WEAK) head else whole
        val weak = grid.gridConfidence < HEAD_GRID_WEAK
        val tailFrom = max(0.0, durationSec - BEAT_WINDOW_SEC)
        val tail = fitGrid(beats.filter { it >= tailFrom }.toDoubleArray(), bars.filter { it >= tailFrom }.toDoubleArray())
            ?.takeIf { it.gridConfidence >= HEAD_GRID_WEAK }
        return Mapped(
            grid = if (weak) null else grid,
            tailGrid = tail,
            headBeats = if (weak) null else track(beats, bars, 0.0, headTo),
            tailBeats = if (durationSec > BEAT_WINDOW_SEC && tail != null) track(beats, bars, tailFrom, durationSec) else null,
            key = keyOf(a),
            vocals = if (a.vocalActivity == null) null else vocalsOf(a, offsetSec, vocalWindows), // (none: ours, rule 5.8)
        )
    }

    // ---------------------------------------------------------------------------------------------

    internal fun median(xs: DoubleArray): Double {
        if (xs.isEmpty()) return Double.NaN
        val s = xs.sortedArray()
        val n = s.size
        return if (n % 2 == 1) s[(n - 1) / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }

    /** JavaScript's Math.round: half up (also for negatives: −2.5 → −2). */
    internal fun jsRound(x: Double): Double = floor(x + 0.5)

    private fun r3(x: Double): Double = if (x.isFinite()) jsRound(x * 1000) / 1000 else x

    private fun fixed1(x: Double): String {
        val t = jsRound(x * 10).toLong()
        val sign = if (t < 0) "-" else ""
        val a = abs(t)
        return "$sign${a / 10}.${a % 10}"
    }
}
