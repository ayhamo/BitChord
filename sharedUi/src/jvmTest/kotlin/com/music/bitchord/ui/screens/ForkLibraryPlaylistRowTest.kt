package com.music.bitchord.ui.screens

import androidx.compose.ui.unit.dp
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.ui.components.SHELF_CARD_WIDTH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from Desktop Revived v1.10.1's `LibraryShelfCardWidthTest` (9c8df53c). */
class ForkLibraryPlaylistRowTest {
    private val playlists = YtMusicRepository.PLAYLISTS_SHELF

    @Test
    fun `only the PC's YouTube playlist row is compact`() {
        assertEquals(112.dp, ForkLibraryPlaylistRow.cardWidth(playlists, pc = true))
    }

    @Test
    fun `the phone and the other rows keep their widths`() {
        assertEquals(SHELF_CARD_WIDTH, ForkLibraryPlaylistRow.cardWidth(playlists, pc = false))
        assertEquals(SHELF_CARD_WIDTH, ForkLibraryPlaylistRow.cardWidth("Albums", pc = true))
        assertEquals(SHELF_CARD_WIDTH, ForkLibraryPlaylistRow.cardWidth("Navidrome playlists", pc = true))
    }

    @Test
    fun `Show all once the creation tiles and playlists pass four`() {
        assertFalse(ForkLibraryPlaylistRow.showsAll(0))
        assertFalse(ForkLibraryPlaylistRow.showsAll(3))
        assertTrue(ForkLibraryPlaylistRow.showsAll(4))
    }
}
