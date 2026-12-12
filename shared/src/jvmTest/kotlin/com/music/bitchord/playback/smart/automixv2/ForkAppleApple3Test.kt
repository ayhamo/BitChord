package com.music.bitchord.playback.smart.automixv2

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * apple-analysis.md 5.1 and 6 (the extension's 50c28fc, 2026-12-09): a weak Apple grid gives way to the first 59 s'
 * grid, else to ours; overlays are `apple3`, and an `apple2` one with both grids at 0.6 or more is kept.
 */
class ForkAppleApple3Test {
    private fun grid(conf: Double) = mapOf("bpm" to 120.0, "beatIntervalSec" to 0.5, "firstDownbeatSec" to 0.1, "gridConfidence" to conf)

    @Test
    fun anApple2OverlayIsKeptOnlyWhenBothGridsAreStrong() {
        assertEquals("apple3", ForkAppleAnalysisStore.VERSION)
        assertTrue(ForkAppleAnalysisStore.keptApple2(mapOf("version" to "apple2", "grid" to grid(0.9), "tailGrid" to grid(0.6))))
        assertTrue(ForkAppleAnalysisStore.keptApple2(mapOf("version" to "apple2", "grid" to grid(0.9), "tailGrid" to null)))
        assertFalse(ForkAppleAnalysisStore.keptApple2(mapOf("version" to "apple2", "grid" to grid(0.59), "tailGrid" to grid(0.9))))
        assertFalse(ForkAppleAnalysisStore.keptApple2(mapOf("version" to "apple2", "grid" to grid(0.9), "tailGrid" to grid(0.3))))
        assertFalse(ForkAppleAnalysisStore.keptApple2(mapOf("version" to "apple1", "grid" to grid(0.9))))
    }

    @Test
    fun noAppleGridLeavesOursInPlace() {
        // a tempo that moves inside the first 59 s too: no grid of Apple's, so the analysis keeps its own
        val beats = DoubleArray(100) { 500.0 + it * 470 }.let { b -> b + DoubleArray(300) { b[99] + (it + 1) * 455.0 } }
        val bars = beats.filterIndexed { i, _ -> i % 4 == 0 }.toDoubleArray()
        val m = ForkAppleAnalysis.toAnalysis(ForkAppleAnalysis.Attrs(beatsMs = beats, barsMs = bars, keyTonic = "C", keyMode = "minor"), 0.0, 186.0)!!
        assertNull(m.grid)
        assertNull(m.headBeats)
        val a = ForkV2Analysis().also { it.bpm = 128.0; it.beatIntervalSec = 60 / 128.0; it.firstDownbeatSec = 0.4; it.gridConfidence = 0.8 }
        m.applyTo(a)
        assertEquals(128.0, a.bpm)
        assertEquals(0.8, a.gridConfidence)
        assertTrue(ForkAppleAnalysis.missing(m, 186.0).beats)
    }
}
