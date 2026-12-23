package com.music.bitchord.playback.smart.automixv2

import kotlin.math.abs
import kotlin.math.max

/**
 * Auto's tools (the extension's versions.md "Auto's tools", the user 2026-12-15: "yes, auto should use all new tools";
 * automix.js `autoTools`, `applyTools`, extension 8f31687). Until then Automix v2 planned every blend with its own fader
 * and filters (`djShape`) and never used what the editor plays for presets, Custom and imported mixes: a preset's lanes
 * (editor.md §2), the Effects lane (§12), the Looping lane (§13), B's cue jumps (mix-file.md rule 2) or a length outside
 * 4-8 bars. DJs use exactly these, and Spotify's own Auto mixes do too (25 of its exported mixes loop).
 *
 * Its own plain blend ([own], [plainBlend]: rule 1) now picks, from the analysis the planner already reads (levels,
 * voices, beat, keys), so a pair keeps its tools from tick to tick:
 * - one lane move (rule 3: Slam, Rise, Melt, a start bass swap, the 3-band fade, Wave), played as the preset plays;
 * - an Effects tail (rule 4: a reverb or an echo, its time on the mix's beat at its end);
 * - the Looping lane (rule 5: A's first bar or two, when A would sing or drop out later in the window);
 * - B cued to its hook over the window's last bar (rule 6), only once the engines play cue jumps ([CUES_PLAYED]).
 * The longer window over a long intro (rule 7) is [ForkV2Planner.autoBars]'; the rotation (rule 8) is [ForkV2Moves]'.
 *
 * With nothing fitting, the blend is today's, curve for curve: [autoTools] answers null.
 */
object ForkV2Tools {
    /** Unsung: a voice risk known and under this (rule 2). */
    internal const val TOOL_UNSUNG = 0.3

    /** B sung over the tail's span: a risk this or more (rule 4). */
    internal const val TOOL_B_SUNG = 0.5

    /** A beat: the bass curve's mean this or more, as beatPresence 0.5 (rule 2). */
    internal const val TOOL_BEAT = 0.3

    /** Keys compatible for a full overlap: both trusted ([ForkV2Planner.TRUSTED_KEY]) and the key score this or more. */
    internal const val TOOL_KEYS = 0.65

    /** B's beat grid confident enough to jump on (rule 6). */
    internal const val TOOL_CUE_GRID = 0.6

    /** Slam: B's level over x 0.5-0.75 at least this times its 0.25-0.5. */
    internal const val TOOL_DROP = 1.4

    /** Rise: B's second half at least this times its first. */
    internal const val TOOL_BUILD = 1.2

    /** Melt: A's second half at most this times its first (and Rise: A's over it). */
    internal const val TOOL_FALL = 0.8

    /** Wave: each side's second half within 1/this to this times its first. */
    internal const val TOOL_STEADY = 1.18

    /**
     * Whether Auto may cue B to its hook (rule 6). Neither engine plays B's cue jumps yet (mix-file.md rule 2 `cues` was
     * never ported: the phone's incoming ExoPlayer and the PC's decoder deck have no mid-mix jump), so a cue on the plan
     * would be drawn and counted but not heard. [autoTools] still finds it (its rule checked by ForkV2ToolsTest); [playable]
     * leaves it out of the plan until an engine plays it.
     */
    const val CUES_PLAYED = false

    /** The start bass swap: not a preset, a Custom set (rule 3). */
    private val BASS_START = arrayOf<String?>("smooth", "startBassSwap", "none", "none", "none")

    /** What Auto's tools found for a pair: each a value and why it fits, or null (rules 3-6). */
    class Tools(
        val lane: Pair<String, String>?,
        val fx: Pair<String, String>?,
        val looping: Pair<String, String>?,
        /** The cue [t, s] (mix second t, B's song second s) and why. */
        val cue: Pair<DoubleArray, String>?,
    )

    /**
     * What the plan took (plan.schema.json `tools`, rule 9): the moves as the rotation counts them (rule 8: the lane move,
     * `echoTail` or `reverbTail`, `looping`, `cue`), why each fits, and what was set.
     */
    class Applied(
        val moves: List<String>,
        val why: List<String>,
        val lanes: String?,
        val fx: String?,
        val looping: String?,
        val cue: Boolean,
    )

    /**
     * Rule 1, the pick side (automix.js plan's `own`): Automix v2, both songs analysed, nothing of the editor picked but a
     * length: no preset but Auto, no lanes, no `family` (a migrated overview pick), no window, beat match Auto (an imported
     * mix plays as Sync, [ForkV2MixOverride.beatMatchOf]) and no late entry of B.
     */
    internal fun own(s: ForkV2Planner.Settings, from: ForkV2Analysis?, to: ForkV2Analysis?, ov: ForkV2MixOverride?, late: Double): Boolean =
        s.version == 3 && from != null && to != null && !(late > 0) &&
            (ov == null || (!ov.forced() && ov.family == null && (ov.preset == null || ov.preset == "auto") && ov.beatMatchOf() == "auto"))

    /** Rule 1, the plan side: a plain blend, not a ladder shape (drop-in, muffle, echo out), fallback, hand-over or bridge. */
    internal fun plainBlend(p: ForkV2Planner.Plan): Boolean =
        p.v2 && p.style == "blend" && p.shape == null && !p.fallback && !p.handoff && !p.bridge && !p.unanalysed &&
            p.preset == null && p.cuesIn == null && !(p.inDelaySec > 0) && p.curves != null

    /**
     * The tools that fit [p] (automix.js autoTools), from [cur] (the playing song as the outgoing side sees it) and [next];
     * [sung]: both songs' spans as the planner reads them. Null when the grids are missing or nothing fits.
     */
    fun autoTools(p: ForkV2Planner.Plan, cur: ForkV2Analysis, next: ForkV2Analysis, sung: ForkV2Planner.Sung): Tools? {
        val g = ForkV2Planner.gridOf(cur)
        val tg = ForkV2Planner.gridOf(next)
        if (g == null || tg == null || p.bars <= 0 || !(p.durationSec > 0)) return null
        val bars = p.bars
        val outSpan = bars * g.barSec
        val pg = p.glide
        val inPerOut = if (pg != null && pg.q != 0.0) 1 / pg.q else (if (p.rate != 0.0) p.rate else 1.0) / (if (p.outRate != 0.0) p.outRate else 1.0)
        val inSpan = outSpan * inPerOut
        val o = p.mixOutTrackTime
        val i = p.mixInTrackTime
        // rule 2: what the plan reads, per side over its own span of the blend (fractions x of the window)
        fun aL(f0: Double, f1: Double) = ForkV2Planner.ampMean(cur, o + f0 * outSpan, o + f1 * outSpan)
        fun bL(f0: Double, f1: Double) = ForkV2Planner.ampMean(next, i + f0 * inSpan, i + f1 * inSpan)
        val uA = if (cur.loudnessCurve?.values?.isNotEmpty() == true) ForkV2Planner.usualLevel(cur) else Double.NaN
        val uB = if (next.loudnessCurve?.values?.isNotEmpty() == true) ForkV2Planner.usualLevel(next) else Double.NaN
        val levels = uA > 0 && uB > 0
        fun ratio(x: Double, y: Double) = if (x > 0 && y > 0) x / y else Double.NaN
        fun aRisk(f0: Double, f1: Double) = ForkV2Planner.voiceRisk(cur, o + f0 * outSpan, o + f1 * outSpan, sung.out)
        fun bRisk(f0: Double, f1: Double) = ForkV2Planner.voiceRisk(next, i + f0 * inSpan, i + f1 * inSpan, sung.`in`)
        fun unsung(r: Double) = !r.isNaN() && r < TOOL_UNSUNG
        val h = p.harmonic
        val keys = h != null && h.confidence >= ForkV2Planner.TRUSTED_KEY && h.score >= TOOL_KEYS
        val clash = if (p.clash.isNaN()) 0.0 else p.clash
        val midSwap = p.swapMoved == null
        fun x2(v: Double) = forkV2Format("%.2f", v)

        // rule 3: the lane moves that fit, in their order
        val fits = ArrayList<Pair<String, String>>()
        val aRise = if (levels) ratio(aL(0.5, 1.0), aL(0.0, 0.5)) else Double.NaN
        val bRise = if (levels) ratio(bL(0.5, 1.0), bL(0.0, 0.5)) else Double.NaN
        if (levels && bars % 2 == 0) {
            // (the cut never cuts a line: A unsung over the beat before the centre; no key check, the songs never overlap)
            val drop = ratio(bL(0.5, 0.75), bL(0.25, 0.5))
            val beatF = 1.0 / (bars * 4)
            if (drop >= TOOL_DROP && bL(0.5, 0.75) >= 0.8 * uB && aL(0.25, 0.5) >= 0.7 * uA && unsung(aRisk(0.5 - beatF, 0.5))) {
                fits += "slam" to "the next song drops at the centre (x${x2(drop)}): a slam"
            }
        }
        if (bars >= 4 && keys && clash <= 0.1 && bRise >= TOOL_BUILD && aRise > TOOL_FALL) fits += "rise" to "the next song builds (x${x2(bRise)}): a rise"
        if (bars >= 4 && keys && clash <= 0.15 && !aRise.isNaN() && aRise <= TOOL_FALL && midSwap) fits += "melt" to "the playing song winds down (x${x2(aRise)}): a melt"
        val aBass = ForkV2Planner.bassMean(cur, o, o + outSpan)
        val bBass = ForkV2Planner.bassMean(next, i, i + tg.barSec)
        if (!aBass.isNaN() && !bBass.isNaN() && aBass < TOOL_BEAT && bBass >= 0.5) {
            fits += "bassStart" to "no beat in the playing song, the next one's from its first bar: the bass swaps at the start"
        }
        if (bars >= 4 && keys && clash > 0.1 && clash <= ForkV2Planner.V2_CLASH_MAX) fits += "blend" to "both sing ${jround(clash * 100)}%: a 3-band fade"
        fun steady(r: Double) = !r.isNaN() && r >= 1 / TOOL_STEADY && r <= TOOL_STEADY
        if (bars >= 4 && keys && clash <= 0.1 && midSwap && steady(aRise) && steady(bRise)) fits += "wave" to "both songs steady: a wave"
        // rule 8: a move heard on the last two mixes isn't picked; one not heard last time comes first
        val open = fits.filter { !ForkV2Moves.avoidedTool(it.first) }
        val lane = open.firstOrNull { !ForkV2Moves.heardLast(it.first) } ?: open.firstOrNull()
        val L = lane?.first

        // rule 4: the tail
        var fx: Pair<String, String>? = null
        if (L == "slam") {
            if (unsung(aRisk(0.25, 0.5))) fx = "reverbOutCenter" to "the playing song rings on over the cut"
        } else if (L != "melt" && L != "bassStart") {
            // (Rise, the 3-band fade and Wave keep A full to its last beat; Auto's own fader needs A still loud at its end)
            val full = L == "rise" || L == "blend" || L == "wave" || (levels && aL(0.85, 1.0) >= 0.6 * uA)
            val bR = bRisk(0.5, 1.0)
            if (full && unsung(aRisk(0.5, 1.0)) && !(bR >= TOOL_B_SUNG)) {
                // (a curve with no point there reads as 0, as automix.js's null does in a comparison)
                val calm = levels && or0(aL(0.5, 1.0)) < 0.7 * uA
                fx = if (calm) "reverbOutEnd" to "a calm, unsung exit: a reverb tail"
                // (a beat of 0.55 s or longer, 109 BPM or slower: the half-beat echo, so the repeats don't drag)
                else (if (g.beatSec >= 0.55) "echoHalfOutEnd" else "echo1OutEnd") to "an unsung exit at full level: an echo tail"
            }
        }
        if (fx != null && ForkV2Moves.avoidedTool(tailMove(fx.first))) fx = null

        // rule 5: the Looping lane (no glide: a glide plays no loop, editor.md §13 rule 4; not Slam: A is gone by the centre)
        var looping: Pair<String, String>? = null
        if (pg == null && L != "slam" && uA > 0 && !ForkV2Moves.avoidedTool("looping")) {
            val n = if (bars >= 8) 8 else 4
            val span = n * g.beatSec
            val l = ForkV2Planner.ampMean(cur, o, o + span)
            val beat = ForkV2Planner.bassMean(cur, o, o + span)
            if (span < outSpan - 1e-6 && unsung(ForkV2Planner.voiceRisk(cur, o, o + span, sung.out)) && !beat.isNaN() && beat >= TOOL_BEAT && l >= 0.5 * uA) {
                // ...and looping them keeps something out
                val after = ForkV2Planner.voiceRisk(cur, o + span, o + outSpan, sung.out)
                val rest = ForkV2Planner.ampMean(cur, o + span, o + outSpan)
                val gain = when {
                    !after.isNaN() && after >= TOOL_UNSUNG -> "the playing song sings later in the window"
                    ForkV2Planner.musicEnd(cur).durationSec < o + outSpan - 1e-6 -> "its music ends inside the window"
                    !rest.isNaN() && rest < 0.6 * l -> "it drops out after them"
                    else -> null
                }
                if (gain != null) looping = "loop$n" to "$n unsung beats looped: $gain"
            }
        }

        // rule 6: B cued to its hook over the window's last bar
        var cue: Pair<DoubleArray, String>? = null
        if (pg == null && L != "slam" && bars >= 2 && next.gridConfidence >= TOOL_CUE_GRID && uB > 0 && !ForkV2Moves.avoidedTool("cue")) {
            val intro = if (next.introEndSec.isNaN()) 0.0 else next.introEndSec
            val hook = ForkV2Planner.phraseAtOrAfter(tg, max(intro, tg.downbeatSec))
            val rate = if (p.rate != 0.0) p.rate else 1.0
            val tc = p.durationSec * (bars - 1) / bars
            val at = i + tc * rate
            val s = hook - tg.barSec
            val phase = (s - at) / tg.barSec
            val left = (hook - (i + inSpan)) / tg.barSec
            val bAtJump = ForkV2Planner.voiceRisk(next, at - 0.5, at, sung.`in`)
            if (left >= 8 - 1e-6 && abs(phase - jround(phase)) <= 0.02 && ForkV2Planner.ampMean(next, hook, hook + 4 * tg.barSec) >= 0.8 * uB &&
                !(or0(bAtJump) >= TOOL_B_SUNG) && hook + 4 * tg.barSec < next.durationSec - 0.3 &&
                tc >= 0.05 && tc <= 120 && p.durationSec - tc > 0.05
            ) {
                cue = doubleArrayOf(r3(tc), r3(s)) to "the next song's intro runs ${jround(left)} more bars: cued to its hook at ${forkV2Format("%.1f", hook)} s"
            }
        }
        return if (lane != null || fx != null || looping != null || cue != null) Tools(lane, fx, looping, cue) else null
    }

    /** [t] as the engines can play it: without the cue while they don't play cue jumps ([CUES_PLAYED]). */
    internal fun playable(t: Tools): Tools = if (CUES_PLAYED || t.cue == null) t else Tools(t.lane, t.fx, t.looping, null)

    /**
     * The tools on the plan (automix.js applyTools, rule 9): a lane move plays as a preset does (its curves, the blend's
     * tempo, [ForkV2Planner.Plan.preset] its id, `custom` for the start bass swap); a tail, a loop or a cue on Auto's own
     * curves are added to them. The tail's echo repeats on the mix's beat at its end, where it rings over B (a glide's last
     * step: B's own tempo), so the repeats stay on B's beat.
     */
    fun applyTools(p: ForkV2Planner.Plan, t: Tools) {
        val moves = ArrayList<String>()
        val why = ArrayList<String>()
        val D = p.durationSec
        val pg = p.glide
        val G = if (pg != null) ForkV2Planner.glideSteps(pg.q, pg.beats, pg.beatOutSec) else null
        val endBeat = if (G != null && G.dur.isNotEmpty()) G.dur[G.dur.size - 1] else if (p.barSec > 0) p.barSec / 4 else p.beatSec
        val fs = t.fx?.let { ForkV2MixOverride.FX_SHAPES[it.first] }
        fun tailTime(s: ForkV2MixOverride.Companion.FxShape) =
            ForkV2MixOverride.fxTime(if (s.send == "echoSend") s.beats else 0.0, if (s.send == "delaySend") s.beats else 0.0, endBeat)
        var lanesSet: String? = null
        if (t.lane != null) {
            val lanes = (if (t.lane.first == "bassStart") BASS_START else ForkV2MixOverride.lanesOf(t.lane.first) ?: return).copyOf()
            if (t.fx != null) lanes[3] = t.fx.first
            if (t.looping != null) lanes[4] = t.looping.first
            val pc = ForkV2MixOverride.namedCurves(lanes, D, p.beatSec) ?: return
            // the preset's gain, shelves and filters; the planner's tempo stays (editor.md §9)
            p.curves?.let { cur ->
                cur.out["rate"]?.let { pc.out["rate"] = it }
                cur.`in`["rate"]?.let { pc.`in`["rate"] = it }
            }
            if (fs != null) pc.fxTime = tailTime(fs)
            p.curves = pc
            p.preset = if (t.lane.first == "bassStart") "custom" else t.lane.first
            moves += t.lane.first
            why += t.lane.second
            lanesSet = t.lane.first
        } else {
            val c = p.curves ?: return
            if (fs != null) {
                c.out[fs.send] = Array(fs.curve.size) { k -> doubleArrayOf(r6(fs.curve[k][0] * D), fs.curve[k][1]) }
                c.fxTime = tailTime(fs)
            }
            if (t.looping != null) c.loopBeats = ForkV2MixOverride.LOOP_BEATS[t.looping.first] ?: 0
        }
        if (t.fx != null) {
            moves += tailMove(t.fx.first)
            why += t.fx.second
        }
        if (t.looping != null) {
            p.loopSec = (ForkV2MixOverride.LOOP_BEATS[t.looping.first] ?: 0) * p.beatSec
            moves += "looping"
            why += t.looping.second
        }
        if (t.cue != null) {
            p.cuesIn = arrayOf(t.cue.first.copyOf())
            moves += "cue"
            why += t.cue.second
        }
        if (moves.isNotEmpty()) p.tools = Applied(moves, why, lanesSet, t.fx?.first, t.looping?.first, t.cue != null)
    }

    /** A tail's move as the rotation counts it (rule 8). */
    internal fun tailMove(fx: String): String = if (ForkV2MixOverride.FX_SHAPES[fx]?.send == "reverbSend") "reverbTail" else "echoTail"

    private fun or0(v: Double) = if (v.isNaN()) 0.0 else v

    private fun r3(v: Double): Double = jround(v * 1e3) / 1e3

    private fun r6(v: Double): Double = jround(v * 1e6) / 1e6
}
