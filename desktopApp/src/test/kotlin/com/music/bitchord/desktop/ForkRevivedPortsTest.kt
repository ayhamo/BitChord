package com.music.bitchord.desktop

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForkRevivedPortsTest {

    @Test
    fun `the hero follows the page's width between Revived's bounds`() {
        assertEquals(470.dp, ForkRevivedArtist.heroHeight(600.dp))
        assertEquals(705.dp, ForkRevivedArtist.heroHeight(2000.dp))
        val mid = ForkRevivedArtist.heroHeight(1200.dp)
        assertTrue(mid > 560.dp && mid < 570.dp)
    }

    @Test
    fun `the strip stays clear while the hero is under it`() {
        assertTrue(ForkRevivedArtist.heroUnder(firstIndex = 0, firstOffset = 0, heroPx = 600, barPx = 64))
        assertTrue(ForkRevivedArtist.heroUnder(0, 535, 600, 64))
        assertFalse(ForkRevivedArtist.heroUnder(0, 536, 600, 64))
        assertFalse(ForkRevivedArtist.heroUnder(1, 0, 600, 64))
    }

    @Test
    fun `quick actions offer what the menu's rows did`() {
        val youtube = ForkMenuQuickActionsRules.tiles(signedIn = true, offline = false, navidrome = false, station = false)
        assertEquals(ForkMenuQuickActionsRules.Tiles(like = true, dislike = true, share = true), youtube)
        val guest = ForkMenuQuickActionsRules.tiles(signedIn = false, offline = false, navidrome = false, station = false)
        assertEquals(ForkMenuQuickActionsRules.Tiles(like = false, dislike = false, share = true), guest)
        val local = ForkMenuQuickActionsRules.tiles(signedIn = true, offline = true, navidrome = false, station = false)
        assertFalse(local.any)
    }

    @Test
    fun `a Navidrome song gets its star, a station nothing`() {
        val navidrome = ForkMenuQuickActionsRules.tiles(signedIn = false, offline = true, navidrome = true, station = false)
        assertEquals(ForkMenuQuickActionsRules.Tiles(like = true, dislike = false, share = false), navidrome)
        assertFalse(ForkMenuQuickActionsRules.tiles(signedIn = true, offline = true, navidrome = true, station = true).any)
    }
}
