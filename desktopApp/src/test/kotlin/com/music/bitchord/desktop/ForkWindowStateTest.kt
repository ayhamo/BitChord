package com.music.bitchord.desktop

import com.music.bitchord.desktop.ForkWindowState.Bounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class ForkWindowStateTest {

    private val main = Bounds(0, 0, 1920, 1040) // 1080p, taskbar off the bottom
    private val right = Bounds(1920, 0, 2560, 1400)
    private val left = Bounds(-1280, 200, 1280, 984)

    private fun place(saved: Bounds?, vararg screens: Bounds) = ForkWindowState.place(saved, screens.toList(), 900, 600)

    @Test
    fun `nothing saved opens at the defaults`() {
        assertNull(place(null, main))
        assertNull(place(Bounds(10, 10, 0, 0), main))
        assertNull(place(Bounds(10, 10, 1200, 800)))
    }

    @Test
    fun `a window that fits stays where it was`() {
        assertEquals(Bounds(100, 80, 1220, 780), place(Bounds(100, 80, 1220, 780), main, right))
        assertEquals(Bounds(2100, 300, 1400, 900), place(Bounds(2100, 300, 1400, 900), main, right))
        assertEquals(Bounds(-1200, 250, 1000, 700), place(Bounds(-1200, 250, 1000, 700), main, left))
    }

    @Test
    fun `a window on a monitor that is gone opens centred on the main one`() {
        assertEquals(Bounds(350, 130, 1220, 780), place(Bounds(2100, 300, 1220, 780), main))
        assertEquals(Bounds(350, 130, 1220, 780), place(Bounds(-1200, 250, 1220, 780), main))
    }

    @Test
    fun `a window mostly off its screen is pulled back onto it`() {
        // Hanging off the right edge of the main screen with only its left part showing.
        assertEquals(Bounds(700, 260, 1220, 780), place(Bounds(1700, 900, 1220, 780), main))
        // Above the top: the caption strip is brought back on screen.
        assertEquals(Bounds(100, 0, 1220, 780), place(Bounds(100, -300, 1220, 780), main))
    }

    @Test
    fun `a sliver on a screen does not count as on it`() {
        // 50 px of the window on the main screen: not enough to grab, so centred.
        assertEquals(Bounds(350, 130, 1220, 780), place(Bounds(1870, 100, 1220, 780), main))
    }

    @Test
    fun `the screen holding most of the window wins`() {
        // Straddling the main and right screens, mostly on the right one.
        assertEquals(Bounds(1920, 100, 1220, 780), place(Bounds(1800, 100, 1220, 780), main, right))
    }

    @Test
    fun `too big for its screen is shrunk to it, never under the minimum`() {
        assertEquals(Bounds(0, 0, 1920, 1040), place(Bounds(-10, -10, 2600, 1500), main))
        assertEquals(Bounds(200, 100, 900, 600), place(Bounds(200, 100, 400, 300), main))
        // A screen smaller than the minimum: the screen wins.
        val tiny = Bounds(0, 0, 800, 560)
        assertEquals(Bounds(0, 0, 800, 560), place(Bounds(50, 50, 1220, 780), tiny))
    }

    // 1440 px at 125 %: 1152 logical, 1104 above a 48 px taskbar.
    private val laptop = Bounds(0, 0, 2048, 1104)

    @Test
    fun `an outside resize that fits is followed exactly`() {
        val snapped = Bounds(0, 0, 1024, 1104) // Windows snap: the left half
        assertSame(snapped, ForkWindowState.fit(snapped, listOf(laptop), 900, 600))
        val narrow = Bounds(300, 100, 820, 700)
        assertSame(narrow, ForkWindowState.fit(narrow, listOf(laptop)))
    }

    @Test
    fun `a window taller than the work area is brought back to it`() {
        // The PC check's window: 1170 logical tall on a 1104 work area.
        assertEquals(Bounds(40, 0, 900, 1104), ForkWindowState.fit(Bounds(40, 0, 900, 1170), listOf(laptop), 900, 600))
        // Hanging below the taskbar too: moved up as it shrinks.
        assertEquals(Bounds(40, 0, 900, 1104), ForkWindowState.fit(Bounds(40, 200, 900, 1170), listOf(laptop), 900, 600))
        // Too wide and too tall for its screen.
        assertEquals(Bounds(0, 0, 2048, 1104), ForkWindowState.fit(Bounds(-30, -20, 2400, 1300), listOf(laptop), 900, 600))
    }

    @Test
    fun `the clamp uses the screen holding most of the window and keeps the minimum`() {
        assertEquals(Bounds(2100, 0, 1000, 1400), ForkWindowState.fit(Bounds(2100, 50, 1000, 1500), listOf(main, right), 900, 600))
        // A work area under the window's minimum: the minimum stays, nothing to redo.
        val tiny = Bounds(0, 0, 800, 560)
        assertEquals(Bounds(0, 0, 900, 600), ForkWindowState.fit(Bounds(0, 0, 900, 700), listOf(tiny), 900, 600))
        val atMinimum = Bounds(0, 0, 900, 600)
        assertSame(atMinimum, ForkWindowState.fit(atMinimum, listOf(tiny), 900, 600))
    }

    @Test
    fun `a saved size taller than the screen restores clamped`() {
        assertEquals(Bounds(40, 0, 900, 1104), place(Bounds(40, 0, 900, 1170), laptop))
    }
}
