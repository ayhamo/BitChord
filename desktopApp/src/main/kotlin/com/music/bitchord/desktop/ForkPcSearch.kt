package com.music.bitchord.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.playingRowMatcher
import com.music.bitchord.ui.components.MessageState
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.SongRow
import com.music.bitchord.ui.components.longPressMenuClickable
import com.music.bitchord.ui.components.songListSkeleton
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.screens.SearchScreen
import kotlinx.coroutines.launch

/** Revived's Top result card's red Play (its `PlayingAccent`). */
private val FORK_SEARCH_PLAY_RED = Color(0xFFFA2D48)

/**
 * Fork: the PC's Search page in Desktop Revived 1.10.1's look (`SearchScreen` + `DesktopSearchSession`
 * there), swapped in for the shared [SearchScreen] at `DesktopApp`'s one call site; the phone keeps
 * upstream's page. The parameters are the shared screen's, by the same names, so the call site
 * changes by one word.
 *
 * Drawn here: the centred glass pill field at the head of the page (Revived has the search box on the
 * page, not only in the sidebar), its separate filter pills, and the results — on All a Top result
 * card beside the first four songs, then the artists, albums and playlists as sideways shelves of
 * cards; on Artists / Albums / Playlists a grid of the same cards; on Songs / Videos / Library rows.
 * While the field is mid-edit, or before anything is searched, the shared screen still draws the
 * suggestions, the typeahead and the recent searches under the pill: those keep upstream's
 * behaviour (keyboard, history removal) and only the results needed Revived's layout.
 * With a [landing] (DesktopApp passes one), the empty and mid-edit states are instead Revived's
 * Explore landing: the mood grid under the field, the suggestions floating over it, and the recent
 * searches above the grid (ForkPcSearchLanding.kt).
 */
@Composable
internal fun ForkPcSearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    filter: SearchFilter,
    currentSong: Song?,
    isPlaying: Boolean,
    onFilterChange: (SearchFilter) -> Unit,
    results: UiState<List<SearchResult>>?,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    listState: LazyListState,
    scrollResetTrigger: Int,
    focusRequested: Boolean,
    onFocusHandled: () -> Unit,
    onSongClick: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
    onTopResultPlay: (Song) -> Unit,
    onTopResultPlaylist: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit,
    history: List<SearchHistoryEntity>,
    suggestions: List<String>,
    typeaheadResults: List<SearchResult>,
    onSubmit: () -> Unit,
    onSuggestionClick: (String) -> Unit,
    onHistoryClick: (SearchHistoryEntity) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onHistoryClear: () -> Unit,
    onTypeaheadLongPress: ((Song) -> Unit)? = null,
    contentPadding: PaddingValues,
    topPadding: Dp,
    showField: Boolean = true,
    /** Explore's grid under the empty field (ForkPcSearchLanding.kt); null keeps the shared page there. */
    landing: ForkSearchLanding? = null,
) {
    Column(Modifier.fillMaxSize().padding(top = topPadding)) {
        ForkSearchPill(query, onQueryChange, onSubmit)
        val showResults = results != null && suggestions.isEmpty()
        if (!showResults && landing != null) {
            ForkSearchLandingPane(
                landing = landing, query = query, onQueryChange = onQueryChange, currentSong = currentSong, isPlaying = isPlaying,
                history = history, suggestions = suggestions, typeaheadResults = typeaheadResults,
                onSuggestionClick = onSuggestionClick, onTopResultPlay = onTopResultPlay, onBrowseClick = onBrowseClick,
                onTypeaheadLongPress = onTypeaheadLongPress, onHistoryClick = onHistoryClick, onHistoryRemove = onHistoryRemove,
                onHistoryClear = onHistoryClear, onSongLongPress = onSongLongPress, contentPadding = contentPadding,
                modifier = Modifier.weight(1f),
            )
            return@Column
        }
        if (!showResults) {
            SearchScreen(
                query = query, onQueryChange = onQueryChange, filter = filter, currentSong = currentSong,
                isPlaying = isPlaying, onFilterChange = onFilterChange, results = results, loadingMore = loadingMore,
                onLoadMore = onLoadMore, listState = listState, scrollResetTrigger = scrollResetTrigger,
                focusRequested = focusRequested, onFocusHandled = onFocusHandled, onSongClick = onSongClick,
                onSongLongPress = onSongLongPress, onSongSwipe = onSongSwipe, onTopResultPlay = onTopResultPlay,
                onTopResultPlaylist = onTopResultPlaylist, onBrowseClick = onBrowseClick, history = history,
                suggestions = suggestions, typeaheadResults = typeaheadResults, onSubmit = onSubmit,
                onSuggestionClick = onSuggestionClick, onHistoryClick = onHistoryClick,
                onHistoryRemove = onHistoryRemove, onHistoryClear = onHistoryClear,
                onTypeaheadLongPress = onTypeaheadLongPress, contentPadding = contentPadding, topPadding = 0.dp,
                showField = false, modifier = Modifier.weight(1f),
            )
            return@Column
        }
        ForkSearchFilterPills(filter, onFilterChange)
        // As the shared page: a new request starts at the top, and the end of the list asks for more.
        androidx.compose.runtime.LaunchedEffect(scrollResetTrigger) { if (scrollResetTrigger > 0) listState.scrollToItem(0) }
        androidx.compose.runtime.LaunchedEffect(listState, results, loadingMore) {
            if (results !is UiState.Success) return@LaunchedEffect
            androidx.compose.runtime.snapshotFlow {
                val layout = listState.layoutInfo
                (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
            }.collect { (last, total) -> if (!loadingMore && total > 0 && last >= total - 4) onLoadMore() }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val width = maxWidth
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
            ) {
                when (results) {
                    is UiState.Loading -> songListSkeleton(circular = filter == SearchFilter.ARTISTS)
                    is UiState.Error -> item { MessageState(results.message) }
                    is UiState.Success -> {
                        val rows = results.data
                        val tracks = rows.mapNotNull { (it as? SearchResult.Track)?.song ?: (it as? SearchResult.TopTrack)?.song }
                        val isCurrent = playingRowMatcher(tracks, currentSong)
                        val browse = rows.mapNotNull { (it as? SearchResult.Browse)?.item }
                        val playTrack: (Song) -> Unit = { song -> onSongClick(tracks, tracks.indexOf(song).coerceAtLeast(0)) }
                        when (filter) {
                            SearchFilter.ALL -> {
                                val top = rows.filterIsInstance<SearchResult.TopTrack>().firstOrNull()?.song
                                val songs = rows.filterIsInstance<SearchResult.Track>().map { it.song }.take(4)
                                if (top != null || songs.isNotEmpty()) item(key = "fork-search-featured") {
                                    ForkSearchFeatured(top, songs, width, isCurrent, isPlaying, playTrack, onTopResultPlay, onTopResultPlaylist, onSongLongPress, onSongSwipe)
                                }
                                // Revived's order: artists, then albums, then playlists, each its own shelf.
                                listOf(
                                    BrowseType.ARTIST to "Artists",
                                    BrowseType.ALBUM to "Albums",
                                    BrowseType.PLAYLIST to "Playlists",
                                    BrowseType.OTHER to "More",
                                ).forEach { (type, title) ->
                                    val shelf = browse.filter { it.type == type }
                                    if (shelf.isNotEmpty()) item(key = "fork-search-shelf:$type") {
                                        ForkSearchBrowseShelf(title, shelf, width, onBrowseClick)
                                    }
                                }
                            }
                            SearchFilter.ALBUMS, SearchFilter.ARTISTS, SearchFilter.PLAYLISTS -> {
                                // Revived's `SearchBrowseGrid`: width / 164 dp columns, 2 to 7.
                                val columns = (((width - PAGE_GUTTER * 2) / 164.dp).toInt()).coerceIn(2, 7)
                                browse.chunked(columns).forEachIndexed { index, line ->
                                    item(key = "fork-search-grid:$index") {
                                        Row(Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER - 8.dp)) {
                                            line.forEach { item -> ForkSearchBrowseCard(item, Modifier.weight(1f), onBrowseClick) }
                                            repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                                if (browse.isEmpty()) item { MessageState("No results") }
                            }
                            else -> {
                                items(tracks, key = { "fork-search-track:${it.videoId}" }) { song ->
                                    SongRow(
                                        song = song,
                                        onClick = { playTrack(song) },
                                        onLongPress = { onSongLongPress(song) },
                                        onSwipeToQueue = { onSongSwipe(song) },
                                        isCurrent = isCurrent(song),
                                        isPlaying = isPlaying && isCurrent(song),
                                        searchPlayingStyle = true,
                                        rowBackground = Color.Transparent, // the page's own Mica / tint shows through, not a band of the theme's black
                                    )
                                }
                                if (tracks.isEmpty()) item { MessageState("No results") }
                            }
                        }
                        if (loadingMore) songListSkeleton(count = 3, keyPrefix = "skeleton:fork-search:more")
                    }
                    null -> Unit
                }
            }
        }
    }
}

/**
 * Revived's page field: a pill 42 dp tall and at most 540 dp wide, centred, on the search glass,
 * with a clear button and Revived's placeholder. It edits the same query as the sidebar's box.
 */
@Composable
private fun ForkSearchPill(query: String, onQueryChange: (String) -> Unit, onSubmit: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(Modifier.fillMaxWidth().padding(start = PAGE_GUTTER, end = PAGE_GUTTER, top = 18.dp, bottom = 14.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 540.dp).fillMaxWidth().height(42.dp)
                .forkSearchGlass(haze = null, shape = shape, reduceBlur = true)
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(BitChordIcons.Search, contentDescription = null, tint = DesktopSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text("Artists, Songs, Lyrics, and More", color = DesktopSecondary, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = DesktopForeground),
                    cursorBrush = SolidColor(DesktopForeground),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }, onDone = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth().forkOnEnter(onSubmit),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(28.dp)) {
                    Icon(DesktopIcons.Actions.Close, contentDescription = DesktopStrings["clear", "Clear"], tint = DesktopSecondary, modifier = Modifier.size(17.dp))
                }
            }
        }
    }
}

/** Enter submits: a desktop BasicTextField does not raise the IME search action on its own. */
private fun Modifier.forkOnEnter(onEnter: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val enter = event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)
    if (enter) onEnter()
    enter
}

/** Revived's `SearchFilterTabs`: separate centred pills, the chosen one inverted. */
@Composable
private fun ForkSearchFilterPills(filter: SearchFilter, onFilterChange: (SearchFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER).padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        SearchFilter.entries.forEach { option ->
            val selected = option == filter
            val shape = RoundedCornerShape(12.dp)
            Text(
                option.label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .clip(shape)
                    .background(if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant, shape)
                    .clickable { onFilterChange(option) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** Revived's `SearchAllFeatured`: from 720 dp the Top result card (31 %) beside the first four songs (69 %, 24 dp apart). */
@Composable
private fun ForkSearchFeatured(
    top: Song?,
    songs: List<Song>,
    width: Dp,
    isCurrent: (Song) -> Boolean,
    isPlaying: Boolean,
    playTrack: (Song) -> Unit,
    onTopResultPlay: (Song) -> Unit,
    onTopResultPlaylist: (Song) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
) {
    val songList: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            if (songs.isNotEmpty()) ForkSearchHeading("Songs", Modifier.padding(horizontal = PAGE_GUTTER))
            songs.forEach { song ->
                SongRow(
                    song = song,
                    onClick = { playTrack(song) },
                    onLongPress = { onSongLongPress(song) },
                    onSwipeToQueue = { onSongSwipe(song) },
                    isCurrent = isCurrent(song),
                    isPlaying = isPlaying && isCurrent(song),
                    searchPlayingStyle = true,
                                        rowBackground = Color.Transparent, // the page's own Mica / tint shows through, not a band of the theme's black
                )
            }
        }
    }
    val card: @Composable (Modifier) -> Unit = { modifier ->
        if (top != null) Column(modifier) {
            ForkSearchHeading("Top result", Modifier)
            ForkTopResultCard(top, { onTopResultPlay(top) }, { onTopResultPlaylist(top) }, { onSongLongPress(top) })
        }
    }
    if (top == null) {
        songList(Modifier.fillMaxWidth())
    } else if (width >= 720.dp) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp - PAGE_GUTTER)) {
            card(Modifier.weight(0.31f).padding(start = PAGE_GUTTER))
            songList(Modifier.weight(0.69f))
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            card(Modifier.padding(horizontal = PAGE_GUTTER))
            Spacer(Modifier.height(12.dp))
            songList(Modifier)
        }
    }
}

@Composable
private fun ForkSearchHeading(text: String, modifier: Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = modifier.padding(top = 14.dp, bottom = 10.dp),
    )
}

/**
 * Revived's `TopResultCard`: 12 dp corners, 14 dp padding, surfaceVariant at 68 % rising to 94 %
 * on hover, 90 dp art with 9 dp corners, titleLarge title, and its actions on the right: add to a
 * playlist, a 44 dp red round Play, and "…" (the song's menu).
 */
@Composable
private fun ForkTopResultCard(song: Song, onPlay: () -> Unit, onPlaylist: () -> Unit, onMore: () -> Unit) {
    val hover = rememberForkRowHover()
    val fill by animateColorAsState(
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (hover.hovered) 0.94f else 0.68f),
        tween(170),
        label = "forkTopResult",
    )
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(fill, shape).hoverable(hover.interaction)
            .longPressMenuClickable(onClick = onPlay, onLongClick = onMore)
            .padding(14.dp),
    ) {
        ForkRowArtwork(song.thumbnailUrl, Modifier.size(90.dp).clip(RoundedCornerShape(9.dp)), hovered = hover.hovered, play = false)
        Spacer(Modifier.height(12.dp))
        Text(song.title, style = MaterialTheme.typography.titleLarge, color = DesktopForeground, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(song.artist, style = MaterialTheme.typography.bodyMedium, color = DesktopSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPlaylist, modifier = Modifier.size(36.dp)) {
                Icon(DesktopIcons.Actions.PlaylistAdd, contentDescription = DesktopStrings["add_to_playlist", "Add to playlist"], tint = DesktopForeground, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(FORK_SEARCH_PLAY_RED).clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(BitChordIcons.Play, contentDescription = DesktopStrings["play", "Play"], tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = onMore, modifier = Modifier.size(36.dp)) {
                Icon(DesktopIcons.Actions.More, contentDescription = DesktopStrings["more", "More"], tint = DesktopForeground, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Revived's `SearchBrowseShelf`: a sideways shelf with ← → in its heading, cards a sixth of the row
 * less its gutters, held to 144–212 dp.
 */
@Composable
private fun ForkSearchBrowseShelf(title: String, items: List<BrowseItem>, width: Dp, onClick: (BrowseItem) -> Unit) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val cardWidth = ((width - PAGE_GUTTER * 2) / 6).coerceIn(144.dp, 212.dp)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER), verticalAlignment = Alignment.CenterVertically) {
            ForkSearchHeading(title, Modifier.weight(1f))
            IconButton(onClick = { scope.launch { state.animateScrollToItem((state.firstVisibleItemIndex - 3).coerceAtLeast(0)) } }, enabled = state.canScrollBackward) {
                Icon(DesktopIcons.Navigation.ChevronLeft, contentDescription = null, tint = if (state.canScrollBackward) DesktopForeground else DesktopSecondary.copy(alpha = 0.4f))
            }
            IconButton(onClick = { scope.launch { state.animateScrollToItem((state.firstVisibleItemIndex + 3).coerceAtMost(items.lastIndex)) } }, enabled = state.canScrollForward) {
                Icon(DesktopIcons.Navigation.ChevronRight, contentDescription = null, tint = if (state.canScrollForward) DesktopForeground else DesktopSecondary.copy(alpha = 0.4f))
            }
        }
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = PAGE_GUTTER - 8.dp)) {
            items(items, key = { it.browseId }) { item -> ForkSearchBrowseCard(item, Modifier.width(cardWidth), onClick) }
        }
    }
}

/** Revived's `SearchBrowseCard`: 8 dp padding, a 10 dp hover fill, 9 dp art corners (round for an artist). */
@Composable
private fun ForkSearchBrowseCard(item: BrowseItem, modifier: Modifier, onClick: (BrowseItem) -> Unit) {
    val hover = rememberForkRowHover()
    val artist = item.type == BrowseType.ARTIST
    val artShape = if (artist) CircleShape else RoundedCornerShape(9.dp)
    Column(
        modifier.forkRowHoverFill(hover).clickable(interactionSource = hover.interaction, indication = null) { onClick(item) }.padding(8.dp),
        horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        ForkRowArtwork(item.thumbnailUrl, Modifier.fillMaxWidth().aspectRatio(1f).clip(artShape), hovered = hover.hovered, play = false)
        Spacer(Modifier.height(8.dp))
        Text(item.title, style = MaterialTheme.typography.titleSmall, color = DesktopForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (artist) "Artist" else item.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = DesktopSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
