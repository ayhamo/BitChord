package com.music.bitchord.desktop

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Fork: the Kotlin half of the snap layouts hook (ForkNativeCaption). Revived's
 * DesktopWindowsCaptionMetricsTest tests the Windows-style buttons and top-bar inset this fork did
 * not take, so it is not ported; this checks what the native hit test is handed instead.
 */
class ForkNativeCaptionTest {

    @Test
    fun `the dot's rectangle is rounded outward to whole client pixels`() {
        assertContentEquals(
            intArrayOf(16, 7, 46, 38),
            ForkNativeCaption.nativeRect(Rect(16.4f, 7.9f, 45.1f, 37.2f)),
        )
    }

    @Test
    fun `an unplaced or empty dot gives an empty rectangle`() {
        assertContentEquals(intArrayOf(0, 0, 0, 0), ForkNativeCaption.nativeRect(Rect.Zero))
        assertContentEquals(intArrayOf(0, 0, 0, 0), ForkNativeCaption.nativeRect(Rect(10f, 10f, 10f, 30f)))
    }

    @Test
    fun `only the Maximize dot, under both of its names, becomes the native button`() {
        assertTrue(ForkNativeCaption.isMaximizeButton("Maximize"))
        assertTrue(ForkNativeCaption.isMaximizeButton("Restore"))
        assertFalse(ForkNativeCaption.isMaximizeButton("Minimize"))
        assertFalse(ForkNativeCaption.isMaximizeButton("Close"))
    }
}
