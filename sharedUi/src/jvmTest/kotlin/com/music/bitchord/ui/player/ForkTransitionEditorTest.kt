package com.music.bitchord.ui.player

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: the transition editor's guards (audit 2026-11-24): narrow pictures, the progress sweep, the drawing state. */
class ForkTransitionEditorTest {

    @Test
    fun aNarrowOrUnlaidPictureNeitherThrowsNorDraws() {
        // wider than the chip: centred on the mix, kept 2 px inside
        assertEquals(40f, chipLeft(mid = 80f, chipWidth = 80f, width = 400f), 0f)
        assertEquals(2f, chipLeft(mid = 0f, chipWidth = 80f, width = 400f), 0f)
        assertEquals(318f, chipLeft(mid = 400f, chipWidth = 80f, width = 400f), 0f)
        // narrower than the chip (the clamp's range was empty and coerceIn threw): centred
        assertEquals(-20f, chipLeft(mid = 10f, chipWidth = 80f, width = 40f), 0f)
        assertFalse(editorSized(0f, 120f))
        assertFalse(editorSized(300f, 0f))
        assertTrue(editorSized(300f, 120f))
    }

    /** Audit 2026-11-28 area 3 #10: zoomed in, the play button stays inside the picture as the pill does. */
    @Test
    fun thePlayButtonStaysInsideAZoomedPicture() {
        assertEquals(178f, playButtonLeft(mid = 200f, buttonWidth = 44f, width = 400f), 0f)
        // the window's middle far off the left or the right edge (zoomed into one song's end)
        assertEquals(2f, playButtonLeft(mid = -900f, buttonWidth = 44f, width = 400f), 0f)
        assertEquals(354f, playButtonLeft(mid = 2_500f, buttonWidth = 44f, width = 400f), 0f)
        // narrower than the button: centred, no throw
        assertEquals(-2f, playButtonLeft(mid = 5_000f, buttonWidth = 44f, width = 40f), 0f)
    }

    /**
     * Audit 2026-11-28 area 3 #1: the play button's Preview shows ■ from the player, not from a latch: for its own
     * pair, while the player plays, between the Preview's start and the mix-out, or just after the press while the
     * seek lands. A pause, a seek back, or the mix reached drop the note; another pair neither shows nor drops it.
     */
    @Test
    fun thePreviewsStopIsDerivedFromThePlayer() {
        fun at(
            pos: Double,
            playing: Boolean = true,
            since: Long = 10_000L,
            previewing: String? = "a>b",
            pair: String? = "a>b",
        ) = previewButton(previewing, pair, playing, pos, previewAtSec = 120.4, mixOutSec = 140.0, sincePressMs = since)

        assertEquals(PreviewButton(stop = true, drop = false), at(121.0))
        assertEquals(PreviewButton(stop = true, drop = false), at(119.0)) // whole seconds: the seek's landing second
        // just pressed, the planner's position still the one before the seek: ■, kept
        assertEquals(PreviewButton(stop = true, drop = false), at(30.0, since = 200L))
        // just pressed with the player paused: ▶, the note kept until the wait is over
        assertEquals(PreviewButton(stop = false, drop = false), at(30.0, playing = false, since = 200L))
        // a transport pause, a seek back before the Preview, the mix-out reached: ▶ and the note goes
        assertEquals(PreviewButton(stop = false, drop = true), at(125.0, playing = false))
        assertEquals(PreviewButton(stop = false, drop = true), at(60.0))
        assertEquals(PreviewButton(stop = false, drop = true), at(140.0))
        // the popup closed, the mix played, and the same pair shows again later from its start
        assertEquals(PreviewButton(stop = false, drop = true), at(5.0))
        // no plan position yet
        assertEquals(PreviewButton(stop = false, drop = true), at(Double.NaN))
        // another pair, or none pressed: neither
        assertEquals(PreviewButton(stop = false, drop = false), at(121.0, pair = "c>d"))
        assertEquals(PreviewButton(stop = false, drop = false), at(121.0, previewing = null))
    }

    @Test
    fun theSweepRunsOnlyWhileTheRowIsSeen() {
        assertTrue(progressSweeps(visible = true, fill = Float.NaN))
        assertFalse(progressSweeps(visible = false, fill = Float.NaN)) // held for its room at alpha 0
        assertFalse(progressSweeps(visible = true, fill = 0.4f))
        assertFalse(progressSweeps(visible = true, fill = null))
    }

    @Test
    fun anotherPairOrResetDropsTheChosenCurve() {
        ForkEditorUi.closeDrawing()
        ForkEditorUi.showing("a>b")
        ForkEditorUi.drawKey = "gain"
        ForkEditorUi.showing(null) // the plan worked out again after a save: still drawing
        ForkEditorUi.showing("a>b")
        assertEquals("gain", ForkEditorUi.drawKey)
        ForkEditorUi.showing("b>c") // the song moved on with the popup open
        assertNull(ForkEditorUi.drawKey)
        ForkEditorUi.drawKey = "highDb"
        ForkEditorUi.stopDrawing() // Reset to Auto
        assertNull(ForkEditorUi.drawKey)
        assertNull(ForkEditorUi.pointDrag)
        ForkEditorUi.closeDrawing()
    }

    /** Audit 2026-11-26 3a #8: the replace question, a drag and a Draw waiting on a loop mix don't outlive their pair. */
    @Test
    fun closingOrResettingLeavesNoQuestionDragOrWaitingDraw() {
        ForkEditorUi.askReplace = ForkEditorUi.ReplaceAsk("Replace the drawing?") {}
        ForkEditorUi.drag = EditorDrag("a>b", out = true, base = 10.0, pos = com.music.bitchord.playback.smart.automixv2.ForkV2MixOverride.Position(1, 1, 0, 10.0), limit = null)
        ForkEditorUi.pendingDraw = "a>b" to "volume"
        ForkEditorUi.closeDrawing()
        assertNull(ForkEditorUi.askReplace)
        assertNull(ForkEditorUi.drag)
        assertNull(ForkEditorUi.pendingDraw)

        // Reset to Auto
        ForkEditorUi.askReplace = ForkEditorUi.ReplaceAsk("Replace the drawing?") {}
        ForkEditorUi.pendingDraw = "a>b" to "volume"
        ForkEditorUi.stopDrawing()
        assertNull(ForkEditorUi.pendingDraw)
        assertNull(ForkEditorUi.askReplace)
        ForkEditorUi.closeDrawing()
    }

    /** Audit 2026-11-26 3a #10: "Set" is off for an empty or unreadable box, and for the value already saved. */
    @Test
    fun setTakesOnlyANewNumber() {
        assertNull(lateToSet("", 0.0))
        assertNull(lateToSet(".", 2.0))
        assertNull(lateToSet("abc", 2.0))
        assertNull(lateToSet("2", 2.0))
        assertNull(lateToSet("0", 0.0))
        assertEquals(2.5, lateToSet("2,5", 0.0)!!, 0.0)
        assertEquals(0.0, lateToSet("0", 3.0)!!, 0.0)
    }

    /** editor.md §14 rule 7: the length pill's words (its chevron is drawn beside them, not typed in). */
    @Test
    fun theLengthPillSaysTheLength() {
        assertEquals("Auto · 8 bars", lengthPillText("blend", 8, 15.5, picked = false))
        assertEquals("16 bars", lengthPillText("blend", 16, 31.0, picked = true))
        assertEquals("1 bar", lengthPillText("blend", 1, 2.0, picked = true))
        assertEquals("12 bars", lengthPillText("loop", 12, 24.0, picked = false)) // the loop's total bars
        assertEquals("1.5 s", lengthPillText("crossfade", 0, 1.5, picked = false))
        assertEquals("6.0 s", lengthPillText("blend", 0, 6.0, picked = false))
        // audit 2026-11-28 #18: a Loop pick shows its bars with no "Auto"; a plan with no bars its seconds, picked or not
        assertEquals("8 bars", lengthPillText("blend", 8, 15.5, picked = false, loopPick = true))
        assertEquals("2.0 s", lengthPillText("crossfade", 8, 2.0, picked = true))
        assertEquals("3.5 s", lengthPillText("blend", 0, 3.5, picked = true, loopPick = true))
    }

    /** audit 2026-11-28 #15: an unheard band is its colour at 25% worked out onto #121212, opaque (no show-through). */
    @Test
    fun dimmedBandsAreBlendedOntoTheCard() {
        fun rgb(c: androidx.compose.ui.graphics.Color): IntArray {
            val v = c.toArgb()
            return intArrayOf((v shr 16) and 0xFF, (v shr 8) and 0xFF, v and 0xFF, (v ushr 24) and 0xFF)
        }
        fun near(want: IntArray, got: IntArray) {
            for (k in 0..2) assertTrue("channel $k: ${got[k]} vs ${want[k]}", kotlin.math.abs(got[k] - want[k]) <= 1)
            assertEquals(0xFF, got[3])
        }
        near(intArrayOf(19, 26, 59), rgb(dimOnCard(WaveLow)))
        near(intArrayOf(64, 62, 58), rgb(dimOnCard(WaveHigh)))
        near(intArrayOf(0x12, 0x12, 0x12), rgb(dimOnCard(EditorCardColor)))
    }

    /** editor.md §14 rule 11: a column is the loudest bin it covers, widened by the hold each side, inside the array. */
    @Test
    fun aColumnIsTheLoudestMomentAroundIt() {
        val bins = floatArrayOf(0.1f, 0.9f, 0.2f, 0.3f, 0.0f, 0.5f, 0.4f)
        assertEquals(0.3f, wavePeak(bins, 3, 3, 0), 0f)
        assertEquals(0.5f, wavePeak(bins, 3, 4, 1), 0f) // 2..5
        assertEquals(0.9f, wavePeak(bins, 3, 3, 2), 0f) // 1..5
        assertEquals(0.9f, wavePeak(bins, 0, 0, 5), 0f) // clamped at both ends
        assertEquals(0.5f, wavePeak(bins, 6, 6, 1), 0f)
        assertEquals(0.5f, wavePeak(bins, 6, 4, 0), 0f) // a backwards span still reads its bins
        assertEquals(0f, wavePeak(FloatArray(0), 0, 3, 2), 0f)
    }

    /** editor.md §14 rule 3: only the unheard parts are dimmed: the playing song after the window, the next before it. */
    @Test
    fun onlyTheUnheardPartsAreDimmed() {
        assertTrue(waveHeard(out = true, t = -5.0, D = 16.0))
        assertTrue(waveHeard(out = true, t = 8.0, D = 16.0))
        assertTrue(waveHeard(out = true, t = 16.0, D = 16.0))
        assertFalse(waveHeard(out = true, t = 16.5, D = 16.0))
        assertFalse(waveHeard(out = false, t = -0.5, D = 16.0))
        assertTrue(waveHeard(out = false, t = 0.0, D = 16.0))
        assertTrue(waveHeard(out = false, t = 30.0, D = 16.0))
    }

    /** editor.md §14 rules 1, 3, 5 (revised in spec c519759): Spotify's sampled colours, EQ yellow and the filter pink. */
    @Test
    fun theColoursAreSpotifys() {
        assertEquals(0xFF41ADDF.toInt(), VolumeColor.toArgb())
        assertEquals(0xFFFFD035.toInt(), EqColor.toArgb())
        assertEquals(0xFFEF97FF.toInt(), EffectColor.toArgb())
        assertEquals(0xFFDADADA.toInt(), FxColor.toArgb())
        assertEquals(0xFFFFA500.toInt(), LoopingColor.toArgb())
        assertEquals(0xFF1432B4.toInt(), WaveLow.toArgb())
        assertEquals(0xFF844C1A.toInt(), WaveMid.toArgb())
        assertEquals(0xFFC68434.toInt(), WaveMidEdge.toArgb())
        assertEquals(0xFFCBC3B3.toInt(), WaveHigh.toArgb())
        assertEquals(0xFF121212.toInt(), EditorCardColor.toArgb())
    }

    /** editor.md §14 rule 2: the song rows' m:ss; rule 6: ■ is dropped once the popup shows another pair. */
    @Test
    fun rowsSayMinutesAndAPreviewEndsWithItsPair() {
        assertEquals("3:07", songDuration(187_400L))
        assertEquals("0:05", songDuration(5_000L))
        assertEquals("12:00", songDuration(720_000L))
        assertEquals("", songDuration(0L))

        ForkEditorUi.closeDrawing()
        ForkEditorUi.showing("a>b")
        ForkEditorUi.previewing = "a>b"
        ForkEditorUi.showing(null)
        ForkEditorUi.showing("a>b")
        assertEquals("a>b", ForkEditorUi.previewing)
        ForkEditorUi.showing("b>c")
        assertNull(ForkEditorUi.previewing)
        ForkEditorUi.closeDrawing()
    }
}
