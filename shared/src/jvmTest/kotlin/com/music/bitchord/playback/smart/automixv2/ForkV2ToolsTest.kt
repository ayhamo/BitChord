package com.music.bitchord.playback.smart.automixv2

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * versions.md "Auto's tools" (the user, 2026-12-15: "auto should use all new tools"; extension 8f31687): the extension's
 * scripts/test_automix_plan.mjs "Auto's tools" cases, and its engine audit's (automix_engine_audit_tests.mjs) where they
 * apply here: the tail on Auto's own fader plays its sends and echo time, Auto's cue moves with the kick lock.
 */
class ForkV2ToolsTest {
    @BeforeTest
    fun start() = ForkV2Moves.clear()

    @AfterTest
    fun end() {
        ForkV2Moves.clear()
        ForkV2Automix.kickLock = null
    }

    /** automix_plan's song(): 120 BPM by default, downbeats at 0.4 + 2k, an energy curve per 16 beats. */
    private fun song(bpm: Double, dur: Double, conf: Double = 1.0, energy: (Double) -> Double = { 1.0 }) = ForkV2Analysis().apply {
        this.bpm = bpm
        beatIntervalSec = 60 / bpm
        firstDownbeatSec = 0.4
        gridConfidence = conf
        durationSec = dur
        val win = beatIntervalSec * 16
        energyCurve = DoubleArray(ceil(dur / win).toInt()) { energy(it * win) }
        this.energy = energyCurve.average()
        introEndSec = 0.0
        outroStartSec = dur - 20
        tailGridKnown = false // (the test songs have one grid: asOutgoing leaves them as they are, as the JS's do)
    }

    /** toolSong(): a song Auto's tools can read, its level in dB, bass and voice by time. */
    private fun toolSong(
        dur: Double = 200.0,
        level: (Double) -> Double = { -10.0 },
        bass: (Double) -> Double = { 0.6 },
        sung: (Double) -> Boolean = { false },
        intro: Double = 0.0,
        conf: Double = 1.0,
    ) = song(120.0, dur, conf).apply {
        introEndSec = intro
        keyName = "C major"
        keyConfidence = 0.9
        loudnessCurve = ForkV2Analysis.Curve().also { c -> c.start = 0.0; c.step = 0.1; c.values = DoubleArray((dur * 10).toInt()) { level(it / 10.0) } }
        bassCurve = ForkV2Analysis.Curve().also { c -> c.start = 0.0; c.step = 0.25; c.values = DoubleArray((dur * 4).toInt()) { bass(it / 4.0) } }
        vocals = mutableListOf(
            ForkV2Analysis.VocalWindow().also { w ->
                w.startSec = 0.0
                w.fps = 20.0
                w.curve = FloatArray((dur * 20).toInt()) { if (sung(it / 20.0)) 0.9f else 0.02f }
            },
        )
    }

    private fun harmonic(score: Double, confidence: Double) = ForkV2Planner.Harmonic().also { it.score = score; it.confidence = confidence }

    /** toolPlan(): Auto's plain blend of 4 bars, A 170.4-178.4 s, B 0.4-8.4 s, both at x1, keys the same, no one singing. */
    private fun toolPlan(
        bars: Int = 4,
        dur: Double = 8.0,
        mixIn: Double = 0.4,
        beatSec: Double = 0.5,
        barSec: Double = 2.0,
        clash: Double = 0.0,
        h: ForkV2Planner.Harmonic = harmonic(1.0, 0.9),
        swapMoved: String? = null,
        glide: ForkV2Planner.Glide? = null,
        curves: ForkV2Curves? = null,
    ) = ForkV2Planner.Plan().also {
        it.style = "blend"
        it.v2 = true
        it.bars = bars
        it.durationSec = dur
        it.mixOutTrackTime = 170.4
        it.mixInTrackTime = mixIn
        it.rate = 1.0
        it.outRate = 1.0
        it.glide = glide
        it.beatSec = beatSec
        it.barSec = barSec
        it.clash = clash
        it.harmonic = h
        it.swapMoved = swapMoved
        it.curves = curves
    }

    private class Picked(val lane: String?, val fx: String?, val looping: String?, val cue: List<Double>?)

    private fun toolsOf(p: ForkV2Planner.Plan, a: ForkV2Analysis, b: ForkV2Analysis): Picked? =
        ForkV2Tools.autoTools(p, a, b, ForkV2Planner.Sung())?.let { Picked(it.lane?.first, it.fx?.first, it.looping?.first, it.cue?.first?.toList()) }

    private fun assertPicked(lane: String?, fx: String?, looping: String?, got: Picked?) {
        assertNotNull(got)
        assertEquals(listOf(lane, fx, looping, null), listOf(got.lane, got.fx, got.looping, got.cue))
    }

    private fun stepB(at: Double): (Double) -> Double = { t -> if (t < at) -16.0 else -10.0 } // B's level up 6 dB at [at]

    private fun heardWith(vararg moves: String) = ForkV2Planner.Plan().also {
        it.style = "blend"
        it.tools = ForkV2Tools.Applied(moves.toList(), moves.map { "" }, null, null, null, false)
    }

    private fun plan(a: ForkV2Analysis, b: ForkV2Analysis, version: Int = 3, ov: ForkV2MixOverride? = null): ForkV2Planner.Plan {
        val s = ForkV2Planner.Settings().also { it.version = version }
        return ForkV2Planner.plan(s, "a", "b", a, b, a.durationSec, 20.0, 24.5, null, ov)
    }

    @Test
    fun rule3WaveForTwoSteadySongsWithAnEchoTailOnAsUnsungExit() {
        assertPicked("wave", "echo1OutEnd", null, toolsOf(toolPlan(), toolSong(), toolSong()))
        // a slow song's echo takes half a beat
        val slow = toolSong().apply { beatIntervalSec = 0.6; bpm = 100.0 }
        assertEquals("echoHalfOutEnd", toolsOf(toolPlan(beatSec = 0.6), slow, toolSong())?.fx)
    }

    @Test
    fun rule3SlamOnBsDropAtTheCentreWithAReverbRingingOverTheCut() {
        assertPicked("slam", "reverbOutCenter", null, toolsOf(toolPlan(), toolSong(), toolSong(level = stepB(4.4))))
        // A sings over the beat before the centre: never a cut there (B still builds: a rise)
        val sungAtCentre = toolSong(sung = { t -> t >= 173.9 && t < 174.4 })
        assertEquals("rise", toolsOf(toolPlan(), sungAtCentre, toolSong(level = stepB(4.4)))?.lane)
        // an odd number of bars has no bar line at its centre
        assertNotEquals("slam", toolsOf(toolPlan(bars = 3, dur = 6.0), toolSong(), toolSong(level = stepB(3.4)))?.lane)
    }

    @Test
    fun rule3RiseWhenBBuildsMeltWhenAWindsDownBothOnCompatibleKeysAndLittleSinging() {
        assertEquals("rise", toolsOf(toolPlan(), toolSong(), toolSong(level = stepB(2.4)))?.lane)
        assertEquals("blend", toolsOf(toolPlan(clash = 0.12), toolSong(), toolSong(level = stepB(2.4)))?.lane, "over 0.1 sung by both: the 3-band fade")
        assertNull(toolsOf(toolPlan(h = harmonic(0.6, 0.9)), toolSong(), toolSong(level = stepB(2.4)))?.lane, "keys under 0.65: nothing overlaps at full")
        val winding = toolSong(level = { t -> if (t >= 174.4) -14.0 else -10.0 })
        val m = toolsOf(toolPlan(), winding, toolSong())
        assertEquals("melt", m?.lane)
        assertNull(m?.fx, "no tail on a melt")
        assertNotEquals("melt", toolsOf(toolPlan(swapMoved = "off a sung line, +1 bar"), winding, toolSong())?.lane, "its bass swap is the centre one")
    }

    @Test
    fun rule3TheStartBassSwapWhenAHasNoBeatAndBsIsInFromItsFirstBarWhateverTheKeys() {
        val t = toolsOf(toolPlan(h = harmonic(0.3, 0.9)), toolSong(bass = { t -> if (t > 160) 0.1 else 0.6 }), toolSong())
        assertPicked("bassStart", null, null, t)
    }

    @Test
    fun rule4OnAutosOwnFaderATailNeedsALoudEndACalmExitGetsAReverbASungOneNone() {
        val untrusted = harmonic(1.0, 0.5)
        assertPicked(null, "echo1OutEnd", null, toolsOf(toolPlan(h = untrusted), toolSong(), toolSong()))
        val calm = toolSong(level = { t -> if (t >= 174.4 && t < 180) -13.74 else -10.0 }) // 0.65 of its usual level
        assertEquals("reverbOutEnd", toolsOf(toolPlan(h = untrusted), calm, toolSong())?.fx)
        assertNull(toolsOf(toolPlan(h = untrusted), toolSong(sung = { t -> t >= 176 && t < 178 }), toolSong())?.fx, "A sings into it")
        assertNull(toolsOf(toolPlan(h = untrusted), toolSong(level = { t -> if (t >= 176.5) -20.0 else -10.0 }), toolSong()), "A already quiet at the end")
        assertNull(toolsOf(toolPlan(h = untrusted), toolSong(), toolSong(sung = { t -> t >= 4 && t < 8.4 })), "B sings over it")
    }

    @Test
    fun rule5AsFirstBarLoopedWhenASingsLaterInTheWindowEightBeatsOnEightBarsNeverOnAGlide() {
        val later = toolSong(sung = { t -> t >= 172.6 && t < 190 })
        assertEquals("loop4", toolsOf(toolPlan(), later, toolSong())?.looping)
        assertEquals("loop8", toolsOf(toolPlan(bars = 8, dur = 16.0), toolSong(sung = { t -> t >= 174.6 && t < 190 }), toolSong())?.looping)
        assertNull(toolsOf(toolPlan(glide = ForkV2Planner.Glide(1.05, 16, 0.5)), later, toolSong())?.looping, "a glide")
        assertNull(toolsOf(toolPlan(), toolSong(sung = { t -> t >= 170 && t < 190 }), toolSong())?.looping, "the bar itself is sung")
        assertNull(toolsOf(toolPlan(), toolSong(), toolSong())?.looping, "nothing to keep out")
        assertEquals("loop4", toolsOf(toolPlan(), toolSong(level = { t -> if (t >= 172.4) -18.0 else -10.0 }), toolSong())?.looping, "A drops out after it")
    }

    @Test
    fun rule6BWithALongIntroIsCuedToItsHookOverTheWindowsLastBarOnItsBarLines() {
        val long = toolSong(intro = 40.0)
        // the hook: B's first 8-bar phrase from 40 s (48.4); B at the window's end is at 8.4, 20 bars before it
        assertEquals(listOf(6.0, 46.4), toolsOf(toolPlan(), toolSong(), long)?.cue)
        assertNull(toolsOf(toolPlan(), toolSong(), toolSong(intro = 10.0))?.cue, "under 8 bars left (the hook at 16.4)")
        assertNull(toolsOf(toolPlan(), toolSong(), toolSong(intro = 40.0).apply { gridConfidence = 0.5 })?.cue, "a weak grid")
        assertNull(toolsOf(toolPlan(), toolSong(), toolSong(intro = 40.0, level = { t -> if (t >= 48 && t < 58) -20.0 else -10.0 }))?.cue, "a quiet hook")
        assertNull(toolsOf(toolPlan(mixIn = 0.9), toolSong(), long)?.cue, "off B's bar lines")
        assertNull(toolsOf(toolPlan(glide = ForkV2Planner.Glide(1.05, 16, 0.5)), toolSong(), long)?.cue, "a glide")
        // on the plan: one cue, played as a cue is
        val p = toolPlan(curves = ForkV2Curves().also { it.durationSec = 8.0 })
        ForkV2Tools.applyTools(p, ForkV2Tools.autoTools(p, toolSong(), long, ForkV2Planner.Sung())!!)
        assertEquals(listOf(listOf(6.0, 46.4)), p.cuesIn?.map { it.toList() })
        assertTrue(p.tools!!.moves.contains("cue") && p.tools!!.cue)
    }

    @Test
    fun rule6NoEngineHereJumpsSoThePlannerLeavesTheCueOut() {
        // (mix-file.md rule 2's cues aren't played by either engine: ForkV2Tools.CUES_PLAYED)
        assertTrue(!ForkV2Tools.CUES_PLAYED)
        val p = plan(toolSong(), toolSong(intro = 60.0))
        assertNull(p.cuesIn)
        assertTrue(p.tools?.moves?.contains("cue") != true, "${p.tools?.moves}")
    }

    @Test
    fun rule8AToolHeardOnBothOfTheLastTwoMixesIsntPickedAThirdTimeOneNotHeardLastComesFirst() {
        val drop = toolSong(level = stepB(4.4))
        val pick = { toolsOf(toolPlan(), toolSong(), drop) }
        assertEquals("slam", pick()?.lane, "nothing heard yet: the order stands")
        ForkV2Moves.heard(heardWith("slam", "reverbTail"))
        assertEquals("rise", pick()?.lane, "slam heard last time: the rise first")
        assertEquals("echo1OutEnd", pick()?.fx)
        ForkV2Moves.heard(heardWith("rise", "echoTail"))
        assertEquals("slam", pick()?.lane)
        // the same twice running: left out
        ForkV2Moves.clear()
        val flat = { toolsOf(toolPlan(), toolSong(), toolSong()) }
        ForkV2Moves.heard(heardWith("wave", "echoTail"))
        assertPicked("wave", "echo1OutEnd", null, flat()) // once is fine (nothing else fits)
        ForkV2Moves.heard(heardWith("wave", "echoTail"))
        assertNull(flat(), "a third wave and echo are not picked")
        ForkV2Moves.heard(ForkV2Planner.Plan().also { it.style = "blend" })
        assertEquals("wave", flat()?.lane, "a mix without them in between")
        assertEquals(listOf(listOf("wave", "echoTail"), listOf("wave", "echoTail"), emptyList()), ForkV2Moves.recentTools())
    }

    @Test
    fun inThePlanAutomixV2sOwnBlendTakesThemPlayedAsAPresetsLanesClassicAPickOrACustomMixNever() {
        val a = toolSong()
        val b = toolSong(intro = 20.0) // (an intro to blend over: no drop-in)
        val p = plan(a, b)
        assertEquals("blend", p.style)
        assertEquals("wave,echoTail", p.tools?.moves?.joinToString(","))
        assertEquals("wave", p.preset)
        assertTrue(p.curves!!.out["lowpassHz"] != null && p.curves!!.`in`["lowpassHz"] != null, "Wave's two low-passes")
        assertTrue(p.curves!!.out["echoSend"]?.isNotEmpty() == true && p.curves!!.fxTime?.get(0) == 0.5, "the echo tail and its time")
        // Classic: as before
        assertNull(plan(a, b, version = 2).tools)
        // anything of the editor picked but a length: the pick plays, without Auto's tools
        val picks = listOf(
            ForkV2MixOverride().also { it.preset = "smooth" },
            ForkV2MixOverride().also { it.preset = "custom"; it.volume = "smooth"; it.eq = "none"; it.effect = "none" },
            ForkV2MixOverride().also { it.beatMatch = "sync" },
            ForkV2MixOverride().also { it.family = "blend" },
        )
        for (ov in picks) assertNull(plan(a, b, ov = ov).tools, ForkV2Json.write(ov.toJson()))
        assertEquals("wave,echoTail", plan(a, b, ov = ForkV2MixOverride().also { it.bars = 8 }).tools?.moves?.joinToString(","), "a length picked keeps them")
        // no levels, no voices: today's blend, curve for curve
        val q = plan(song(120.0, 200.0), song(120.0, 200.0).apply { introEndSec = 20.0 })
        assertNull(q.tools)
        assertNull(q.preset)
    }

    @Test
    fun theTailOnAutosOwnFaderRidesOnItsCurvesTheLoopSetsLoopSec() {
        val p = toolPlan(
            h = harmonic(1.0, 0.5),
            curves = ForkV2Curves().also { c ->
                c.durationSec = 8.0
                c.out["gain"] = arrayOf(doubleArrayOf(0.0, 1.0), doubleArrayOf(8.0, 0.0))
                c.`in`["gain"] = arrayOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(8.0, 1.0))
            },
        )
        ForkV2Tools.applyTools(p, ForkV2Tools.autoTools(p, toolSong(sung = { t -> t >= 172.6 && t < 174.4 }), toolSong(), ForkV2Planner.Sung())!!)
        assertNull(p.preset, "Auto's own fader stays")
        assertEquals("echoTail,looping", p.tools?.moves?.joinToString(","))
        assertEquals(listOf(listOf(4.0, 0.0), listOf(8.0, 0.5)), p.curves!!.out["echoSend"]!!.map { it.toList() })
        assertEquals(4, p.curves!!.loopBeats)
        assertEquals(2.0, p.loopSec)
        // on a glide the echo repeats on its last step (B's tempo), where the tail rings over B
        val g = toolPlan(glide = ForkV2Planner.Glide(1.1, 16, 0.5), barSec = 1.9, curves = ForkV2Curves().also { it.durationSec = 8.0 })
        ForkV2Tools.applyTools(g, ForkV2Tools.autoTools(g, toolSong(), toolSong(), ForkV2Planner.Sung())!!)
        val last = ForkV2Planner.glideSteps(1.1, 16, 0.5).dur[15]
        val echo = g.curves!!.fxTime!![0]
        assertTrue(g.tools?.fx != null && abs(echo - last) < 1e-6 && last < 0.5, "echo $echo s, the last step $last s")
    }

    @Test
    fun rule7BsIntroOf16BarsOrMoreDoublesAutosLengthOnAutomixV2Only() {
        val long = song(120.0, 200.0).apply { introEndSec = 40.0 }
        assertEquals(8, plan(song(120.0, 200.0), long).bars)
        assertEquals(4, plan(song(120.0, 200.0), song(120.0, 200.0).apply { introEndSec = 20.0 }).bars, "an intro under 16 bars")
        assertEquals(4, plan(song(120.0, 200.0), long, version = 2).bars, "Classic")
        val calmEnd = { t: Double -> if (t > 170) 0.3 else 1.0 }
        val calmStart = { t: Double -> if (t < 30) 0.3 else 1.0 }
        assertEquals(16, plan(song(120.0, 200.0, energy = calmEnd), song(120.0, 200.0, energy = calmStart).apply { introEndSec = 40.0 }).bars)
    }

    /** The engine audit's (8f31687): the tail on Auto's own fader plays its sends and its echo time, on both apps' decks. */
    @Test
    fun theTailOnAutosOwnFaderPlaysItsSendsAndEchoTime() {
        // untrusted keys: no lane move, Auto's own fader with an echo tail
        val a = toolSong().apply { keyConfidence = 0.5 }
        val b = toolSong(intro = 20.0).apply { keyConfidence = 0.5 }
        val p = plan(a, b)
        assertNull(p.preset)
        assertEquals("echo1OutEnd", p.tools?.fx)
        val m = ForkV2Mix.blend(p, "a", "b", a.durationSec)
        assertTrue(m.effects, "the decks run the returns")
        assertTrue(m.out.echoSend.moves() && !m.`in`.echoSend.moves(), "A sends, B doesn't")
        assertEquals(p.curves!!.fxTime!!.toList(), m.fxTime?.toList(), "the echo time from the window's start")
        // shut just after the window's end: the return rings on
        assertEquals(0.0, m.out.echoSend.at(m.t0 + m.D + 0.01), 1e-9)
        assertTrue(m.out.echoSend.at(m.t0 + m.D - 0.01) > 0.4)
        // Classic's blend and a tool-less one send nothing
        assertTrue(!ForkV2Mix.blend(plan(a, b, version = 2), "a", "b", a.durationSec).effects)
    }

    /** The engine audit's (8f31687): the kick lock moves Auto's cue with B's mix-in; a cue from a mix file stays as written. */
    @Test
    fun autosCueMovesWithTheKickLock() {
        ForkV2Automix.kickLock = { _, _, _, _ -> ForkV2KickLock.Result().also { it.shift = 0.02; it.score = 0.8; it.gain = 0.3 } }
        fun cued(auto: Boolean) = toolPlan(mixIn = 10.0).also {
            it.cuesIn = arrayOf(doubleArrayOf(6.0, 38.4))
            if (auto) it.tools = ForkV2Tools.Applied(listOf("cue"), listOf(""), null, null, null, true)
        }
        val auto = ForkV2Automix.kickLocked(cued(true), "a", "b", 0.0)
        assertEquals(10.02, auto.mixInTrackTime, 1e-9)
        assertEquals(38.42, auto.cuesIn!![0][1], 1e-9)
        assertEquals(6.0, auto.cuesIn!![0][0], 1e-9)
        assertEquals(38.4, ForkV2Automix.kickLocked(cued(false), "a", "b", 0.0).cuesIn!![0][1], 1e-9)
    }
}
