package com.music.bitchord.playback.smart.automixv2

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Fork: Best Mix, the extension's spec/automix/best-mix.md (b89f347, blob fdf226ae) ported from its
 * `src/automix/best-mix.js` (b89f347): the songs coming up reordered so the transitions between them
 * are as good as they can be. Pure: the queue read and rewrite are each app's (`ForkBestMixUi` in
 * sharedUi holds the action, the apps its queue).
 *
 * - [fromOurs] / [fromApple]: rule 3, a song's head (first 30 s) and tail (last 30 s) summaries.
 * - [predict] / [harmony] / [tempoGap]: rule 4, the predicted cost of a tail into a head.
 * - [optimize]: rule 5, nearest neighbour then Or-opt moves of 1-3 songs.
 * - [sortQueue]: rules 2, 5 and 6, the runs split by songs without a summary, each run checked by the
 *   planner at 3 plans per song; [planned] turns a [ForkV2Planner.Plan] into rule 6's cost.
 *
 * Audit of 2026-11-28 (best-mix.md blob e5329c0f, cases 82cda328; the extension's b2c2cca): a song never
 * follows another copy of itself (the same video twice in the queue, or the playing song again): such a
 * pair costs [SAME_SONG] and is never planned (rule 4); [Result.sorted] counts only the songs with a
 * summary (rule 8).
 */
object ForkBestMix {

    const val EDGE_SEC = 30.0
    const val MAX_SONGS = 50
    const val STYLE_CLASH = 0.9
    const val MAX_TEMPO_GAP = 0.12 // the planner's beat-match limit (ForkV2Planner.V2_MAX_STRETCH; 8% until the extension's ff58096)
    const val PLAY_OUT = 20.0
    const val BEAT_MATCH = 9.0
    const val PLANS_PER_SONG = 3
    const val MAX_MOVE = 3

    /** Rule 4: a song after another copy of itself. */
    const val SAME_SONG = 1000.0

    // rule 6's table
    const val PLANNED_CLEAN = 0.0
    const val PLANNED_WARNED = 4.0
    const val PLANNED_BRIDGE = 8.0
    const val PLANNED_FADE = 12.0
    const val PLANNED_HANDOFF = 20.0
    const val PLANNED_FAILED = 40.0

    const val VOCAL_SUNG = 0.25
    const val MIN_VOCAL_COVER_SEC = 10.0
    private val APPLE_SUNG = setOf("low", "medium", "high", "very-high")

    /** Rule 8: refused with fewer than 3 summaries. */
    const val NOT_ENOUGH = "not enough songs with an analysis"

    // ── rule 3 ──

    data class Camelot(val num: Int, val letter: Char)

    /** One edge of a song; null: the source lacks the field (rule 4's terms that need it are left out). */
    data class Edge(
        val bpm: Double? = null,
        val key: Camelot? = null,
        val subBass: Double? = null,
        val loudness: Double? = null,
        val energy: Double? = null,
        val vocal: Double? = null,
    )

    class Summary(val head: Edge, val tail: Edge, val source: String = "ours") {
        /** Whether any field is known; one with none is no summary (rule 4 can't tell its pairs apart). */
        val hasData: Boolean get() = head.known || tail.known
    }

    private val Edge.known: Boolean get() = bpm != null || key != null || subBass != null || loudness != null || energy != null || vocal != null

    private fun num(x: Double?): Double? = x?.takeIf { it.isFinite() }

    private fun edgeSpan(durationSec: Double, tail: Boolean): DoubleArray =
        if (tail) doubleArrayOf(max(0.0, durationSec - EDGE_SEC), durationSec) else doubleArrayOf(0.0, min(durationSec, EDGE_SEC))

    private fun loudnessOver(c: ForkV2Analysis.Curve?, span: DoubleArray): Double? {
        if (c == null || c.values.isEmpty() || !(c.step > 0)) return null
        var s = 0.0
        var n = 0
        for (i in c.values.indices) {
            val t = c.start + i * c.step
            if (t < span[0] || t >= span[1]) continue
            s += 10.0.pow(c.values[i] / 10)
            n++
        }
        return if (n > 0 && s > 0) 10 * log10(s / n) - 0.691 else null
    }

    private fun energyOver(a: ForkV2Analysis, span: DoubleArray): Double? {
        val c = a.energyCurve
        if (c.isEmpty() || !(a.energy > 0) || !(a.durationSec > 0)) return null
        val w = a.durationSec / c.size
        val i0 = max(0, min(c.size - 1, floor(span[0] / w).toInt()))
        val i1 = max(i0, min(c.size - 1, floor(max(span[0], span[1] - 1e-6) / w).toInt()))
        var s = 0.0
        for (i in i0..i1) s += c[i]
        return s / (i1 - i0 + 1) / a.energy
    }

    private fun vocalOver(vocals: List<ForkV2Analysis.VocalWindow>, span: DoubleArray): Double? {
        if (vocals.isEmpty()) return null
        var covered = 0.0
        var sung = 0.0
        val step = 0.1
        var t = span[0]
        while (t < span[1]) {
            var v: Double? = null
            for (w in vocals) {
                val i = ForkAppleAnalysis.jsRound((t - w.startSec) * w.fps).toInt()
                if (i >= 0 && i < w.curve.size && w.curve[i].isFinite()) { v = w.curve[i].toDouble(); break }
            }
            if (v != null) {
                covered += step
                if (v >= VOCAL_SUNG) sung += step
            }
            t += step
        }
        return if (covered >= MIN_VOCAL_COVER_SEC) sung / covered else null
    }

    /** Rule 3: head and tail from our saved analysis (as Automix v2 reads it, evidence merged in). */
    fun fromOurs(a: ForkV2Analysis): Summary {
        val d = a.durationSec
        val key = if (a.camelotNum > 0 && a.keyConfidence >= 0.5) Camelot(a.camelotNum, a.camelotLetter) else null
        fun edge(tail: Boolean): Edge {
            val span = edgeSpan(d, tail)
            val bpm = if (tail) (a.tailGrid?.bpm ?: a.tailBeats?.bpm ?: a.bpm) else (a.headBeats?.bpm ?: a.bpm)
            return Edge(
                bpm = num(bpm), key = key, subBass = num(a.subBassRatio), loudness = loudnessOver(a.loudnessCurve, span),
                energy = energyOver(a, span), vocal = vocalOver(a.vocals, span),
            )
        }
        return Summary(edge(false), edge(true), "ours")
    }

    /** Rule 3: head and tail from Apple's attributes alone ([durationSec]: Apple's length); no offset check. */
    fun fromApple(attrs: ForkAppleAnalysis.Attrs, durationSec: Double): Summary {
        val beats = attrs.beatsMs.filter { it.isFinite() }.map { it / 1000 }.sorted()
        val k = ForkAppleAnalysis.keyOf(attrs)
        val key = k?.let { Camelot(it.camelotNum, it.camelotLetter) }
        val spans = attrs.vocalActivity?.map { Triple(it.startMs / 1000, it.endMs / 1000, it.strength in APPLE_SUNG) }
        val mainEnergy = attrs.energy.main
        fun edge(tail: Boolean): Edge {
            val span = edgeSpan(durationSec, tail)
            val section = if (tail) "ending" else "beginning"
            val b = beats.filter { it >= span[0] && it <= span[1] }
            val gaps = DoubleArray(max(0, b.size - 1)) { b[it + 1] - b[it] }
            val med = ForkAppleAnalysis.median(gaps)
            val bpm = if (b.size >= 8 && med > 0) 60 / med else num(attrs.bpm[section])
            var sung = 0.0
            if (spans != null) for ((x, y, s) in spans) if (s) sung += max(0.0, min(y, span[1]) - max(x, span[0]))
            val e = attrs.energy[section]
            return Edge(
                bpm = bpm?.takeIf { it > 0 }, key = key, subBass = null, loudness = num(attrs.loudness[section]),
                energy = if (e.isFinite() && mainEnergy > 0) e / mainEnergy else null,
                vocal = if (spans != null && span[1] > span[0]) sung / (span[1] - span[0]) else null,
            )
        }
        return Summary(edge(false), edge(true), "apple")
    }

    // ── rule 4 ──

    /** The tempo gap, folded (r halved while over 1.5, doubled while under 0.67); null without both tempos. */
    fun tempoGap(a: Double?, b: Double?): Double? {
        if (a == null || b == null || !(a > 0) || !(b > 0)) return null
        var r = b / a
        while (r > 1.5) r /= 2
        while (r < 0.67) r *= 2
        return max(abs(r - 1), abs(1 / r - 1))
    }

    /** Rule 4's harmony table: two Camelot keys → h; null for a key the table can't read. */
    fun harmony(x: Camelot, y: Camelot): Double? {
        fun pc(k: Camelot) = (if (k.letter == 'A') ForkAppleAnalysis.CAMELOT_MINOR else ForkAppleAnalysis.CAMELOT_MAJOR).indexOf(k.num)
        val px = pc(x)
        val py = pc(y)
        if (px < 0 || py < 0) return null
        var d = abs(px - py) % 12
        d = min(d, 12 - d)
        if (x.letter == y.letter) return doubleArrayOf(1.0, 0.3, 0.65, 0.4, 0.4, 0.85, 0.0)[d]
        if (x.num == y.num) return 0.95 // relative
        if (px == py) return 0.7 // parallel
        val n = abs(x.num - y.num) % 12
        if (n == 1 || n == 11) return 0.6 // the relative's fifth
        return 0.3
    }

    /** The cost and its part on top of its kind (rule 6 keeps that part on top of a planned cost). */
    class Parts(val cost: Double, val extra: Double)

    /** Rule 4: the predicted cost of [tail] into [head] (lower is better). */
    fun predict(tail: Edge?, head: Edge?): Double = parts(tail, head).cost

    fun parts(tail: Edge?, head: Edge?): Parts {
        if (tail == null || head == null) return Parts(0.0, 0.0)
        val contrast = if (tail.subBass != null && head.subBass != null) abs(tail.subBass - head.subBass) else null
        val gap = tempoGap(tail.bpm, head.bpm)
        var cost: Double
        val base: Double
        if (contrast != null && contrast >= STYLE_CLASH) {
            base = PLAY_OUT; cost = base
        } else if (gap != null && gap <= MAX_TEMPO_GAP) {
            base = BEAT_MATCH; cost = BEAT_MATCH + 0.5 * gap / MAX_TEMPO_GAP
        } else {
            base = PLAY_OUT; cost = base
        }
        if (tail.key != null && head.key != null) harmony(tail.key, head.key)?.let { cost += 0.5 * (1 - it) }
        if (contrast != null) cost += 0.4 * min(1.0, contrast / STYLE_CLASH)
        if (tail.energy != null && head.energy != null) cost += 0.3 * min(1.0, abs(tail.energy - head.energy) / 1.5)
        if (tail.loudness != null && head.loudness != null) cost += 0.3 * min(1.0, abs(tail.loudness - head.loudness) / 12)
        if (tail.vocal != null && head.vocal != null) cost += 0.35 * clamp01(2 * (tail.vocal - 0.5)) * clamp01(2 * (head.vocal - 0.5))
        return Parts(cost, cost - base)
    }

    private fun clamp01(x: Double) = max(0.0, min(1.0, x))

    /** Rule 6 [PC], also BitChord's planner (the same port): a plan as its cost; null: the planner failed. */
    fun planned(p: ForkV2Planner.Plan?): Double {
        if (p == null) return PLANNED_FAILED
        if (p.fallback || p.handoff) return PLANNED_HANDOFF
        if (p.bridge) return PLANNED_BRIDGE
        if (p.style == "crossfade") return PLANNED_FADE
        if (p.style == "blend" || p.style == "filter") return if (p.warnings.isNullOrEmpty()) PLANNED_CLEAN else PLANNED_WARNED
        return PLANNED_HANDOFF
    }

    // ── rule 5 ──

    private fun pathCost(order: IntArray, start: DoubleArray, pair: Array<DoubleArray>): Double {
        if (order.isEmpty()) return 0.0
        var s = start[order[0]]
        for (k in 1 until order.size) s += pair[order[k - 1]][order[k]]
        return s
    }

    private fun nearest(start: DoubleArray, pair: Array<DoubleArray>): IntArray {
        val left = start.indices.toMutableList()
        val order = ArrayList<Int>()
        var prev: Int? = null
        while (left.isNotEmpty()) {
            var bi = 0
            for (k in 1 until left.size) {
                val c = if (prev == null) start[left[k]] else pair[prev][left[k]]
                val cb = if (prev == null) start[left[bi]] else pair[prev][left[bi]]
                if (c < cb) bi = k
            }
            prev = left.removeAt(bi)
            order.add(prev)
        }
        return order.toIntArray()
    }

    /**
     * Rule 5: nearest neighbour (unless [seed]), then Or-opt: lengths 1, 2, 3, each start, each place,
     * the first move that drops the total by more than 1e-9, again until none does. [pair]'s diagonal
     * is the song itself (+∞).
     */
    fun optimize(start: DoubleArray, pair: Array<DoubleArray>, seed: IntArray? = null): IntArray {
        var order = seed?.copyOf() ?: nearest(start, pair)
        var best = pathCost(order, start, pair)
        val n = order.size
        var improved = true
        while (improved) {
            improved = false
            search@ for (len in 1..min(MAX_MOVE, n - 1)) {
                for (from in 0..n - len) {
                    for (to in 0..n - len) {
                        if (to == from) continue
                        val c = order.toMutableList()
                        val block = ArrayList(c.subList(from, from + len))
                        repeat(len) { c.removeAt(from) }
                        c.addAll(to, block)
                        val cand = c.toIntArray()
                        val cost = pathCost(cand, start, pair)
                        if (cost + 1e-9 < best) {
                            order = cand
                            best = cost
                            improved = true
                            break@search
                        }
                    }
                }
            }
        }
        return order
    }

    // ── rules 2 and 6 ──

    /** An upcoming song: its key (video id), its summary (null: none) and whether the planner can plan it (a saved analysis). */
    class Song(val key: String, val summary: Summary?, val plannable: Boolean)

    class Result(
        /** Indices into the songs given, in their new order (every song, the ones after [MAX_SONGS] kept at the end). */
        val order: List<Int>? = null,
        val sorted: Int = 0,
        val planned: Int = 0,
        val beatMatched: Int = 0,
        val refused: String? = null,
    )

    private class Stats {
        var planned = 0
        var beatMatched = 0
    }

    /**
     * Rules 2, 5, 6: the new order of [songs] (the upcoming songs in queue order) after [before] (the
     * playing song). [planPair] (fromKey, toKey) → rule 6's cost, asked only for pairs of plannable
     * songs; a throw or a non-finite answer counts as the planner failing. Null: prediction only.
     */
    fun sortQueue(songs: List<Song>, before: Song?, planPair: ((String, String) -> Double)? = null): Result {
        // a summary with no field known is no summary: the song stays where it is (rules 2 and 3; 2026-11-28, a PC
        // queue of three such songs was reordered and called "3 songs sorted, 0 pairs checked")
        fun data(s: Song) = if (s.summary == null || s.summary.hasData) s else Song(s.key, null, s.plannable)
        val list = songs.take(MAX_SONGS).map(::data)
        @Suppress("NAME_SHADOWING") val before = before?.let(::data)
        if (list.count { it.summary != null } < 3) return Result(refused = NOT_ENOUGH)
        val order = ArrayList<Int>()
        val stats = Stats()
        var prev = before
        var run = ArrayList<Int>()
        fun flush(next: Int?) {
            if (run.isNotEmpty()) order.addAll(sortRun(run, prev, list, planPair, stats))
            run = ArrayList()
            if (next != null) {
                order.add(next)
                prev = list[next]
            }
        }
        list.forEachIndexed { i, s -> if (s.summary != null) run.add(i) else flush(i) }
        flush(null)
        for (i in MAX_SONGS until songs.size) order.add(i)
        return Result(order, list.count { it.summary != null }, stats.planned, stats.beatMatched) // rule 8: N is the songs with a summary
    }

    private fun sortRun(run: List<Int>, prev: Song?, list: List<Song>, planPair: ((String, String) -> Double)?, stats: Stats): List<Int> {
        val n = run.size
        // rule 4: a song never follows itself or another copy of itself (the same video twice, or the playing song again)
        fun same(a: Song?, b: Song) = a != null && a.key == b.key
        val start = DoubleArray(n) {
            val s = list[run[it]]
            if (same(prev, s)) SAME_SONG else if (prev?.summary != null) predict(prev.summary.tail, s.summary!!.head) else 0.0
        }
        val pair = Array(n) { i ->
            DoubleArray(n) { j ->
                if (i == j) Double.POSITIVE_INFINITY
                else if (same(list[run[i]], list[run[j]])) SAME_SONG
                else predict(list[run[i]].summary!!.tail, list[run[j]].summary!!.head)
            }
        }
        var order = optimize(start, pair)
        if (planPair == null) return order.map { run[it] }
        val done = HashMap<String, Double>() // "from>to" (indices into the run, -1: the song before) → its planned cost
        var budget = PLANS_PER_SONG * n
        while (budget > 0) {
            val pending = ArrayList<Pair<Int, Int>>()
            order.forEachIndexed { k, to ->
                val from = if (k > 0) order[k - 1] else -1
                val fromSong = if (from < 0) prev else list[run[from]]
                val toSong = list[run[to]]
                if (done.containsKey("$from>$to") || fromSong?.plannable != true || !toSong.plannable || same(fromSong, toSong)) return@forEachIndexed
                pending.add(from to to)
            }
            if (pending.isEmpty()) break
            for ((from, to) in pending.take(budget)) {
                val fromKey = if (from < 0) prev!!.key else list[run[from]].key
                var c = runCatching { planPair(fromKey, list[run[to]].key) }.getOrDefault(PLANNED_FAILED)
                if (!c.isFinite()) c = PLANNED_FAILED
                done["$from>$to"] = c
                stats.planned++
                // the plan's cost plus the prediction's part on top of its kind (rule 6), so pairs planned alike keep their order
                val fromSum = if (from < 0) prev!!.summary else list[run[from]].summary
                val total = c + (if (fromSum != null) parts(fromSum.tail, list[run[to]].summary!!.head).extra else 0.0)
                if (from < 0) start[to] = total else pair[from][to] = total
            }
            budget -= min(budget, pending.size)
            order = optimize(start, pair, order)
        }
        order.forEachIndexed { k, to ->
            val c = done["${if (k > 0) order[k - 1] else -1}>$to"]
            if (c != null && c <= PLANNED_WARNED) stats.beatMatched++
        }
        return order.map { run[it] }
    }

    /** Rule 8's line. */
    fun message(r: Result): String =
        "Best Mix: ${r.sorted} songs sorted, ${r.planned} pairs checked by the planner (${r.beatMatched} mix on the beat)"

    const val ALREADY_BEST = "Best Mix: the queue is already in its best order"
}
