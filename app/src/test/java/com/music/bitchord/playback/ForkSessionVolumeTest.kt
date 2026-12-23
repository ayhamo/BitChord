package com.music.bitchord.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForkSessionVolumeTest {
    @Test
    fun aControllerVolumeBecomesTheDeviceStepOnItsScale() {
        assertEquals(8, ForkSessionVolume.deviceStep(0, 15, 0.5f)) // media stream, 15 steps
        assertEquals(15, ForkSessionVolume.deviceStep(0, 15, 1f))
        assertEquals(0, ForkSessionVolume.deviceStep(0, 15, 0f))
        assertEquals(37, ForkSessionVolume.deviceStep(0, 100, 0.37f)) // Cast / DAC scale
        assertEquals(15, ForkSessionVolume.deviceStep(0, 15, 3f))
        assertEquals(0, ForkSessionVolume.deviceStep(0, 15, -1f))
    }

    @Test
    fun noRangeOrNoNumberMovesNothing() {
        assertNull(ForkSessionVolume.deviceStep(0, 0, 0.5f))
        assertNull(ForkSessionVolume.deviceStep(0, 15, Float.NaN))
    }
}
