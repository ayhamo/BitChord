package com.music.bitchord.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.UiState
import com.music.bitchord.ui.components.ForkScrollbarBox
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.contextClick
import com.music.bitchord.ui.components.forkPcPageTitle
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.screens.CompactTrackRow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Fork: the PC's "New" page, ported from BitChord Desktop Revived v1.10.1 (`DesktopNewPage.kt`, and
 * `loadNew()` / `DesktopDestination.NEW` in its `DesktopApp.kt`). YouTube Music's own New tab drawn
 * in the desktop theme from the shelf data we already parse, not the web page: new releases as
 * large square cards, the trending chart as a compact multi-column list, music videos at 16:9.
 *
 * The feed is `FEmusic_explore`, as Revived's: it is the country-aware one, so its Trending shelf
 * links to YouTube Music's regional chart playlist rather than a guessed one. Podcast and episode
 * shelves are left out, as there.
 *
 * Kept in this object rather than in `DesktopApp`'s state so the page costs that file one line: the
 * feed loads on the first visit (or after a failure) and stays until Try again, as Revived's.
 */
internal object ForkNewFeed {
    val state = MutableStateFlow<UiState<List<HomeShelf>>>(UiState.Loading)
    val listState = LazyListState()

    /** Whether YouTube was on when [state] was made; null before the first load and after [evict]. */
    @Volatile
    var loadedWith: Boolean? = null
        private set

    /**
     * Whether the page must load (again): on its first visit, after a failure, on Try again, and when
     * YouTube was switched on or off since the feed was made. That last one is the 2026-11-28 audit's:
     * keyed on the switch, the effect ran, but a Success feed was kept, so YouTube's shelves stayed
     * after YouTube was disabled.
     */
    internal fun needsLoad(reloads: Int, state: UiState<*>, loadedWith: Boolean?, youtubeEnabled: Boolean): Boolean =
        reloads > 0 || state !is UiState.Success || loadedWith != youtubeEnabled

    /** What the page draws: never a feed made under the other YouTube switch, even for the frame before the reload. */
    internal fun shown(state: UiState<List<HomeShelf>>, loadedWith: Boolean?, youtubeEnabled: Boolean): UiState<List<HomeShelf>> =
        if (state is UiState.Success && loadedWith != youtubeEnabled) UiState.Loading else state

    /** Dropped under memory pressure (ForkPageMemoryWatch); the next visit loads it again. */
    fun evict() {
        loadedWith = null
        state.value = UiState.Loading
    }

    suspend fun load(youtubeEnabled: Boolean) {
        loadedWith = youtubeEnabled
        if (!youtubeEnabled) {
            state.value = UiState.Error("YouTube Music is disabled")
            return
        }
        state.value = UiState.Loading
        DesktopSearchClient.homeSupplement("FEmusic_explore").fold(
            onSuccess = { feed ->
                val shelves = feed.filter { shelf ->
                    shelf.items.isNotEmpty() &&
                        !shelf.title.contains("episode", ignoreCase = true) &&
                        !shelf.title.contains("podcast", ignoreCase = true)
                }
                state.value = if (shelves.isNotEmpty()) UiState.Success(shelves) else UiState.Error("Nothing new to show right now")
            },
            onFailure = { state.value = UiState.Error(it.message ?: "Could not load new music") },
        )
    }
}

/**
 * The page with its loading, as `DesktopApp` calls it. A shelf's chevron opens its "See all" in
 * the Home's grid page ([onOpenMore]); the Trending chart is a playlist, so it opens as one.
 * Holding a song card opens the song menu ([onSongMenu]); an album or playlist card the card menu
 * Home's cards have.
 */
@Composable
internal fun ForkNewPageHost(
    youtubeEnabled: Boolean,
    contentPadding: PaddingValues,
    onItemClick: (ShelfItem, String) -> Unit,
    onSongMenu: (ShelfItem) -> Unit,
    onOpenMore: (HomeShelf) -> Unit,
) {
    val loaded by ForkNewFeed.state.collectAsState()
    val state = ForkNewFeed.shown(loaded, ForkNewFeed.loadedWith, youtubeEnabled)
    var reloads by remember { mutableIntStateOf(0) }
    LaunchedEffect(reloads, youtubeEnabled) {
        if (ForkNewFeed.needsLoad(reloads, ForkNewFeed.state.value, ForkNewFeed.loadedWith, youtubeEnabled)) ForkNewFeed.load(youtubeEnabled)
    }
    ForkCardMenuHost { cardMenu ->
        ForkScrollbarBox(ForkNewFeed.listState, Modifier.fillMaxSize().forkScrollFade(ForkNewFeed.listState), contentPadding) {
            ForkNewPage(
                state = state,
                listState = ForkNewFeed.listState,
                onItemClick = onItemClick,
                onItemLongPress = { item -> if (item.videoId != null) onSongMenu(item) else if (ForkCollectionActions.hasMenu(item)) cardMenu(item) },
                onRetry = { reloads++ },
                onOpenMore = { shelf ->
                    val more = shelf.moreBrowseId
                    if (more != null && more.startsWith("VL")) onItemClick(ShelfItem(shelf.title, "", null, null, more), shelf.title) else onOpenMore(shelf)
                },
                contentPadding = contentPadding,
            )
        }
    }
}

@Composable
private fun ForkNewPage(
    state: UiState<List<HomeShelf>>,
    listState: LazyListState,
    onItemClick: (ShelfItem, String) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    onRetry: () -> Unit,
    onOpenMore: (HomeShelf) -> Unit,
    contentPadding: PaddingValues,
) {
    val shelves = (state as? UiState.Success)?.data.orEmpty().filter { it.items.isNotEmpty() }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
    ) {
        item(key = "new-page-title") {
            Text(
                text = "New",
                modifier = Modifier.padding(start = PAGE_GUTTER, end = PAGE_GUTTER, top = 8.dp, bottom = 8.dp),
                style = forkPcPageTitle(MaterialTheme.typography.displayLarge),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
            )
        }
        when (state) {
            is UiState.Loading -> item(key = "new-loading") {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Finding new music...", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            is UiState.Error -> item(key = "new-error") {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.message, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onRetry) { Text("Try again") }
                }
            }
            is UiState.Success -> if (shelves.isEmpty()) {
                item(key = "new-empty") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Nothing new to show right now.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("Refresh") }
                    }
                }
            } else {
                itemsIndexed(shelves, key = { index, shelf -> "${shelf.title}-$index" }) { _, shelf ->
                    // Revived's rule for which drawing a shelf gets, by its title or its link.
                    when {
                        shelf.title.contains("trending", ignoreCase = true) || shelf.moreBrowseId?.startsWith("VL") == true ->
                            NewTrendingShelf(shelf, onItemClick, onItemLongPress, onOpenMore)
                        shelf.title.contains("video", ignoreCase = true) || shelf.moreBrowseId == "FEmusic_new_releases_videos" ->
                            NewCardShelf(shelf, onItemClick, onItemLongPress, onOpenMore, cardWidth = 260, aspect = 16f / 9f, bottom = 22)
                        else -> NewCardShelf(shelf, onItemClick, onItemLongPress, onOpenMore, cardWidth = 208, aspect = 1f, bottom = 18)
                    }
                }
            }
        }
    }
}

/** Revived's `NewSectionHeader`: the compact titleLarge heading, a chevron when the shelf has more. */
@Composable
private fun NewSectionHeader(shelf: HomeShelf, onOpenMore: (HomeShelf) -> Unit) {
    val hover = rememberForkRowHover()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = PAGE_GUTTER, vertical = 10.dp)
            .then(
                if (shelf.moreBrowseId != null) {
                    Modifier.hoverable(hover.interaction).combinedClickable(interactionSource = hover.interaction, indication = null, onClick = { onOpenMore(shelf) })
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = shelf.title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (shelf.moreBrowseId != null) {
            Icon(
                BitChordIcons.ChevronRight,
                contentDescription = "Open ${shelf.title}",
                tint = if (hover.hovered) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp).size(20.dp),
            )
        }
    }
}

/**
 * Revived's `NewAlbumShelf` (208 dp square cards, 14 dp apart) and `NewVideoShelf` (260 dp at
 * 16:9, 16 dp apart) in one: the same card with the artwork darkening under the pointer.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NewCardShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem, String) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    onOpenMore: (HomeShelf) -> Unit,
    cardWidth: Int,
    aspect: Float,
    bottom: Int,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = bottom.dp)) {
        NewSectionHeader(shelf, onOpenMore)
        LazyRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(if (aspect == 1f) 14.dp else 16.dp),
        ) {
            items(shelf.items, key = { it.browseId ?: it.videoId ?: "${it.title}-${it.subtitle}" }) { item ->
                val hover = rememberForkRowHover()
                Column(
                    Modifier
                        .width(cardWidth.dp)
                        .hoverable(hover.interaction)
                        .combinedClickable(
                            interactionSource = hover.interaction,
                            indication = null,
                            onClick = { onItemClick(item, shelf.title) },
                            onLongClick = { onItemLongPress(item) },
                        )
                        .contextClick { onItemLongPress(item) },
                ) {
                    ForkRowArtwork(
                        item.thumbnailUrl,
                        Modifier.fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(12.dp)),
                        hovered = hover.hovered,
                        play = false,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(item.title, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Revived's `NewTrendingShelf`: the chart split into up to four columns of compact rows, 290 dp each at least. */
@Composable
private fun NewTrendingShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem, String) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    onOpenMore: (HomeShelf) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        NewSectionHeader(shelf, onOpenMore)
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER)) {
            val columnCount = (maxWidth / 290.dp).toInt().coerceIn(1, minOf(4, shelf.items.size))
            val rowsPerColumn = (shelf.items.size + columnCount - 1) / columnCount
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                shelf.items.chunked(rowsPerColumn).forEach { columnItems ->
                    Column(Modifier.weight(1f)) {
                        columnItems.forEach { item ->
                            CompactTrackRow(
                                title = item.title,
                                subtitle = item.subtitle,
                                thumbnailUrl = item.thumbnailUrl,
                                onClick = { onItemClick(item, shelf.title) },
                                onLongPress = { onItemLongPress(item) },
                                isVideo = item.isVideo,
                            )
                        }
                    }
                }
            }
        }
    }
}
