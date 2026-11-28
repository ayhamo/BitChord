package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.EntityType
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.SearchHistoryEntity
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.toSong
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.components.ForkScrollbarBox
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.contextClick
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.screens.ExploreScreen
import com.music.bitchord.ui.screens.LocalForkExploreHeader
import com.music.bitchord.ui.screens.LocalForkExploreSectionHeadings
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

/**
 * What the PC's Search page needs to draw Explore under its empty field: `DesktopApp`'s own Explore
 * state, list and handlers, handed over in one argument so the call site gains one line.
 */
internal class ForkSearchLanding(
    val state: UiState<List<MoodGenreSection>>,
    val listState: LazyListState,
    val onCategoryClick: (MoodGenre) -> Unit,
    val onRetry: () -> Unit,
)

/**
 * Fork: the Search page's landing, from BitChord Desktop Revived v1.10.1 (`SearchScreen`'s
 * `showLanding` branch with `landingContent = ExploreScreen(showSectionHeadings = true)`, and the
 * suggestion surface over it; its `DesktopApp.kt` wires it while nothing is committed). Search took
 * Explore's place in the sidebar, so Explore's mood grid lives here, under the field:
 *
 * - The grid, with a heading per section (Revived's titleLarge bold, 14 / 10 dp).
 * - While typing, the suggestions float over the grid in the search glass (14 dp corners, at most
 *   540 x 420 dp, 8 dp under the field): up to three completions, a divider, then up to five
 *   typeahead rows. Only when there is something beyond the typed text, as Revived's.
 * - A press on the grid dismisses the panel without being swallowed, so the same click still opens
 *   a mood (Revived's `onLandingOutsidePress`); the next keystroke brings it back.
 * - Ours adds the recent searches above the grid as a sideways shelf: Revived's landing hides them,
 *   which left the history reachable only by typing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForkSearchLandingPane(
    landing: ForkSearchLanding,
    query: String,
    onQueryChange: (String) -> Unit,
    currentSong: Song?,
    isPlaying: Boolean,
    history: List<SearchHistoryEntity>,
    suggestions: List<String>,
    typeaheadResults: List<SearchResult>,
    onSuggestionClick: (String) -> Unit,
    onTopResultPlay: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit,
    onTypeaheadLongPress: ((Song) -> Unit)?,
    onHistoryClick: (SearchHistoryEntity) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onHistoryClear: () -> Unit,
    onSongLongPress: (Song) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier,
) {
    val reduceBlur by DesktopAppearanceSettings.reduceDynamicBlur.collectAsState()
    val haze = remember { HazeState() }
    // Dismissed by a press on the grid; any edit to the field shows the panel again.
    var dismissedFor by remember { mutableStateOf<String?>(null) }
    val dismissed = dismissedFor == query
    val suggesting = suggestions.isNotEmpty() && !dismissed
    val showTypeahead = suggesting && typeaheadResults.isNotEmpty()
    val recents: LazyListScope.() -> Unit = {
        if (history.isNotEmpty()) forkRecentSearches(history, currentSong, isPlaying, onHistoryClick, onHistoryRemove, onHistoryClear, onSongLongPress)
    }
    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .matchParentSize()
                .hazeSource(haze)
                // Observe, don't consume: the first press may also open a mood card or scroll.
                .pointerInput(query) { // keyed: the press dismisses the panel for the text typed now
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        dismissedFor = query
                    }
                },
        ) {
            CompositionLocalProvider(
                LocalForkExploreSectionHeadings provides true,
                LocalForkExploreHeader provides recents,
            ) {
                ForkScrollbarBox(landing.listState, Modifier.fillMaxSize().forkScrollFade(landing.listState), contentPadding) {
                    ExploreScreen(
                        state = landing.state,
                        listState = landing.listState,
                        onCategoryClick = landing.onCategoryClick,
                        onRetry = landing.onRetry,
                        refreshing = false,
                        onRefresh = landing.onRetry,
                        pullState = rememberPullToRefreshState(),
                        contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                        modifier = Modifier.fillMaxSize(),
                        showTitle = false,
                    )
                }
            }
        }
        if (suggesting && query.isNotBlank() && (suggestions.size > 1 || showTypeahead)) {
            Box(Modifier.fillMaxWidth().zIndex(1f), contentAlignment = Alignment.TopCenter) {
                val scroll = rememberScrollState()
                val shape = RoundedCornerShape(14.dp)
                Column(
                    Modifier
                        .widthIn(max = 540.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(top = 8.dp)
                        .forkSearchGlass(haze = haze, shape = shape, reduceBlur = reduceBlur)
                        // The whole panel is a hit target, so a gap between rows cannot click a card behind it.
                        .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }
                        .heightIn(max = 420.dp)
                        .verticalScroll(scroll)
                        .padding(vertical = 6.dp),
                ) {
                    // The first is the typed text itself, already in the field.
                    suggestions.drop(1).take(3).forEach { term ->
                        ForkLandingSuggestionRow(term, onFill = { onQueryChange(term) }, onClick = { dismissedFor = query; onSuggestionClick(term) })
                    }
                    if (showTypeahead) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = PAGE_GUTTER),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        )
                        typeaheadResults.take(5).forEach { result ->
                            when (result) {
                                is SearchResult.Track -> ForkLandingSongRow(result.song, currentSong, isPlaying, { dismissedFor = query; onTopResultPlay(result.song) }, onTypeaheadLongPress)
                                is SearchResult.TopTrack -> ForkLandingSongRow(result.song, currentSong, isPlaying, { dismissedFor = query; onTopResultPlay(result.song) }, onTypeaheadLongPress)
                                is SearchResult.Browse -> ForkLandingBrowseRow(result.item) { dismissedFor = query; onBrowseClick(result.item) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Revived's `SuggestionRow`: search the completion, or ↖ to put it in the field and keep typing. */
@Composable
private fun ForkLandingSuggestionRow(term: String, onFill: () -> Unit, onClick: () -> Unit) {
    val hover = rememberForkRowHover()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .forkRowHoverFill(hover, corner = 8.dp)
            .clickable(interactionSource = hover.interaction, indication = null, onClick = onClick)
            .padding(start = PAGE_GUTTER - 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(BitChordIcons.Search, contentDescription = null, tint = DesktopSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(14.dp))
        Text(term, style = MaterialTheme.typography.titleMedium, color = DesktopForeground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconButton(onClick = onFill, modifier = Modifier.size(36.dp)) {
            Icon(DesktopIcons.Navigation.NorthWest, contentDescription = "Edit \"$term\"", tint = DesktopSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

/** A typeahead song: plays on click; right-click or hold opens the song menu. */
@Composable
private fun ForkLandingSongRow(song: Song, currentSong: Song?, isPlaying: Boolean, onClick: () -> Unit, onMenu: ((Song) -> Unit)?) {
    val hover = rememberForkRowHover()
    val current = currentSong != null && song.videoId == currentSong.videoId
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .forkRowHoverFill(hover, corner = 8.dp)
            .clickable(interactionSource = hover.interaction, indication = null, onClick = onClick)
            .contextClick(onMenu?.let { { it(song) } })
            .padding(start = PAGE_GUTTER - 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForkRowArtwork(song.thumbnailUrl, Modifier.size(44.dp).clip(RoundedCornerShape(7.dp)), hovered = hover.hovered)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleSmall, color = if (current && isPlaying) DesktopAccent else DesktopForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, style = MaterialTheme.typography.bodySmall, color = DesktopSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A typeahead album, artist or playlist: opens its page. */
@Composable
private fun ForkLandingBrowseRow(item: BrowseItem, onClick: () -> Unit) {
    val hover = rememberForkRowHover()
    val shape = if (item.type == BrowseType.ARTIST) CircleShape else RoundedCornerShape(7.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .forkRowHoverFill(hover, corner = 8.dp)
            .clickable(interactionSource = hover.interaction, indication = null, onClick = onClick)
            .padding(start = PAGE_GUTTER - 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForkRowArtwork(item.thumbnailUrl, Modifier.size(44.dp).clip(shape), hovered = hover.hovered, play = false)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, color = DesktopForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                item.subtitle.ifBlank { item.type.name.lowercase().replaceFirstChar { it.uppercase() } },
                style = MaterialTheme.typography.bodySmall,
                color = DesktopSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The recent searches at the head of the landing: a heading with Clear, then a sideways shelf of
 * cards. A card opens or plays what was found, × forgets it, and a right-click on a song opens its
 * menu, the actions the shared page's recent rows have.
 */
private fun LazyListScope.forkRecentSearches(
    history: List<SearchHistoryEntity>,
    currentSong: Song?,
    isPlaying: Boolean,
    onClick: (SearchHistoryEntity) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onSongMenu: (Song) -> Unit,
) {
    item(key = "fork:recent:header") {
        Row(
            Modifier.fillMaxWidth().padding(start = PAGE_GUTTER, end = PAGE_GUTTER - 8.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Recent searches",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            Text(
                DesktopStrings["clear", "Clear"],
                style = MaterialTheme.typography.labelLarge,
                color = DesktopSecondary,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClear).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
    item(key = "fork:recent:shelf") {
        LazyRow(contentPadding = PaddingValues(start = PAGE_GUTTER - 8.dp, end = PAGE_GUTTER - 8.dp, bottom = 8.dp)) {
            items(history, key = { "fork:recent:${it.id}" }) { entity ->
                ForkRecentSearchCard(
                    entity = entity,
                    playing = isPlaying && entity.entityType == EntityType.TRACK && entity.id == currentSong?.videoId,
                    onClick = { onClick(entity) },
                    onRemove = { onRemove(entity.id) },
                    onMenu = entity.toSong()?.let { song -> { onSongMenu(song) } },
                )
            }
        }
    }
}

@Composable
private fun ForkRecentSearchCard(
    entity: SearchHistoryEntity,
    playing: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onMenu: (() -> Unit)?,
) {
    val hover = rememberForkRowHover()
    val shape = if (entity.entityType == EntityType.ARTIST) CircleShape else RoundedCornerShape(7.dp)
    Row(
        Modifier
            .width(236.dp)
            .forkRowHoverFill(hover, corner = 10.dp)
            .clickable(interactionSource = hover.interaction, indication = null, onClick = onClick)
            .contextClick(onMenu)
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ForkRowArtwork(entity.artworkUrl, Modifier.size(48.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), hovered = hover.hovered, play = entity.entityType == EntityType.TRACK)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(entity.title, style = MaterialTheme.typography.titleSmall, color = if (playing) DesktopAccent else DesktopForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                entity.subtitle.ifBlank { entity.entityType.name.lowercase().replaceFirstChar { it.uppercase() } },
                style = MaterialTheme.typography.bodySmall,
                color = DesktopSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(30.dp)) {
            Icon(DesktopIcons.Actions.Close, contentDescription = "Remove ${entity.title}", tint = DesktopSecondary, modifier = Modifier.size(14.dp))
        }
    }
}
