package com.music.bitchord.desktop

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fork: where Appearance > Window buttons puts the caption buttons (ForkWindowButtons), which of
 * them the snap layouts hook takes for Maximize, and Windows 11's hover colours. Revived's
 * DesktopWindowsCaptionMetricsTest checks its frame-wide inset, which this port does not need.
 */
class ForkWindowButtonsTest {

    @Test
    fun `the dots keep their places and the Windows buttons go to the top right bar`() {
        val mac = ForkCaptionStyle.MAC
        val win = ForkCaptionStyle.WINDOWS
        assertEquals(ForkCaptionPlace.SIDEBAR_HEAD, ForkWindowButtons.place(mac, titleBar = false, oldTop = false))
        assertEquals(ForkCaptionPlace.SIDEBAR_HEAD, ForkWindowButtons.place(mac, titleBar = false, oldTop = true))
        assertEquals(ForkCaptionPlace.TITLE_BAR, ForkWindowButtons.place(mac, titleBar = true, oldTop = false))
        assertEquals(ForkCaptionPlace.TITLE_STRIP, ForkWindowButtons.place(win, titleBar = false, oldTop = false))
        assertEquals(ForkCaptionPlace.TOP_PLAYER, ForkWindowButtons.place(win, titleBar = false, oldTop = true))
        assertEquals(ForkCaptionPlace.TITLE_BAR, ForkWindowButtons.place(win, titleBar = true, oldTop = true))
    }

    @Test
    fun `the saved choice falls back to the dots`() {
        assertEquals(ForkCaptionStyle.MAC, ForkWindowButtons.parse(null))
        assertEquals(ForkCaptionStyle.MAC, ForkWindowButtons.parse("bogus"))
        assertEquals(ForkCaptionStyle.WINDOWS, ForkWindowButtons.parse("WINDOWS"))
    }

    @Test
    fun `only the Maximize button is handed to the snap layouts hook`() {
        val hooked = ForkWindowsCaptionButton.entries.flatMap { button ->
            listOf(false, true).map { maximized -> ForkWindowButtons.label(button, maximized) }
        }.filter(ForkNativeCaption::isMaximizeButton)
        assertEquals(listOf("Maximize", "Restore"), hooked)
        assertEquals(listOf(ForkWindowsCaptionButton.MINIMIZE, ForkWindowsCaptionButton.MAXIMIZE, ForkWindowsCaptionButton.CLOSE), ForkWindowsCaptionButton.entries)
    }

    @Test
    fun `close turns Windows red with a white glyph, the others a faint wash`() {
        val fg = Color.White
        val close = ForkWindowsCaptionButton.CLOSE
        val min = ForkWindowsCaptionButton.MINIMIZE
        assertEquals(Color(0xFFC42B1C), ForkWindowButtons.fill(close, hovered = true, pressed = false, foreground = fg))
        assertEquals(Color(0xFFB22719), ForkWindowButtons.fill(close, hovered = true, pressed = true, foreground = fg))
        assertEquals(Color.White, ForkWindowButtons.glyph(close, hovered = true, pressed = false, foreground = Color.Black, focused = false))
        assertEquals(Color.Transparent, ForkWindowButtons.fill(min, hovered = false, pressed = false, foreground = fg))
        assertEquals(fg.copy(alpha = 0.09f), ForkWindowButtons.fill(min, hovered = true, pressed = false, foreground = fg))
        assertEquals(fg.copy(alpha = 0.13f), ForkWindowButtons.fill(min, hovered = true, pressed = true, foreground = fg))
        assertTrue(ForkWindowButtons.glyph(min, hovered = false, pressed = false, foreground = fg, focused = false).alpha < 1f)
    }
}
