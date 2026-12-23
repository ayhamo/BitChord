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

    @Test fun searchCountsAsExploreSoItsLandingIsNeverDroppedUnderIt() {
        assertEquals(ForkPageMemoryPolicy.EXPLORE, forkMemoryPage(homeFeedVisible = false, destinationId = "search"))
        assertEquals(ForkPageMemoryPolicy.EXPLORE, forkMemoryPage(homeFeedVisible = false, destinationId = "explore"))
        assertEquals(ForkPageMemoryPolicy.HOME, forkMemoryPage(homeFeedVisible = true, destinationId = "listen-now"))
        assertEquals("listen-now", forkMemoryPage(homeFeedVisible = false, destinationId = "listen-now"))
        assertEquals(ForkPageMemoryPolicy.NEW, forkMemoryPage(homeFeedVisible = false, destinationId = "new"))
        // Explore used last, Search on screen now: nothing of Explore's is evictable.
        assertNull(
            ForkPageMemoryPolicy.oldestInactive(
                listOf(ForkPageMemoryPolicy.EXPLORE, "library"),
                forkMemoryPage(false, "search"),
                ForkPageMemoryPolicy.EVICTABLE,
            ),
        )
    }

    @Test fun newIsEvictableLikeRevivedsNewPage() {
        assertTrue(ForkPageMemoryPolicy.NEW in ForkPageMemoryPolicy.EVICTABLE)
        assertEquals(
            ForkPageMemoryPolicy.NEW,
            ForkPageMemoryPolicy.oldestInactive(listOf(ForkPageMemoryPolicy.NEW, ForkPageMemoryPolicy.HOME), ForkPageMemoryPolicy.HOME, ForkPageMemoryPolicy.EVICTABLE),
        )
    }

    @Test fun newReloadsWhenYouTubeIsSwitchedAndNeverDrawsTheOtherSwitchsFeed() {
        val feed = com.music.bitchord.data.model.UiState.Success(listOf(com.music.bitchord.data.model.HomeShelf("New releases", emptyList())))
        val loading = com.music.bitchord.data.model.UiState.Loading
        assertFalse(ForkNewFeed.needsLoad(0, feed, loadedWith = true, youtubeEnabled = true))
        assertTrue(ForkNewFeed.needsLoad(0, feed, loadedWith = true, youtubeEnabled = false))
        assertTrue(ForkNewFeed.needsLoad(0, feed, loadedWith = null, youtubeEnabled = true))
        assertTrue(ForkNewFeed.needsLoad(1, feed, loadedWith = true, youtubeEnabled = true))
        assertTrue(ForkNewFeed.needsLoad(0, loading, loadedWith = true, youtubeEnabled = true))
        assertEquals(feed, ForkNewFeed.shown(feed, loadedWith = true, youtubeEnabled = true))
        assertEquals(loading, ForkNewFeed.shown(feed, loadedWith = true, youtubeEnabled = false))
    }

    @Test fun radioNeverDrawsAnotherListenersMixes() {
        val mixes = com.music.bitchord.data.model.UiState.Success(listOf("mix"))
        val loading = com.music.bitchord.data.model.UiState.Loading
        assertEquals(mixes, ForkRadioFeed.shown(mixes, stateFor = "acc1/profileA", listener = "acc1/profileA"))
        assertEquals(loading, ForkRadioFeed.shown(mixes, stateFor = "acc1/profileA", listener = "acc2/profileA"))
        assertEquals(loading, ForkRadioFeed.shown(mixes, stateFor = "acc1/profileA", listener = "acc1/profileB"))
        assertEquals(loading, ForkRadioFeed.shown(mixes, stateFor = null, listener = "acc1/profileA"))
        val error = com.music.bitchord.data.model.UiState.Error("x")
        assertEquals(loading, ForkRadioFeed.shown(error, stateFor = "acc1/profileA", listener = "acc2/profileA"))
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
