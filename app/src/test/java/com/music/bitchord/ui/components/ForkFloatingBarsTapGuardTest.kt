package com.music.bitchord.ui.components

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

/** Fork: the tap guard held to the floating bars' own box ([ForkFloatingBarsTapGuard]). */
class ForkFloatingBarsTapGuardTest {

    // LDPlayer's landscape: 1920 x 1080 px at 1.75 density, so the bars' 440 dp cap is 770 px.
    private val cap = 770

    @Test
    fun landscapeGuardIsTheBarsWidthNotTheScreens() {
        assertEquals(IntSize(770, 280), ForkTapGuard.size(1920, 1080, cap, 280))
    }

    @Test
    fun noMarginIsAddedAboveTheBars() {
        assertEquals(280, ForkTapGuard.size(1920, 1080, cap, 280).height)
    }

    @Test
    fun portraitGuardIsTheFullWidthTheBarsHaveThere() {
        assertEquals(IntSize(1080, 300), ForkTapGuard.size(1080, 1920, 1320, 300))
    }

    @Test
    fun noBarsNoGuard() {
        assertEquals(IntSize(0, 0), ForkTapGuard.size(1920, 1080, cap, 0))
    }

    @Test
    fun neverTallerThanTheParent() {
        assertEquals(IntSize(770, 1080), ForkTapGuard.size(1920, 1080, cap, 5000))
    }
}
