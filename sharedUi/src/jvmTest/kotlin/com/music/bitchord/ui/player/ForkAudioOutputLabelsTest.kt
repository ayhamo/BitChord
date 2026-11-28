package com.music.bitchord.ui.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Desktop Revived v1.10.1's AudioOutputLabelsTest, for forkDesktopOutputLabel. */
class ForkAudioOutputLabelsTest {
    private val local = AudioOutputDevice(0, "System default", AudioOutputKind.PHONE, true)

    @Test fun desktopUsesPersonalDefaultLabelAndPreservesOtherRoutes() {
        assertEquals("Alex’s Desktop", forkDesktopOutputLabel(local, "Alex Smith", desktop = true))
        assertEquals("Taylor’s Desktop", forkDesktopOutputLabel(null, "Taylor Smith", desktop = true))
        assertEquals("This Desktop", forkDesktopOutputLabel(local, null, desktop = true))
        assertEquals("This Desktop", forkDesktopOutputLabel(local, "  ", desktop = true))
        assertNull(forkDesktopOutputLabel(AudioOutputDevice(1, "Galaxy Buds2", AudioOutputKind.BLUETOOTH, true), "Alex", desktop = true))
        assertNull(forkDesktopOutputLabel(AudioOutputDevice(2, "", AudioOutputKind.HDMI, true), "Alex", desktop = true))
    }

    @Test fun thePhoneKeepsUpstreamsLabels() {
        assertNull(forkDesktopOutputLabel(local.copy(name = ""), "Alex Smith", desktop = false))
        assertNull(forkDesktopOutputLabel(null, null, desktop = false))
    }

    @Test fun thisJvmBuildIsThePc() {
        assertEquals(true, forkWidePlayer)
    }
}
