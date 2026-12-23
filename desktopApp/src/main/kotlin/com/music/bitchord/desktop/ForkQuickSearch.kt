package com.music.bitchord.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.icons.BitChordIcons
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Ctrl+K Quick Search (fork, restyle phase b; ported from BitChord Desktop Revived 1.10.0's
 * `DesktopQuickSearch.kt`, its wiring in Revived's DesktopApp.kt and its QUICK_SEARCH shortcut).
 *
 * A palette over the window: five typeahead results 300 ms after the typing stops, from the same
 * [DesktopSearchClient.searchTypeahead] the Search page's typeahead uses; Enter plays a song or
 * opens an album, artist or playlist the way a Search result does; the footer, or Enter on it, runs
 * the full search. Shift+Enter plays and keeps the palette open.
 *
 * Revived keeps this state in its app composable; ours is this object so that the two hook lines
 * (the frame's key handler and the overlay mount) are all DesktopApp.kt needs. One window, one
 * palette.
 */
internal object ForkQuickSearch {
    val controller = ForkQuickSearchState<SearchResult> { forkQuickSearchEntryKey(it) }
    private val keys = ForkQuickSearchKeys()
    internal val focusRequester = FocusRequester()

    /** Whether the palette is up. */
    var open by mutableStateOf(false)
        private set

    /** The press that opened the palette, whose release must not reach the page either. */
    private val openingKeys = mutableSetOf<Int>()

    /** Set by [ForkQuickSearchOverlay] on every composition: the app's own play and open calls. */
    internal var onSelect: (SearchResult) -> Unit = {}
    internal var onSearchAll: (String) -> Unit = {}

    fun show() {
        if (open) return
        controller.reset()
        open = true
    }

    fun dismiss() {
        if (!open) return
        open = false
        controller.reset()
    }

    fun select(result: SearchResult, keepOpen: Boolean) {
        if (!open || !controller.canPlay(result)) return
        onSelect(result)
        if (!keepOpen) dismiss()
    }

    fun searchAll(term: String) {
        val requested = term.trim()
        if (requested.isBlank() || !open) return
        // Close the palette first, then reuse the regular Search session and its request.
        dismiss()
        onSearchAll(requested)
    }

    /**
     * DesktopFrame's preview key handler calls this before anything else. True means consumed.
     *
     * Ctrl+K (Cmd+K on macOS) opens the palette from anywhere, a text field included. While it is
     * open, Up/Down/Enter/Escape/Tab are its own (Revived's [ForkQuickSearchKeys]: acting on the
     * release, so Escape cannot also close the player behind it), key-downs go on to its field, and
     * key-ups stop here so the page's release shortcuts (F5, Alt+Left, F11) wait until it closes.
     */
    fun onRootKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown && event.type != KeyEventType.KeyUp) return false
        val pressed = event.type == KeyEventType.KeyDown
        val code = event.key.nativeKeyCode
        val ctrl = event.isCtrlPressed || (DesktopPlatform.isMac && event.isMetaPressed)
        val meta = event.isMetaPressed && !DesktopPlatform.isMac
        val alt = event.isAltPressed
        val shift = event.isShiftPressed

        val action = keys.handle(
            keyCode = code,
            pressed = pressed,
            active = open,
            ctrl = ctrl,
            alt = alt,
            shift = shift,
            meta = meta,
        )
        if (action != ForkQuickSearchKeyAction.PASS) {
            when (action) {
                ForkQuickSearchKeyAction.PREVIOUS -> controller.move(-1)
                ForkQuickSearchKeyAction.NEXT -> controller.move(1)
                ForkQuickSearchKeyAction.PLAY -> {
                    if (controller.isSearchAllSelected()) {
                        searchAll(controller.state.value.query)
                    } else {
                        controller.selected()?.let { select(it, keepOpen = false) }
                    }
                }
                ForkQuickSearchKeyAction.PLAY_KEEP_OPEN -> {
                    // Shift+Enter plays a song and stays; it never navigates.
                    controller.selected()?.let {
                        if (it is SearchResult.Track || it is SearchResult.TopTrack) select(it, keepOpen = true)
                    }
                }
                ForkQuickSearchKeyAction.DISMISS -> dismiss()
                ForkQuickSearchKeyAction.FOCUS_QUERY -> runCatching { focusRequester.requestFocus() }
                else -> Unit
            }
            return true
        }
        if (!pressed && openingKeys.remove(code)) return true
        if (open) return !pressed
        if (pressed && code == AwtKeyEvent.VK_K && ctrl && !alt && !shift && !meta) {
            openingKeys += code
            show()
            return true
        }
        return false
    }
}

/**
 * Reserves one slot for a playlist when the typeahead supplies one, even if songs fill the first
 * five; the rest keep YouTube Music's relevance order.
 */
internal fun forkQuickSearchEntries(results: List<SearchResult>): List<SearchResult> {
    val firstPlaylist = results.indexOfFirst {
        it is SearchResult.Browse && it.item.type == BrowseType.PLAYLIST
    }
    val selection = results.take(FORK_QUICK_SEARCH_RESULT_LIMIT).toMutableList()
    if (firstPlaylist >= FORK_QUICK_SEARCH_RESULT_LIMIT && selection.isNotEmpty()) {
        selection[selection.lastIndex] = results[firstPlaylist]
    }
    return selection
}

internal fun forkQuickSearchEntryKey(result: SearchResult): String = when (result) {
    is SearchResult.Track -> "track:" + result.song.videoId
    is SearchResult.TopTrack -> "track:" + result.song.videoId
    is SearchResult.Browse -> "browse:" + result.item.browseId
}

/**
 * The palette, mounted in DesktopFrame's overlay. Always composed, so it keeps [ForkQuickSearch]'s
 * actions current; draws only while the palette is open. [onPlaySong] and [onOpenBrowse] are what
 * a Search result's click does (record it in the search history, then play or open it).
 */
@Composable
internal fun ForkQuickSearchOverlay(
    onPlaySong: (Song) -> Unit,
    onOpenBrowse: (BrowseItem) -> Unit,
    onSearchAll: (String) -> Unit,
) {
    SideEffect {
        ForkQuickSearch.onSelect = { result ->
            when (result) {
                is SearchResult.Track -> onPlaySong(result.song)
                is SearchResult.TopTrack -> onPlaySong(result.song)
                is SearchResult.Browse -> onOpenBrowse(result.item)
            }
        }
        ForkQuickSearch.onSearchAll = onSearchAll
    }
    if (!ForkQuickSearch.open) return
    ForkQuickSearchPanel(
        controller = ForkQuickSearch.controller,
        focusRequester = ForkQuickSearch.focusRequester,
        onSelect = { ForkQuickSearch.select(it, keepOpen = false) },
        onSearchAll = ForkQuickSearch::searchAll,
        onDismiss = ForkQuickSearch::dismiss,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ForkQuickSearchPanel(
    controller: ForkQuickSearchState<SearchResult>,
    focusRequester: FocusRequester,
    onSelect: (SearchResult) -> Unit,
    onSearchAll: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Only its z-order: the palette's own router owns Escape and all editing.
    ForkRegisterFlyout(ForkFlyoutLayer.QUICK_SEARCH, delegateEscape = true)
    val state by controller.state.collectAsState()

    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    LaunchedEffect(state.request) {
        val request = state.request ?: return@LaunchedEffect
        try {
            delay(FORK_QUICK_SEARCH_DEBOUNCE_MS)
            val rows = DesktopSearchClient.searchTypeahead(request.query).getOrThrow()
            currentCoroutineContext().ensureActive()
            controller.complete(request, forkQuickSearchEntries(rows))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            controller.fail(
                request,
                failure.message?.take(180)?.takeIf { it.isNotBlank() }
                    ?: DesktopStrings["fork_qs_failed", "Search failed. Try again."],
            )
        }
    }

    val subtle = ForkTheme.palette.subtleFill
    val edge = ForkTheme.palette.barEdge
    BoxWithConstraints(Modifier.fillMaxSize().semantics { paneTitle = "Quick Search" }) {
        val topInset = (maxHeight * 0.08f).coerceIn(16.dp, 72.dp)
        val availableHeight = (maxHeight - topInset - 16.dp).coerceAtLeast(0.dp)
        ForkFlyoutBackdrop(onDismiss = onDismiss, blockScroll = true)
        ForkFlyoutCard(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset, start = 16.dp, end = 16.dp)
                .widthIn(max = 490.dp).fillMaxWidth().heightIn(max = availableHeight),
            onBackgroundClick = { runCatching { focusRequester.requestFocus() } },
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                val searchShape = RoundedCornerShape(7.dp)
                BasicTextField(
                    value = state.query,
                    onValueChange = controller::edit,
                    singleLine = true,
                    cursorBrush = SolidColor(DesktopAccent),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = DesktopForeground),
                    modifier = Modifier.fillMaxWidth().height(36.dp)
                        .clip(searchShape)
                        .background(subtle)
                        .border(1.dp, edge, searchShape)
                        .focusRequester(focusRequester)
                        .semantics { contentDescription = "Quick Search songs, artists, albums and playlists" },
                    decorationBox = { innerField ->
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(BitChordIcons.Search, contentDescription = null, tint = DesktopSecondary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.weight(1f)) {
                                if (state.query.isEmpty()) Text(
                                    DesktopStrings["fork_qs_placeholder", "What do you want to play?"],
                                    color = DesktopSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                innerField()
                            }
                        }
                    },
                )
                if (state.query.isNotBlank()) {
                    if (state.loading) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = DesktopAccent, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(DesktopStrings["d_searching", "Searching…"], color = DesktopSecondary)
                        }
                    } else {
                        state.error?.let { error ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(error, Modifier.weight(1f), color = DesktopSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                if (state.items.isEmpty()) Text(
                                    DesktopStrings["retry", "Retry"],
                                    color = DesktopAccent,
                                    modifier = Modifier.padding(start = 12.dp).focusProperties { canFocus = false }
                                        .clickable(onClick = controller::retry).padding(8.dp),
                                )
                            }
                        }
                        if (state.items.isEmpty() && state.error == null) {
                            Text(
                                DesktopStrings["fork_qs_no_results", "No results found"],
                                Modifier.padding(horizontal = 9.dp, vertical = 10.dp),
                                color = DesktopSecondary,
                            )
                        }
                        // At most five rows: a plain column, no scrolling list (Revived's LazyColumn
                        // with its top fade never scrolls at five rows either).
                        state.items.forEachIndexed { index, item ->
                            androidx.compose.runtime.key(forkQuickSearchEntryKey(item)) {
                                ForkQuickSearchRow(
                                    item = item,
                                    active = state.selectedIndex == index,
                                    onHover = { controller.hover(index) },
                                    onSelect = { if (controller.canPlay(item)) onSelect(item) },
                                )
                            }
                        }
                    }
                    // Always there, also when the lookup fails. Keyboard selection ends on it.
                    val footerSelected = !state.loading && state.selectedIndex == state.items.size
                    val footerBackground by animateColorAsState(
                        targetValue = if (footerSelected) DesktopForeground.copy(alpha = 0.09f) else subtle,
                        animationSpec = tween(durationMillis = 170),
                        label = "fork-quick-search-footer",
                    )
                    val term = state.query.trim()
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                            .background(footerBackground)
                            .semantics { selected = footerSelected; contentDescription = "Search all results for $term" }
                            .focusProperties { canFocus = false }
                            .onPointerEvent(PointerEventType.Move) { controller.hoverSearchAll() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSearchAll(term) },
                            )
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(BitChordIcons.Search, contentDescription = null, tint = DesktopSecondary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(9.dp))
                        Text(
                            DesktopStrings["fork_qs_search_all", "Search"] + " \"$term\"",
                            color = DesktopForeground,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("↗", color = DesktopSecondary, fontSize = 16.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ForkQuickSearchRow(item: SearchResult, active: Boolean, onHover: () -> Unit, onSelect: () -> Unit) {
    val song = when (item) {
        is SearchResult.TopTrack -> item.song
        is SearchResult.Track -> item.song
        is SearchResult.Browse -> null
    }
    val browse = (item as? SearchResult.Browse)?.item
    val activeBackground by animateColorAsState(
        targetValue = if (active) DesktopForeground.copy(alpha = 0.09f) else Color.Transparent,
        animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing),
        label = "fork-quick-search-row",
    )
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp))
            .background(activeBackground, RoundedCornerShape(5.dp))
            .semantics { selected = active }
            .focusProperties { canFocus = false }
            // Move rather than Enter: a keyboard scroll that slides a row under a still pointer must
            // not take the selection.
            .onPointerEvent(PointerEventType.Move) { onHover() }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onSelect,
            )
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val artShape = if (browse?.type == BrowseType.ARTIST) CircleShape else RoundedCornerShape(5.dp)
        // Revived's ArtworkHoverMode (DARKEN_AND_PLAY for songs, DARKEN_ONLY otherwise), which our
        // DesktopArtwork does not have: drawn over it here.
        Box(Modifier.size(36.dp).clip(artShape), contentAlignment = Alignment.Center) {
            DesktopArtwork(song?.thumbnailUrl ?: browse?.thumbnailUrl, Modifier.fillMaxSize(), px = ROW_ART_PX)
            if (active) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
                if (song != null) Icon(BitChordIcons.Play, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song?.title ?: browse?.title.orEmpty(),
                color = DesktopForeground,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                song?.artist ?: browse?.subtitle.orEmpty(),
                color = DesktopSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            when (browse?.type) {
                BrowseType.ARTIST -> DesktopStrings["artist", "Artist"]
                BrowseType.ALBUM -> DesktopStrings["album", "Album"]
                BrowseType.PLAYLIST -> DesktopStrings["playlist", "Playlist"]
                BrowseType.OTHER -> DesktopStrings["fork_qs_other", "Other"]
                null -> DesktopStrings["song", "Song"]
            },
            color = DesktopSecondary,
            fontSize = 11.sp,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
