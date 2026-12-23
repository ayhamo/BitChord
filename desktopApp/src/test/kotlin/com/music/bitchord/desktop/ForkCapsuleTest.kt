package com.music.bitchord.desktop

import com.music.bitchord.data.model.NAVIDROME_ID_PREFIX
import com.music.bitchord.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The capsule's narrow-width overflow and its like rule (ForkMiniPlayer.kt; audit area 1, items 5 and 12). */
class ForkCapsuleTest {
    /** Revived v1.10.1 DesktopMiniPlayer.kt:179-188: what leaves the capsule moves into its "…". */
    @Test
    fun narrowCapsulesMoveControlsIntoTheMenu() {
        assertEquals(ForkCapsuleLayout(transportInMenu = false, secondaryInMenu = false, showArtwork = true), ForkCapsuleLayout.at(760f))
        assertEquals(ForkCapsuleLayout(transportInMenu = false, secondaryInMenu = false, showArtwork = true), ForkCapsuleLayout.at(640f))
        assertEquals(ForkCapsuleLayout(transportInMenu = true, secondaryInMenu = false, showArtwork = true), ForkCapsuleLayout.at(639f))
        assertEquals(ForkCapsuleLayout(transportInMenu = true, secondaryInMenu = true, showArtwork = true), ForkCapsuleLayout.at(449f))
        assertEquals(ForkCapsuleLayout(transportInMenu = true, secondaryInMenu = true, showArtwork = false), ForkCapsuleLayout.at(379f))
    }

    @Test
    fun theMenuCarriesRowsOnlyWhenSomethingWasDropped() {
        fun actions(layout: ForkCapsuleLayout) = ForkCapsuleMenuActions(
            enabled = true, transportInMenu = layout.transportInMenu, secondaryInMenu = layout.secondaryInMenu,
            shuffle = false, repeatOn = false, repeatOne = false, repeatLabel = "Off",
            onShuffleToggle = {}, onRepeatClick = {}, onOpenPip = {}, pipOpen = false, onOpenDetails = {}, detailsOpen = false,
        )
        assertFalse(actions(ForkCapsuleLayout.at(700f)).hasOverflow)
        assertTrue(actions(ForkCapsuleLayout.at(600f)).hasOverflow)
        assertTrue(actions(ForkCapsuleLayout.at(400f)).hasOverflow)
    }

    /** The capsule's star and the Details heart share one rule. */
    @Test
    fun localAndNavidromeSongsCanBeLikedWithoutAnAccount() {
        val youtube = Song(videoId = "abc", title = "t", artist = "a", thumbnailUrl = "")
        assertFalse(forkCanLike(youtube, youtubeSignedIn = false))
        assertTrue(forkCanLike(youtube, youtubeSignedIn = true))
        assertTrue(forkCanLike(youtube.copy(localUri = "file:///x.flac"), youtubeSignedIn = false))
        assertTrue(forkCanLike(youtube.copy(videoId = NAVIDROME_ID_PREFIX + "42"), youtubeSignedIn = false))
    }
}
