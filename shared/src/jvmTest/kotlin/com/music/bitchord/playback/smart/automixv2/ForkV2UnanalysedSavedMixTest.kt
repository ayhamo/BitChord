package com.music.bitchord.playback.smart.automixv2

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A saved mix and a song not analysed yet (editor.md §6, the extension's 8556df1; The Hills -> After Hours, 2026-12-03):
 * the mix as saved, on its window in seconds and its file's tempo, without beat match, with a note; planned again with
 * beat match once both songs are analysed. Morph's UnanalysedSavedMixTest, case for case; and a saved mix without beat
 * match lasting its file's seconds (gridBpm, Morph's WindowLimitsTest).
 */
class ForkV2UnanalysedSavedMixTest {

    private val saved = """{"v":1,"preset":"custom","lanes":{"volume":{"unit":"beat","out":[[0,1],[32,1],[32,0]],"in":[[0,1],[32,1]]},""" +
        """"eq":"centerBassSwap","effect":"none"},"bars":8,"window":{"out":{"sec":203.972},"in":{"sec":17.69}},"gridBpm":113.07}"""

    private fun plan(a: ForkV2Analysis?, b: ForkV2Analysis?, dur: Double, pos: Double, saved: String?): ForkV2Planner.Plan =
        ForkV2Planner.plan(ForkV2Planner.Settings(), "a", "b", a, b, dur, pos, pos + 4.5, null,
            saved?.let { ForkV2MixOverride.fromJson(ForkV2Json.parse(it)) })

    private fun says(p: ForkV2Planner.Plan, what: String) = p.warnings.orEmpty().any { it.contains(what) }

    private fun song(id: String, bpm: Double, sec: Double) = ForkV2PlannerTest.song(id, bpm, sec, 0.9)

    @Test
    fun aSavedMixPlaysAsSavedWhileASongIsNotAnalysed() {
        val cases = listOf(null to null, song("a", 113.07, 243.0) to null, null to song("b", 108.0, 362.0))
        for ((a, b) in cases) {
            val p = plan(a, b, 243.0, 20.0, saved)
            val w = p.warnings.toString()
            assertEquals("custom", p.preset, w)
            assertTrue(p.unanalysed, w)
            assertFalse(p.fallback, w)
            assertEquals(203.972, p.mixOutTrackTime, 1e-6, w)
            assertEquals(17.69, p.mixInTrackTime, 1e-6, w) // B's length unknown: as saved
            assertEquals(8 * 240 / 113.07, p.durationSec, 1e-6, w)
            assertEquals(1.0, p.rate, 1e-9, w) // no beat match
            assertTrue(says(p, "a song not analysed in time: the saved mix plays without beat match"), w)
            // the drawn volume lane on the file's beat: A cut at beat 32
            val out = p.curves!!.out["gain"]!!
            assertEquals(32 * 60 / 113.07, out.last()[0], 0.01, out.map { it.toList() }.toString())
        }
        // both analysed: the usual beat-matched plan, not marked
        val both = plan(song("a", 113.07, 243.0), song("b", 113.07, 362.0), 243.0, 20.0, saved)
        assertEquals("custom", both.preset)
        assertFalse(both.unanalysed)
        assertFalse(says(both, "not analysed"))
    }

    @Test
    fun aSavedPresetWithNoWindowOrLengthSaysThePlainFadePlays() {
        val p = plan(null, null, 150.0, 10.0, """{"v":1,"preset":"custom","lanes":{"volume":"crossfade","eq":"none","effect":"none"}}""")
        assertTrue(p.fallback)
        assertNull(p.preset)
        assertFalse(p.unanalysed)
        assertTrue(says(p, "a plain fade instead of the saved mix"), p.warnings.toString())
        // no pick: the placeholder as before, no note
        assertNull(plan(null, null, 150.0, 10.0, null).warnings)
    }

    @Test
    fun plannedAgainOnceBothAreAnalysedWithTimeToSpare() {
        val p = plan(null, null, 243.0, 20.0, saved)
        // up to the hand-over's lead and 6 s before the mix-out (203.972 - 4 - 6)
        assertTrue(ForkV2Planner.replanUnanalysed(p, true, 193.9))
        assertFalse(ForkV2Planner.replanUnanalysed(p, true, 194.0))
        assertFalse(ForkV2Planner.replanUnanalysed(p, false, 100.0))
        val both = plan(song("a", 113.07, 243.0), song("b", 113.07, 362.0), 243.0, 20.0, saved)
        assertFalse(ForkV2Planner.replanUnanalysed(both, true, 100.0))
        assertFalse(ForkV2Planner.replanUnanalysed(null, true, 100.0))
    }

    /**
     * A saved mix played without beat match lasts its file's seconds, its bars on gridBpm (editor.md §6, ruled 2026-12-08
     * [all]: Just Can't Get Enough -> One Kiss, 16 bars at 128 BPM read here at 90, played 42.5 s for Spotify's 30.0 s).
     */
    @Test
    fun aSavedMixWithoutBeatMatchLastsItsFilesSeconds() {
        val a = song("a", 90.0, 220.0)
        val b = song("b", 124.0, 200.0)
        val p = ForkV2Planner.plan(ForkV2Planner.Settings(), "a", "b", a, b, a.durationSec, 20.0, 24.5, null,
            ForkV2MixOverride.fromJson(ForkV2Json.parse("""{"v":1,"beatMatch":"off","bars":16,"gridBpm":128,"window":{"out":{"sec":180.0},"in":{"sec":4.0}}}""")))
        assertEquals("crossfade", p.style)
        assertEquals(30.0, p.durationSec, 1e-6)
        assertEquals(180.0, p.mixOutTrackTime, 1e-6) // a seconds-only window plays at its second
    }
}
