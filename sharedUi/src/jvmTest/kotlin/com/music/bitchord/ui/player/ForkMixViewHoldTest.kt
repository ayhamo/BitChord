package com.music.bitchord.ui.player

import com.music.bitchord.data.settings.MixDeck
import com.music.bitchord.data.settings.MixTransitionView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: the overview moves off a finished mix onto the next pair's plan (playback.md "The queue during a mix" rule 2). */
class ForkMixViewHoldTest {

    private fun deck(title: String) = MixDeck(title, "artist", null, 120.0, "C major", 200_000L, 0.0, 10.0)

    private fun view(out: String, into: String) = MixTransitionView(
        outgoing = deck(out),
        incoming = deck(into),
        outStart = 0.0, outEnd = 8.0, inStart = 0.0, inEnd = 8.0,
        beats = 16, beatMarks = FloatArray(0), fadeOut = FloatArray(0), fadeIn = FloatArray(0),
    )

    private val played = view("Vaina Loca", "SI NO ES CONTIGO")

    @Test
    fun aFinishedMixGivesWayToTheNextPairsPlan() {
        assertTrue(ForkMixViewHold.movesOn(true, played, view("SI NO ES CONTIGO", "Next song")))
    }

    @Test
    fun theSamePairPlannedAgainKeepsTheFrame() {
        assertFalse(ForkMixViewHold.movesOn(true, played, view("Vaina Loca", "SI NO ES CONTIGO")))
    }

    @Test
    fun withNoPreviewTheFrameStays() {
        assertFalse(ForkMixViewHold.movesOn(true, played, null))
    }

    @Test
    fun bitChordsOwnStyleKeepsUpstreamsHold() {
        assertFalse(ForkMixViewHold.movesOn(false, played, view("SI NO ES CONTIGO", "Next song")))
    }

    @Test
    fun onlyTheIncomingSongChangedStillMovesOn() {
        assertTrue(ForkMixViewHold.movesOn(true, played, view("Vaina Loca", "Another song")))
    }
}
