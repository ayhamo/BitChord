package com.music.bitchord.ui.player

import com.music.bitchord.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fork: Best Mix's Restore order (spec/automix/best-mix.md rule 1, blob e5329c0f; audit 2026-11-28). */
class ForkBestMixActionTest {

    private fun song(id: String) = Song(videoId = id, title = id, artist = "a", thumbnailUrl = null)

    /** Best Mix sorted while "now" played, after a b c d; the listener then went back a song to "prev". */
    @Test
    fun theSongThatPlayedLeadsTheRestoredSongsAfterGoingBack() {
        val ids = ForkBestMixAction.restoreIds("now", listOf("a", "b", "c", "d"), "prev", listOf("now", "d", "c", "b", "a"))!!
        assertEquals(listOf("now", "a", "b", "c", "d"), ids)
        // on the queue: prev keeps playing, "now" is first after it, not left behind the restored songs
        val queue = listOf("prev", "now", "d", "c", "b", "a").map(::song)
        assertEquals(listOf("prev", "now", "a", "b", "c", "d"), ForkBestMixAction.reordered(queue, 0, ids).map { it.videoId })
    }

    @Test
    fun theSongStillPlayingIsNotMovedAgain() {
        assertEquals(listOf("a", "b", "c"), ForkBestMixAction.restoreIds("now", listOf("a", "b", "c"), "now", listOf("c", "b", "a")))
    }

    /** Dropped once the queue was replaced: fewer than half of the songs it would move are still in it. */
    @Test
    fun aReplacedQueueEndsRestore() {
        val moved = listOf("a", "b", "c", "d")
        assertNull(ForkBestMixAction.restoreIds("now", moved, "x", listOf("a", "y", "z")))
        assertEquals(listOf("now") + moved, ForkBestMixAction.restoreIds("now", moved, "x", listOf("a", "b", "z")))
        // the playing song counts as in the queue
        assertEquals(moved, ForkBestMixAction.restoreIds("a", moved, "a", listOf("b", "q")))
    }

    /**
     * Audit 2026-11-28 item 16: a song analysed (by the analyser's own store) after a first press is read
     * on the next press, not remembered as "no file" for the session.
     */
    @Test
    fun aSongAnalysedAfterAPressIsReadOnTheNext() {
        val dir = java.nio.file.Files.createTempDirectory("bestmix").toFile()
        val before = ForkBestMixAction.analysisHome
        try {
            ForkBestMixAction.analysisHome = dir
            assertNull(ForkBestMixAction.savedLoader()("x"))
            // the analyser writes through its own store
            com.music.bitchord.playback.smart.AnalysisStore { dir }.save(
                "x",
                com.music.bitchord.playback.smart.TrackAnalysis(status = com.music.bitchord.playback.smart.TrackAnalysis.STATUS_READY, bpm = 120.0, duration = 200.0),
            )
            assertEquals(120.0, ForkBestMixAction.savedLoader()("x")!!.bpm, 0.0)
        } finally {
            ForkBestMixAction.analysisHome = before
            dir.deleteRecursively()
        }
    }

    private fun appleSum(bpm: Double) = com.music.bitchord.playback.smart.automixv2.ForkBestMix.Summary(
        com.music.bitchord.playback.smart.automixv2.ForkBestMix.Edge(bpm = bpm),
        com.music.bitchord.playback.smart.automixv2.ForkBestMix.Edge(bpm = bpm),
        "apple",
    )

    /**
     * Best-mix.md rules 2, 3 and 8 (the owner's "sort them, per spec", 2026-11-28): a song with Apple's analysis and
     * none of ours gets Apple's summary, so it counts and is sorted, and has no saved analysis, so it is never planned.
     */
    @Test
    fun anAppleOnlySongHasAppleSummaryAndNoAnalysis() {
        val r = ForkBestMixAction.summaryOf(song("x"), { null }, { appleSum(120.0) })!!
        assertNull(r.first)
        assertEquals("apple", r.second!!.source)
    }

    /** Our saved analysis comes first; Apple isn't asked then. */
    @Test
    fun oursComesFirst() {
        var asked = false
        val t = com.music.bitchord.playback.smart.TrackAnalysis(status = com.music.bitchord.playback.smart.TrackAnalysis.STATUS_READY, bpm = 120.0, duration = 200.0)
        val r = ForkBestMixAction.summaryOf(song("x"), { t }, { asked = true; appleSum(90.0) })!!
        assertEquals("ours", r.second!!.source)
        org.junit.Assert.assertNotNull(r.first)
        org.junit.Assert.assertFalse(asked)
    }

    /** Neither ours nor Apple's (or Apple's with no field known): no summary, the song stays in place (4ac9460d). */
    @Test
    fun neitherOursNorApplesIsNoSummary() {
        assertNull(ForkBestMixAction.summaryOf(song("x"), { null }, { null }))
        val empty = com.music.bitchord.playback.smart.automixv2.ForkBestMix.Summary(
            com.music.bitchord.playback.smart.automixv2.ForkBestMix.Edge(), com.music.bitchord.playback.smart.automixv2.ForkBestMix.Edge(), "apple",
        )
        assertNull(ForkBestMixAction.summaryOf(song("x"), { null }, { empty }))
        assertNull(ForkBestMixAction.summaryOf(song("x"), { null }, { throw IllegalStateException("network") }))
    }
}
