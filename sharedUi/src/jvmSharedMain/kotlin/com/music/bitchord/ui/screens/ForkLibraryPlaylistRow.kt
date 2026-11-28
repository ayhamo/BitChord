package com.music.bitchord.ui.screens

import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.import_spotify
import com.music.bitchord.sharedui.resources.import_spotify_subtitle
import com.music.bitchord.sharedui.resources.new_playlist
import com.music.bitchord.sharedui.resources.saved_to_youtube_music
import com.music.bitchord.sharedui.resources.spotify_logo
import com.music.bitchord.ui.components.LIBRARY_GRID_SPACING
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.SHELF_CARD_WIDTH
import com.music.bitchord.ui.components.ShelfRow
import com.music.bitchord.ui.icons.BitChordIcons
import org.jetbrains.compose.resources.stringResource

/**
 * Fork: the Library's YouTube playlist row as Desktop Revived v1.10.1 draws it on the PC
 * (`LibraryScreen.kt` `LibraryGridShelf` / `PlaylistShelf`, commits 54d9ac49 "scroll complete
 * playlist shelf with four-card viewport", 686051b1 "scope four-card carousel to desktop" and
 * 9c8df53c "compact Library covers"):
 *
 * - the cards are [PC_CARD_WIDTH] (112 dp), not the 150 dp every other shelf keeps, and stay that
 *   size however wide the window is (9c8df53c dropped the earlier fluid four-across sizing because
 *   widening the window enlarged the artwork);
 * - New playlist and Import Spotify lead the row (upstream moves them to its end once the account
 *   has a playlist);
 * - the row holds every playlist and scrolls sideways like Home's shelves, instead of stopping at
 *   the window's worth of cards; "Show all" still opens the grid, offered once there is more than
 *   [PC_PREVIEW_CARDS] (the creation tiles counting as one, as Revived counts them).
 *
 * Only YouTube's own playlist shelf, and only on the PC ([com.music.bitchord.ui.components.LocalForkPcLook]):
 * the phone keeps upstream's row, and so do the other Library rows, the Navidrome ones included
 * (they are drawn by `LibraryGridShelf` straight from [ForkLibraryPlaylistsRow], never through
 * `PlaylistShelf`).
 */
internal object ForkLibraryPlaylistRow {

    /** Revived's `LIBRARY_DESKTOP_PLAYLIST_CARD_WIDTH`. */
    val PC_CARD_WIDTH: Dp = 112.dp

    /** Revived's `LIBRARY_PLAYLIST_VISIBLE_CARDS`: past this many, the heading offers Show all. */
    const val PC_PREVIEW_CARDS = 4

    /** Revived's `libraryShelfCardWidth`: compact only for the PC's YouTube playlist row. */
    fun cardWidth(shelfTitle: String, pc: Boolean): Dp =
        if (pc && shelfTitle == YtMusicRepository.PLAYLISTS_SHELF) PC_CARD_WIDTH else SHELF_CARD_WIDTH

    /** Whether the heading offers Show all: [playlists] plus the creation tiles' one slot past [PC_PREVIEW_CARDS]. */
    fun showsAll(playlists: Int): Boolean = playlists + 1 > PC_PREVIEW_CARDS
}

/** The PC's playlist row; `PlaylistShelf` hands over to it on the PC. */
@Composable
internal fun ForkPcPlaylistShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    onNewPlaylist: () -> Unit,
    onImportSpotifyPlaylist: (() -> Unit)?,
    onShowAll: () -> Unit,
    pinnedPlaylists: List<String>,
) {
    val cardWidth = ForkLibraryPlaylistRow.cardWidth(shelf.title, pc = true)
    val cardKeys = remember(shelf.items) { shelfCardKeys(shelf.items) }
    Column(Modifier.padding(bottom = 26.dp)) {
        SectionHeader(
            title = forkLibraryShelfTitle(shelf.title),
            subtitle = shelf.subtitle,
            onShowAll = onShowAll.takeIf { ForkLibraryPlaylistRow.showsAll(shelf.items.size) },
        )
        ShelfRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING),
            modifier = Modifier.fillMaxWidth(),
            flingBehavior = ScrollableDefaults.flingBehavior(),
        ) {
            item(key = "leading") {
                Row(horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING)) {
                    NewShelfCard(
                        icon = BitChordIcons.Plus,
                        label = stringResource(Res.string.new_playlist),
                        subtitle = stringResource(Res.string.saved_to_youtube_music),
                        onClick = onNewPlaylist,
                        modifier = Modifier.width(cardWidth),
                    )
                    if (onImportSpotifyPlaylist != null) {
                        NewShelfCard(
                            icon = BitChordIcons.Download,
                            label = stringResource(Res.string.import_spotify),
                            subtitle = stringResource(Res.string.import_spotify_subtitle),
                            onClick = onImportSpotifyPlaylist,
                            logo = Res.drawable.spotify_logo,
                            modifier = Modifier.width(cardWidth),
                        )
                    }
                }
            }
            items(shelf.items.size, key = { cardKeys[it] }) { index ->
                val item = shelf.items[index]
                ShelfCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongPress = { onItemLongPress(item) },
                    modifier = Modifier.width(cardWidth),
                    isPinned = item.browseId != null && item.browseId in pinnedPlaylists,
                )
            }
        }
    }
}
