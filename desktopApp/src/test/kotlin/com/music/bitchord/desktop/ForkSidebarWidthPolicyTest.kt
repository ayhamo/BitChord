package com.music.bitchord.desktop

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Desktop Revived v1.10.1's `DesktopSidebarWidthPolicyTest`, for [ForkSidebarWidthPolicy]. */
class ForkSidebarWidthPolicyTest {
    @Test
    fun `narrow windows use a rail instead of hiding desktop navigation`() {
        assertTrue(ForkSidebarWidthPolicy.shouldUseRail(640f))
        assertTrue(ForkSidebarWidthPolicy.shouldUseRail(979f))
        assertFalse(ForkSidebarWidthPolicy.shouldUseRail(980f))
        assertFalse(ForkSidebarWidthPolicy.shouldUseRail(1440f))
    }

    @Test
    fun `automatic collapse does not depend on the saved preference`() {
        assertTrue(ForkSidebarWidthPolicy.isInlineCollapsed(800f, false))
        assertTrue(ForkSidebarWidthPolicy.isInlineCollapsed(800f, true))
        assertTrue(ForkSidebarWidthPolicy.isInlineCollapsed(1200f, true))
        assertFalse(ForkSidebarWidthPolicy.isInlineCollapsed(1200f, false))
    }

    @Test
    fun `expanded drawer only overlays narrow windows when requested`() {
        assertFalse(ForkSidebarWidthPolicy.isDrawerVisible(800f, false))
        assertTrue(ForkSidebarWidthPolicy.isDrawerVisible(800f, true))
        assertFalse(ForkSidebarWidthPolicy.isDrawerVisible(1200f, true))
    }

    /** Fork (audit area 1, item 6): no chevron on a list the Search page holds open, so no second sidebar. */
    @Test
    fun `the search page's held-open list offers no chevron`() {
        assertFalse(ForkSidebarWidthPolicy.showsCollapseChevron(rail = true, onSearchPage = true, inDrawer = false))
        assertTrue(ForkSidebarWidthPolicy.showsCollapseChevron(rail = false, onSearchPage = true, inDrawer = false))
        assertTrue(ForkSidebarWidthPolicy.showsCollapseChevron(rail = true, onSearchPage = false, inDrawer = false))
        assertTrue(ForkSidebarWidthPolicy.showsCollapseChevron(rail = false, onSearchPage = true, inDrawer = true))
    }

    /** Fork: the rail's expand control opens the drawer when narrow and never writes the saved choice. */
    @Test
    fun `the narrow toggle opens the drawer and keeps the saved choice`() {
        val saved = ForkTheme.sidebarCollapsed.value
        try {
            ForkSidebarDrawer.close()
            forkSidebarToggle(800f, inDrawer = false)
            assertTrue(ForkSidebarDrawer.open.value)
            assertTrue(ForkTheme.sidebarCollapsed.value == saved)
            forkSidebarToggle(800f, inDrawer = true)
            assertFalse(ForkSidebarDrawer.open.value)
            assertTrue(ForkTheme.sidebarCollapsed.value == saved)
        } finally {
            ForkSidebarDrawer.close()
        }
    }
}
