package com.music.bitchord.desktop

import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ported from BitChord Desktop Revived v1.10.1 DesktopPipStateTest. Its preferences round trip is
 * left out: it writes the real user Preferences node; [ForkPipSettings.decodeBounds] is kept.
 */
class ForkPipStateTest {
    @Test fun `monitor restoration supports negative origins and disconnected monitors`() {
        val left = Rectangle(-1920, 0, 1920, 1080); val right = Rectangle(0, 24, 1600, 900)
        val saved = ForkPipBounds(-1700, 300, 500, 340)
        assertEquals(saved, ForkPipGeometry.restore(saved, listOf(right, left)))
        val restored = ForkPipGeometry.restore(saved, listOf(right))
        assertTrue(right.contains(restored.x, restored.y))
        assertTrue(right.contains(restored.x + restored.width - 1, restored.y + restored.height - 1))
        val invalid = ForkPipGeometry.restore(ForkPipBounds(Int.MAX_VALUE, Int.MIN_VALUE, -4, 900000), listOf(right))
        assertEquals(500, invalid.width); assertEquals(900, invalid.height)
        assertTrue(right.contains(invalid.x, invalid.y))
    }

    @Test fun `arbitrary intermediate layout dimensions stay bounded and vary continuously`() {
        for (width in 320..1400 step 13) for (height in 180..1000 step 17) {
            val layout = ForkPipLayout.at(width.toFloat(), height.toFloat())
            assertTrue(layout.padding in 10f..24f)
            assertTrue(layout.transport in 34f..48f)
            assertTrue(layout.titleSp in 13f..22f)
            assertTrue(layout.lyricSp in 14f..29f)
            assertTrue(height - layout.padding * 2 - 28 - 20 - layout.transport - layout.gap * 3 > 0)
        }
        assertNotEquals(ForkPipLayout.at(437f, 283f), ForkPipLayout.at(438f, 284f))
        assertFalse(ForkPipLayout.at(700f, 950f).sideBySide)
        assertTrue(ForkPipLayout.at(820f, 410f).sideBySide)
    }

    @Test fun `lyrics switch at timestamps seek backward and distinguish real instrumental ends`() {
        val lines = listOf(LyricLine(1000, "First", sungUntilMs = 2000), LyricLine(4000, ""), LyricLine(6000, "Next"))
        assertEquals(ForkPipLyricSelection(-1, true), forkPipLyricSelection(lines, 500))
        assertEquals(ForkPipLyricSelection(0, false), forkPipLyricSelection(lines, 1500))
        assertEquals(ForkPipLyricSelection(0, true), forkPipLyricSelection(lines, 3000))
        assertEquals(ForkPipLyricSelection(1, true), forkPipLyricSelection(lines, 5000))
        assertEquals(ForkPipLyricSelection(2, false), forkPipLyricSelection(lines, 10000))
        assertEquals(ForkPipLyricSelection(0, false), forkPipLyricSelection(lines, 1500))
    }

    @Test fun `short vocal breaths do not flash instrumental`() {
        val lines = listOf(LyricLine(1000, "First", sungUntilMs = 2000), LyricLine(2400, "Next"))
        assertFalse(forkPipLyricSelection(lines, 2300).instrumental)
        val explicit = listOf(LyricLine(1000, "First"), LyricLine(2000, ""), LyricLine(2400, "Next"))
        assertEquals(ForkPipLyricSelection(0, false), forkPipLyricSelection(explicit, 2200))
    }

    @Test fun `old song lyrics are never adapted into a new track`() {
        val state = ForkPipState(
            Song("new", "Title", "Artist", null), true, false, false, 10000, true, true, false,
            "old", listOf(LyricLine(1000, "Old words")), false, null,
        )
        assertNull(state.currentLyrics())
        assertNotNull(state.copy(lyricsTrack = "new").currentLyrics())
    }

    @Test fun `malformed saved bounds are rejected`() {
        assertNull(ForkPipSettings.decodeBounds("NaN,5,300,240"))
        assertNull(ForkPipSettings.decodeBounds("1,2,3"))
        assertEquals(ForkPipBounds(-500, 20, 437, 283), ForkPipSettings.decodeBounds("-500,20,437,283"))
    }
}
