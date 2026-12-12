package com.music.bitchord.playback.smart.automixv2

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spotify's bass band (editor.md §3 "The bass band", the extension's 9834354 and bb7cefe; Morph's BassBandTest, case for
 * case where the shared module has it): the knob to dB, the three filters' gains, the presets' bass, drawings, the import,
 * and the plan's flag the engines read. The decks' filters themselves are the engines' (ForkMixShelf; the PC's tests).
 */
class ForkV2BassBandTest {

    private val O = ForkV2MixOverride

    @Test
    fun theKnobAsDb() {
        // 0 out, 0.5 flat, 1 +6.02 dB; gain (y / 0.5)^1.5 below, y / 0.5 above
        assertEquals(-54.0, O.bassDbOfY(0.0), 0.0)
        assertEquals(0.0, O.bassDbOfY(0.5), 0.0)
        assertEquals(6.02, O.bassDbOfY(1.0), 0.01)
        assertEquals(-9.031, O.bassDbOfY(0.25), 0.01)
        assertEquals(3.522, O.bassDbOfY(0.75), 0.01)
        assertEquals(-54.0, O.bassDbOfY(0.0001), 0.0)
        assertEquals(-54.0, O.bassDbOfY(Double.NaN), 0.0)
        for (y in listOf(0.01, 0.1, 0.3, 0.5, 0.6, 0.9, 1.0)) assertEquals(y, O.yOfBassDb(O.bassDbOfY(y)), 1e-9)
        assertEquals(0.0, O.yOfBassDb(-54.0), 0.0)
        assertEquals(1.0, O.yOfBassDb(20.0), 0.0)
        assertEquals(-54.0, O.BASS_KILL_DB, 0.0)
        assertEquals(20 * kotlin.math.log10(2.0), O.BASS_BOOST_DB, 0.0)
    }

    @Test
    fun theStagesFromTheFittedTable() {
        // 0 dB exactly transparent; the fitted depths; interpolated between; held past the ends
        assertStages(doubleArrayOf(0.0, 0.0, 0.0), O.bassStages(0.0), 0.0)
        assertStages(doubleArrayOf(-56.06, 20.94, -2.13), O.bassStages(-54.0), 0.0)
        assertStages(doubleArrayOf(-56.06, 20.94, -2.13), O.bassStages(-100.0), 0.0)
        assertStages(doubleArrayOf(-52.965, 18.855, -2.035), O.bassStages(-51.0), 1e-9)
        assertStages(doubleArrayOf(-18.28, 1.26, -0.2), O.bassStages(-18.0), 1e-12)
        assertEquals(5.91, O.bassStages(O.BASS_BOOST_DB)[0], 1e-9)
        assertStages(doubleArrayOf(5.91, 1.25, -0.25), O.bassStages(9.0), 0.0)
        assertStages(doubleArrayOf(0.0, 0.0, 0.0), O.bassStages(Double.NaN), 0.0)
        assertEquals(309.0, O.BASS_PEAK_HZ, 0.0)
        assertEquals(0.585, O.BASS_PEAK_Q, 0.0)
        assertEquals(1475.0, O.BASS_DIP_HZ, 0.0)
        assertEquals(0.85, O.BASS_DIP_Q, 0.0)
    }

    private fun assertStages(want: DoubleArray, got: DoubleArray, tol: Double) {
        assertEquals(3, got.size)
        for (i in 0 until 3) assertEquals(want[i], got[i], tol, "stage $i: ${got.toList()}")
    }

    private fun eq(e: String): ForkV2Curves = O.presetCurves(
        O.fromJson(ForkV2Json.parse("""{"preset":"custom","lanes":{"volume":"crossfade","eq":"$e","effect":"none"}}""")), 16.0, 0.5,
    )!!

    /** The points within the plan's 6-place rounding. */
    private fun near(want: Array<DoubleArray>, got: Array<DoubleArray>?) {
        assertEquals(want.size, got!!.size, got.map { it.toList() }.toString())
        for (i in want.indices) assertContentEquals(want[i].map { Math.round(it * 1e6) / 1e6 }, got[i].map { Math.round(it * 1e6) / 1e6 })
    }

    @Test
    fun thePresetsTakeTheBandOut() {
        // Start over the first beat, End over the last (0.5 s beats, 16 s); Center at the middle. Each ramp moves the EQ
        // knob in a straight line (17 points through bassDbOfY: -9 dB at its middle, out at its end; editor.md §3)
        near(O.down(7.75, 8.25), eq("centerBassSwap").out["bassDb"])
        assertEquals(-9.0309, eq("centerBassSwap").out["bassDb"]!![8][1], 1e-4)
        near(O.down(0.0, 0.5), eq("startBassSwap").out["bassDb"])
        near(O.up(0.0, 0.5), eq("startBassSwap").`in`["bassDb"])
        near(O.down(15.5, 16.0), eq("endBassSwap").out["bassDb"])
        val endIn = eq("endBassSwap").`in`["bassDb"]!!
        assertContentEquals(listOf(0.0, -54.0), endIn[0].toList())
        assertEquals(16.0, endIn.last()[0], 1e-9)
        assertEquals(0.0, endIn.last()[1], 1e-9)
        // Quick bass cut: A's bass untouched, B's out for the window and in over its last beat (Spotify's)
        assertNull(eq("quickBassCut").out["bassDb"])
        near(eq("endBassSwap").`in`["bassDb"]!!, eq("quickBassCut").`in`["bassDb"])
        // 3-band fade: A's highs and mids set on the knob to sound as Spotify's (measured 2026-12-11), B's in by the centre
        near(arrayOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(4.8, -6.0), doubleArrayOf(8.0, -12.0), doubleArrayOf(11.2, -18.0), doubleArrayOf(16.0, -20.0)), eq("threeBandFade").out["highDb"])
        near(arrayOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(3.2, -2.0), doubleArrayOf(8.0, -6.0), doubleArrayOf(11.2, -10.5), doubleArrayOf(16.0, -15.0)), eq("threeBandFade").out["midDb"])
        near(arrayOf(doubleArrayOf(0.0, -18.0), doubleArrayOf(8.0, 0.0)), eq("threeBandFade").`in`["midDb"])
        // every preset's curves play the band; Auto's own swap unchanged: the planner's -18 dB on the shelf alone
        assertTrue(eq("centerBassSwap").bassBand)
        assertEquals(-18.0, ForkV2Planner.BASS_CUT_DB, 0.0)
    }

    @Test
    fun aDrawingsBassRunsFromTheKillToTheBoost() {
        val d = ForkV2Drawing.normalize("eq", ForkV2Json.parse("""{"unit":"beat","out":{"bass":[[0,-80],[4,9]],"high":[[0,-30]]},"in":{}}""")) as ForkV2Drawing
        assertEquals("[[0,-54],[4,6.021]]", ForkV2Json.write(d.out["bassDb"]!!.map { listOf(it[0], it[1]) }))
        assertEquals("[[0,-18]]", ForkV2Json.write(d.out["highDb"]!!.map { listOf(it[0], it[1]) }))
        // the editor's heights: the knob
        assertEquals(0.5, ForkV2DrawEditor.norm("bassDb", 0.0), 1e-9)
        assertEquals(-54.0, ForkV2DrawEditor.value("bassDb", 0.0), 0.0)
        // a drawn lane's curves play the band too
        assertTrue(ForkV2Drawing.pointCurves(listOf(d), 16.0, 0.5, null).bassBand)
    }

    private fun track(id: String) =
        """{"uri":"spotify:track:$id","title":"$id","artists":["X"],"durationMs":300000,"youtubeVideoId":"$id"}"""

    private fun read(mix: String): ForkV2MixFile.Read =
        ForkV2MixFile.read("""{"format":"spotify-mix-export","version":3,"playlist":{"name":"T","tracks":[]},"mixes":[$mix]}""")

    private fun eqOf(r: ForkV2MixFile.Read): ForkV2Drawing {
        assertNull(r.refused)
        assertEquals(1, r.mixes.size, r.skipped.toString())
        return r.mixes[0].override.drawing("eq")!!
    }

    private fun pts(a: Array<DoubleArray>?) = ForkV2Json.write(a!!.map { listOf(it[0], it[1]) })

    @Test
    fun anImportedLowKnobUsesTheMeasuredMapping() {
        // y 0.5 held for 8 beats, then down to 0 over 8: the slope in 8 steps (not a line in dB)
        val d = eqOf(read(
            """{"index":1,"from":${track("rCwSRV7P6hY")},"to":${track("0X3Y2m9wj5c")},"fromStartMs":100000,"durationMs":8000,"bars":4,"fromBpm":120,""" +
                """"style":{"volume":7,"eq":4,"filter":0},"curves":{"eq":{"from":{"low":[{"start":0,"end":1,"points":[[0,0.5],[0.5,0.5],[1,0]]}]}}}}""",
        ))
        val bass = d.out["bassDb"]!!
        assertEquals(10, bass.size, pts(bass))
        assertEquals("[0,0]", ForkV2Json.write(bass[0].toList()))
        assertEquals("[8,0]", ForkV2Json.write(bass[1].toList()))
        // y 0.25 at beat 12: (0.25 / 0.5)^1.5, -9.03 dB
        assertEquals("[12,-9.031]", ForkV2Json.write(bass[5].toList()))
        assertEquals("[16,-54]", ForkV2Json.write(bass[9].toList()))
        // a low knob that only boosts is kept (it was left out as "never below 0 dB")
        val up = eqOf(read(
            """{"index":1,"from":${track("rCwSRV7P6hY")},"to":${track("0X3Y2m9wj5c")},"fromStartMs":100000,"durationMs":8000,"bars":4,"fromBpm":120,""" +
                """"style":{"volume":7,"eq":4,"filter":0},"curves":{"eq":{"from":{"low":[{"start":0,"end":1,"points":[[0,0.5],[1,1]]}]}}}}""",
        ))
        assertEquals("[16,6.021]", ForkV2Json.write(up.out["bassDb"]!!.last().toList()))
    }

    /** bb7cefe: a segment with start == end is an instant jump, kept as two points at one x (Feel This Moment -> Domino). */
    @Test
    fun anInstantJumpStaysAJump() {
        val eq = """{"from":{"low":[{"start":0,"end":0.5,"points":[[0,0.5],[1,0.5]]},{"start":0.5,"end":0.5,"points":[[0,0.5],[1,0]]},""" +
            """{"start":0.5,"end":1,"points":[[0,0],[0.333333,0],[0.666667,0],[1,0]]}]},""" +
            """"to":{"low":[{"start":0,"end":0.40625,"points":[[0,0],[1,0]]},{"start":0.40625,"end":0.5,"points":[[0,0],[1,1]]},""" +
            """{"start":0.5,"end":1,"points":[[0,1],[0.333333,1],[0.666667,0.5],[1,0.5]]}]}}"""
        val d = eqOf(read(
            """{"index":1,"from":${track("0YYWgKTgAQw")},"to":${track("FMtgC9lYt2w")},"fromStartMs":197250,"toStartMs":52778,"durationMs":28560,"bars":16,""" +
                """"fromBpm":134.453781,"style":{"basePresetId":10,"eq":10,"eqName":"End bass swap","filter":10,"looping":0},"curves":{"eq":$eq}}""",
        ))
        val out = d.out["bassDb"]!!
        val inn = d.`in`["bassDb"]!!
        // A: flat to beat 32, then out at once and held (before: [32, -1.74] then a 4-beat ramp to -54)
        assertEquals("[[0,0],[32,0],[32,-54]]", pts(out.copyOfRange(0, 3)))
        for (i in 2 until out.size) assertEquals(-54.0, out[i][1], 0.0, pts(out))
        // B: out to beat 26, the knob up to 1 (+6.02 dB) by beat 32, then the Bezier back to flat
        assertEquals("[[0,-54],[26,-54]]", pts(inn.copyOfRange(0, 2)))
        assertEquals(6.021, inn.first { it[0] == 32.0 }[1], 0.0)
        assertEquals("[64,0]", ForkV2Json.write(inn.last().toList()))
        // never three points at one x
        for (p in listOf(out, inn)) for (i in 2 until p.size) assertFalse(p[i - 1][0] == p[i][0] && p[i - 2][0] == p[i][0], pts(p))
    }

    private fun plan(s: ForkV2Planner.Settings, a: ForkV2Analysis, b: ForkV2Analysis, ov: ForkV2MixOverride?): ForkV2Planner.Plan =
        ForkV2Planner.plan(s, "a", "b", a, b, a.durationSec, 60.0, 60 + ForkV2PlannerTest.EARLIEST_LEAD, null, ov)

    @Test
    fun aPresetMixPlaysTheBandAndAutoTheShelf() {
        val s = ForkV2Planner.Settings().also { it.version = 3 }
        val a = ForkV2PlannerTest.song("a", 120.0, 200.0, 0.9)
        val b = ForkV2PlannerTest.song("b", 120.0, 180.0, 0.9)
        val wave = plan(s, a, b, O.fromJson(ForkV2Json.parse("""{"preset":"wave"}""")))
        val m = ForkV2Mix.blend(wave, "a", "b", 200.0)
        assertTrue(m.out.bassBand && m.`in`.bassBand)
        assertEquals(-54.0, m.out.lowDb.at(m.t0 + m.D - 0.1), 1e-9)
        // the flag reaches the engines on every frame (ForkMixShelf.set's bassBand)
        val f = ForkV2Transition(wave, m).frameAt(m.t0 + m.D / 2, ForkV2Transition.Frame())
        assertTrue(f.outBassBand && f.inBassBand)
        val auto = ForkV2Mix.blend(plan(s, a, b, null), "a", "b", 200.0)
        assertFalse(auto.out.bassBand || auto.`in`.bassBand)
        val fa = ForkV2Transition(plan(s, a, b, null), auto).frameAt(auto.t0 + auto.D / 2, ForkV2Transition.Frame())
        assertFalse(fa.outBassBand || fa.inBassBand)
    }

    /** editor.md §6 "Where A ends" (the extension's bfa8ca2): a preset's A fader still up at the window's end closes within 10 ms. */
    @Test
    fun aIsClosedWithinTenMsAtTheWindowsEnd() {
        val s = ForkV2Planner.Settings().also { it.version = 3 }
        val a = ForkV2PlannerTest.song("a", 120.0, 200.0, 0.9)
        val b = ForkV2PlannerTest.song("b", 120.0, 180.0, 0.9)
        // a drawn volume holding A full to the window's end
        val held = O.fromJson(ForkV2Json.parse(
            """{"preset":"custom","lanes":{"volume":{"unit":"beat","out":[[0,1],[32,1]],"in":[[0,0],[16,1]]},"eq":"none","effect":"none"},"bars":8}""",
        ))
        val m = ForkV2Mix.blend(plan(s, a, b, held), "a", "b", 200.0)
        val end = m.t0 + m.D
        assertEquals(1.0, m.out.gain.at(end - 0.011), 1e-9)
        assertEquals(0.5, m.out.gain.at(end - 0.005), 1e-6)
        assertEquals(0.0, m.out.gain.at(end), 1e-9)
        assertEquals(0.0, m.out.gain.at(end + 1.0), 1e-9)
    }
}
