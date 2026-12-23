package com.music.bitchord.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class ForkTopPicksKeyTest {

    @Test
    fun `the row is keyed by the channel as the saved Home is`() {
        val own = ForkTopPicks.listenerKey("true/acc1", null)
        val brand = ForkTopPicks.listenerKey("true/acc1", "UCbrand")
        assertEquals("true/acc1", own)
        assertNotEquals(own, brand)
        assertEquals(ForkDesktopHomeCache.cacheIdentity("true/acc1", "UCbrand"), brand)
        assertNull(ForkTopPicks.listenerKey(null, "UCbrand"))
    }

    @Test
    fun `a channel switch within the hour builds again`() {
        val slot = "2026-11-28T20"
        val before = ForkTopPicks.listenerKey("true/acc1", null)
        val after = ForkTopPicks.listenerKey("true/acc1", "UCbrand")
        assertFalse(ForkTopPicks.upToDate(after, before, building = false, doneSlot = slot, slot = slot))
    }
}
