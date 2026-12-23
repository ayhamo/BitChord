package com.music.bitchord.playback.smart.automixv2

import com.music.bitchord.playback.smart.automixv2.ForkV2PlannerTest.Companion.EARLIEST_LEAD
import com.music.bitchord.playback.smart.automixv2.ForkV2PlannerTest.Companion.song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * editor.md §6, ruled 2026-11-26 [all]: a placed mix-out window may run up to A's length − 0.3, through its fading
 * outro, not only to its music end (`contentEndSec`). Spotify's Lush Life → Lean On mix-out at 176.4 s was pulled
 * back to 163.4 s by the music-end limit. Only a length asked for without a window still has to fit before the music end.
 */
class ForkV2WindowToEndTest {

    private fun ov(json: String) = ForkV2MixOverride.fromJson(ForkV2Json.parse(json))!!

    /** A song of 201 s whose music ends at 182 s (a fading outro after it). */
    private val a = song("a", 120.0, 201.0, 0.9).apply { contentEndSec = 182.0 }
    private val b = song("b", 120.0, 180.0, 0.9)

    private fun plan(o: ForkV2MixOverride) =
        ForkV2Planner.plan(ForkV2Planner.Settings(), "a", "b", a, b, 201.0, 60.0, 60.0 + EARLIEST_LEAD, null, o)

    @Test
    fun aPlacedWindowRunsIntoTheFadingOutro() {
        val p = plan(ov("""{"preset":"smooth","bars":8,"window":{"out":{"sec":176.4}}}"""))
        // played at its second (a seconds-only window, editor.md §6, ruled 2026-12-11), not pulled back to the music end's 165.7
        assertEquals(176.4, p.mixOutTrackTime, 1e-9)
        assertTrue(p.warnings.orEmpty().none { it.contains("the mix-out") }, p.warnings.toString())
    }

    /**
     * editor.md §6, ruled 2026-12-08 [all] (the extension's 8270292): a placed window may run past A's end, A playing out
     * inside the mix, as long as A still plays a bar of it (Spotify's Sorry -> One Dance runs 6 s past Sorry's end).
     */
    @Test
    fun aPlacedWindowMayRunPastAsEndWithABarOfItLeftToA() {
        val p = plan(ov("""{"preset":"smooth","bars":8,"window":{"out":{"sec":196.0}}}"""))
        assertEquals(196.0, p.mixOutTrackTime, 1e-9)
        assertTrue(p.mixOutTrackTime + p.durationSec > 201.0, "${p.mixOutTrackTime} + ${p.durationSec}")
        assertTrue(p.warnings.orEmpty().none { it.contains("the mix-out") }, p.warnings.toString())
        // 200 s: A wouldn't play a bar (2 s) of it by 200.7 s, so it moves back
        val q = plan(ov("""{"preset":"smooth","bars":8,"window":{"out":{"sec":200.0}}}"""))
        assertTrue(q.mixOutTrackTime + 2.0 <= 201.0 - 0.3 + 1e-6, "${q.mixOutTrackTime}")
        assertTrue(q.warnings.orEmpty().any { it.contains("the mix-out") }, q.warnings.toString())
    }

    /** editor.md §6, ruled 2026-11-26 [all]: B's placed mix-in may run until the window ends 0.3 s before B does (was 10 s). */
    @Test
    fun aPlacedMixInRunsUpToBsEnd() {
        val o = ov("""{"preset":"smooth","bars":8,"window":{"in":{"sec":160.0}}}""")
        val p = plan(o)
        // 180 s B, a 16 s window: 160 + 16 = 176 ends before 179.7, so it is kept (old limit: 180 - 10 - 16 = 154)
        assertEquals(160.0, p.mixInTrackTime, 0.26)
        assertTrue(p.warnings.orEmpty().none { it.contains("the mix-in") }, p.warnings.toString())
        val late = plan(ov("""{"preset":"smooth","bars":8,"window":{"in":{"sec":170.0}}}"""))
        assertTrue(late.mixInTrackTime + late.durationSec * (late.rate.takeIf { it > 0 } ?: 1.0) <= 180.0 - 0.3 + 0.26, "${late.mixInTrackTime}")
        assertEquals("the window has to end before B does", ForkV2EditorGeometry.LIMIT_WHY_IN[1])
    }

    @Test
    fun theEditorsLimitIsAsLengthLessTheSpan() {
        val m = ForkV2Planner.Plan().apply { style = "crossfade"; durationSec = 16.0 }
        val l = ForkV2EditorGeometry.windowLimits(m, a, b, 60.0)
        assertEquals(201.0 - 0.3 - 2.0, l.outHi, 1e-9) // a bar of it (2 s with no tempo) left to A
        assertEquals("the window has to end before A does", ForkV2EditorGeometry.LIMIT_WHY_OUT[1])
    }
}
