package com.music.bitchord.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Desktop Revived v1.10.1's DesktopPageMemoryPolicyTest and DesktopHomeRetentionTest, for ForkPageMemory. */
class ForkPageMemoryTest {
    @Test fun oldestInactiveIsRemovedFirst() {
        val allowed = setOf("Home", "Search", "New")
        assertEquals("Home", ForkPageMemoryPolicy.oldestInactive(listOf("Home", "Search", "New"), "New", allowed))
        assertEquals("Search", ForkPageMemoryPolicy.oldestInactive(listOf("Search", "New"), "New", allowed))
    }

    @Test fun activePageIsProtected() {
        assertNull(ForkPageMemoryPolicy.oldestInactive(listOf("New"), "New", setOf("New")))
        assertNull(ForkPageMemoryPolicy.oldestInactive(listOf(ForkPageMemoryPolicy.HOME), ForkPageMemoryPolicy.HOME, ForkPageMemoryPolicy.EVICTABLE))
    }

    @Test fun unrelatedRoutesAreIgnored() {
        assertEquals("Home", ForkPageMemoryPolicy.oldestInactive(listOf("Library", "Home", "New"), "New", setOf("Home", "New")))
        assertEquals(
            ForkPageMemoryPolicy.EXPLORE,
            ForkPageMemoryPolicy.oldestInactive(listOf("library", ForkPageMemoryPolicy.EXPLORE, ForkPageMemoryPolicy.HOME), ForkPageMemoryPolicy.HOME, ForkPageMemoryPolicy.EVICTABLE),
        )
    }

    @Test fun thresholdMatchesRevived() {
        assertEquals(1_200L * 1024L * 1024L, ForkPageMemoryPolicy.TRIM_THRESHOLD_BYTES)
    }

    @Test fun noInactivePageTrimIsThrottled() {
        val limit = ForkPageMemoryPolicy.TRIM_THRESHOLD_BYTES
        val cooldown = ForkPageMemoryPolicy.ACTIVE_PAGE_TRIM_COOLDOWN_NS
        assertFalse(ForkPageMemoryPolicy.shouldTrimActivePage(limit - 1L, cooldown))
        assertFalse(ForkPageMemoryPolicy.shouldTrimActivePage(limit, cooldown - 1L))
        assertTrue(ForkPageMemoryPolicy.shouldTrimActivePage(limit, cooldown))
    }

    @Test fun trimProcessMemoryCompletesSafely() {
        ForkPageMemoryPolicy.trimProcessMemory()
    }

    @Test fun residentMemoryIsReadOnLinuxAndWindows() {
        val os = System.getProperty("os.name")
        if (os.contains("Linux", true) || os.contains("Windows", true)) {
            assertTrue((ForkPageMemoryPolicy.processResidentBytes() ?: 0L) > 0L)
        }
    }

    @Test fun homeFeedIsVisibleOnlyWithNothingOverIt() {
        assertTrue(forkHomeFeedVisible(onHome = true))
        assertFalse(forkHomeFeedVisible(onHome = false))
        assertFalse(forkHomeFeedVisible(onHome = true, nestedPageOpen = true))
        assertFalse(forkHomeFeedVisible(onHome = true, settingsOpen = true))
    }
}
