package com.music.bitchord.playback.smart

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * analysis-cases.md "A beat window kept" [all] (the extension's 5e103a5; the Morphe phone's 82738c5 BeatGridTest and
 * BarPhaseTest.anOldAnalysisIsKeptWithBothBeatWindows): double time halved, a beatless end read from the 59 s before
 * it, and an analysis saved before (ForkBeatSpans version 1) kept unless a beat window of it is empty.
 */
class ForkBeatWindowKeptTest {

    private fun ticks(from: Double, gap: Double, n: Int) = List(n) { from + it * gap }

    @Test
    fun doubleTimeIsHalvedNotThrownAway() {
        // Clarity's opening read at 255 BPM (every eighth note)
        assertEquals(127.5, BeatTracker.tempoFromBeats(ticks(0.2, 60 / 255.0, 32)), 1e-9)
        assertEquals(120.0, BeatTracker.tempoFromBeats(ticks(0.2, 0.5, 16)), 1e-9)
        assertEquals(0.0, BeatTracker.tempoFromBeats(ticks(0.0, 2.0, 16)), 0.0) // 30 BPM: still out of range
    }

    @Test
    fun aBeatlessEndReadsTheSpanBeforeIt() {
        val tail = ForkBeatSpans.spans(200.0).second!!
        assertEquals(82.0 to 141.0, ForkBeatSpans.before(tail))
        // (from the song's length - 118 s, only when that is 0 or later)
        assertEquals(0.0 to 59.0, ForkBeatSpans.before(ForkBeatSpans.spans(118.0).second!!))
        assertNull(ForkBeatSpans.before(ForkBeatSpans.spans(117.0).second!!))
    }

    @Test
    fun anOldAnalysisIsKeptWithBothBeatWindows() {
        assertEquals(2, ForkBeatSpans.VERSION)
        assertTrue(ForkBeatSpans.kept(1, head = true, tail = true, duration = 200.0))
        assertFalse(ForkBeatSpans.kept(1, head = true, tail = false, duration = 200.0))
        assertTrue(ForkBeatSpans.kept(1, head = true, tail = false, duration = 50.0)) // one window: the opening's
        assertFalse(ForkBeatSpans.kept(1, head = false, tail = true, duration = 200.0))
        assertFalse(ForkBeatSpans.kept(0, head = true, tail = true, duration = 200.0)) // the seamed model windows
        assertTrue(ForkBeatSpans.kept(2, head = false, tail = false, duration = 200.0))
    }

    @Test
    fun theStoreKeepsAVersionOneAnalysisUnlessABeatWindowIsEmpty() {
        val dir = Files.createTempDirectory("fork-beat-kept").toFile()
        try {
            val side = BeatSide(beats = ticks(1.0, 0.5, 16), downbeats = listOf(1.0), bpm = 120.0, confidence = 0.9)
            val both = TrackAnalysis(status = TrackAnalysis.STATUS_READY, bpm = 120.0, duration = 200.0, headBeats = side, tailBeats = side)
            AnalysisStore { dir }.save("both", both)
            AnalysisStore { dir }.save("noTail", both.copy(tailBeats = null))
            val files = File(dir, "smart_analysis").listFiles()!!.filter { it.name.endsWith(".json") }
            assertEquals(2, files.size)
            for (f in files) {
                assertTrue(f.readText().contains(""""forkBeatSpans":2"""))
                f.writeText(f.readText().replace(""""forkBeatSpans":2""", """"forkBeatSpans":1"""))
            }
            val store = AnalysisStore { dir }
            assertNotNull(store.load("both"), "a version 1 analysis with both beat windows is kept")
            assertNull(store.load("noTail"), "one with an empty beat window is analysed again")
        } finally {
            dir.deleteRecursively()
        }
    }
}
