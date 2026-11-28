package com.music.bitchord.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.components.ExplicitBadge
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/*
 * Fork: the PC wide player's lyric details, from Desktop Revived v1.10.1 (Bntagaaa/BitChord-Desktop-Revived,
 * commits 83eb2eaa "reveal landscape lyrics controls on hover within cover bounds", c81bdaac "auto-hide
 * lyrics header", 8bea6e29 "soften landscape viewport edges and start early lines at the top";
 * files LandscapeLyricsFrame.kt, LandscapeLyricEdges.kt, LandscapeMetadataMotion.kt).
 *
 * Only the look is taken. Our lyric engine (ForkLyricsView / ForkLyricsHold / ForkLyricsDrawAhead and
 * the lyrics.md rulebook) still decides which line is sung, when the list scrolls and how far; these
 * pieces only frame it: where the list sits, its faded edges, the footer bar that appears on hover and
 * the title header that shows itself for two seconds after a track change.
 *
 * Everything here is reached only through [LocalForkLyricsChrome], which is provided by the PC's own
 * player layouts (ForkWidePlayerColumns, ForkCenteredPlayerColumns, ForkMusicVideoColumns); upstream's
 * landscape player and the phone never provide it, so for them none of this runs.
 */

/** Revived's LANDSCAPE_CHROME_MOTION_MS: the header's and the footer's show/hide. */
internal const val FORK_LYRICS_CHROME_MS = 200

/** Revived's introductory header: how long title and artist stay up after a track change or opening. */
internal const val FORK_LYRICS_HEADER_INTRO_MS = 2_000L

/**
 * Fork: the song the landscape player is drawing, published by NowPlayingScreen's landscape branch
 * (one hook line) so the PC's own layouts can draw a header and pick the music-video layout without
 * upstream's [LandscapePlayerLayout] growing a song parameter. Written on the PC only ([forkWidePlayer]).
 */
internal object ForkWideTrack {
    val song = mutableStateOf<Song?>(null)
}

/**
 * Called during NowPlayingScreen's composition, before [LandscapePlayerLayout] reads it, so the
 * layout chosen for a music video is right on the first frame (a SideEffect would land a frame late).
 * Nothing read [ForkWideTrack.song] earlier in that composition, so this is not a backwards write.
 */
internal fun forkPublishWideSong(song: Song) {
    if (forkWidePlayer && ForkWideTrack.song.value != song) ForkWideTrack.song.value = song
}

/** Shared between the lyric body (hovered) and the header above it (hovered), as Revived's LandscapeLyricsChrome. */
@Stable
internal class ForkLyricsChrome {
    var bodyActive by mutableStateOf(false)
    var headerHovered by mutableStateOf(false)

    /** The lyric list's least top padding, under the title header ([ForkWideLyricsBody]); 0 with no header. */
    var listTop by mutableStateOf(0.dp)
}

/** The soft edge's height ([forkLyricEdges]), under the header and at the viewport's foot. */
private val FORK_LYRIC_FADE = 28.dp

/** PlayerLyrics' GLOW_ROOM: each lyric row's own inset for its halo, which the list's padding hands back. */
private val FORK_LYRIC_ROW_GLOW = 10.dp

/**
 * LyricsPanel's top padding (upstream's [upstream]) inside the PC's lyric pane: at least [ForkLyricsChrome.listTop],
 * so the first lines start under the title header and its faded edge rather than behind them. The header covered
 * them since the half-viewport opening padding was dropped there (Revived 8bea6e29; audit 2026-11-28 area 3 #9).
 * The padding is the header's full height whether it is up or not, so the header showing on hover never moves the
 * lines; later lines are centred by the lyric engine as before, which the top padding does not reach.
 */
@Composable
@ReadOnlyComposable
internal fun forkLyricListTop(upstream: Dp): Dp {
    val top = LocalForkLyricsChrome.current?.listTop ?: return upstream
    return if (top > upstream) top else upstream
}

/**
 * The keys that move keyboard focus or the list (Tab, the arrows, Page Up / Down): only these show the lyric frame's
 * footer and header for keyboard use. Any key did, so a media key or a shortcut pressed with focus inside the frame
 * pinned them open until focus left it (audit 2026-11-28 area 3 #8).
 */
internal fun forkLyricsNavKey(key: Key): Boolean = key == Key.Tab || key == Key.DirectionUp || key == Key.DirectionDown ||
    key == Key.DirectionLeft || key == Key.DirectionRight || key == Key.PageUp || key == Key.PageDown

private fun forkLyricsNavKey(e: KeyEvent): Boolean = e.type == KeyEventType.KeyDown && forkLyricsNavKey(e.key)

/**
 * Non-null only inside the PC's own player layouts. Upstream's LandscapeLyricsPane hands over to
 * [ForkLandscapeLyricsPane] when it is set, and LyricsPanel then leaves its own fades and its
 * half-viewport opening padding to this frame (Revived's `landscapeViewport`).
 */
internal val LocalForkLyricsChrome = compositionLocalOf<ForkLyricsChrome?> { null }

/**
 * Whether the one-line lyric over the scrubber is shown, when a fork layout says so; null leaves it as
 * upstream draws it. The Centered layout hides it while the lyrics are open beside it (Revived's
 * CenteredLandscapePlayer: `visible = lyricStrip != null && pane != PlayerPane.Lyrics`).
 */
internal val LocalForkLyricStripShown = compositionLocalOf<Boolean?> { null }

/** Upstream's `lyricStrip?.invoke()`, faded and folded away while a fork layout hides it. */
@Composable
internal fun ForkLyricStripSlot(lyricStrip: (@Composable () -> Unit)?) {
    if (lyricStrip == null) return
    val shown = LocalForkLyricStripShown.current ?: return lyricStrip()
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(180, delayMillis = 120)) + expandVertically(tween(240)),
        exit = fadeOut(tween(120)) + shrinkVertically(tween(240)),
    ) { lyricStrip() }
}

// LyricsPanel bleeds into the 30 dp gutter for its row highlight and glow (bleedHorizontally).
// Clip vertically while keeping that horizontal room (Revived LandscapeLyricEdges.kt).
internal fun Modifier.forkClipLyricsVertically(): Modifier = drawWithContent {
    val bleed = PLAYER_GUTTER.toPx()
    clipRect(left = -bleed, right = size.width + bleed) { this@drawWithContent.drawContent() }
}

/**
 * Soft top and bottom edges of the lyric viewport, starting at [top] (the header's lower edge while it
 * is up). A layer widened by the gutter keeps the rounded corners of a highlight that bleeds into it,
 * which an offscreen graphicsLayer ending at the text's bounds would crop (Revived 8bea6e29).
 */
internal fun Modifier.forkLyricEdges(
    top: () -> Float = { 0f },
    fadeTop: Boolean = true,
    fadeBottom: Boolean = true,
): Modifier = drawWithContent {
    val edge = top().coerceIn(0f, size.height)
    if (edge >= size.height) return@drawWithContent
    val bleed = PLAYER_GUTTER.toPx()
    val bounds = Rect(-bleed, edge, size.width + bleed, size.height)
    val fade = minOf(FORK_LYRIC_FADE.toPx(), bounds.height / 2f)
    drawIntoCanvas { canvas ->
        canvas.saveLayer(bounds, Paint())
        clipRect(left = bounds.left, top = edge, right = bounds.right) {
            this@drawWithContent.drawContent()
            fun mask(brush: Brush) = drawRect(
                brush,
                topLeft = Offset(bounds.left, edge),
                size = Size(bounds.width, bounds.height),
                blendMode = BlendMode.DstIn,
            )
            if (fadeTop) mask(Brush.verticalGradient(listOf(Color.Transparent, Color.White), startY = edge, endY = edge + fade))
            if (fadeBottom) mask(Brush.verticalGradient(listOf(Color.White, Color.Transparent), startY = size.height - fade, endY = size.height))
        }
        canvas.restore()
    }
}

/**
 * Revived's LandscapeLyricsFrame: the lyric viewport and its footer (romanize / source / translate, or
 * the pick bar). The footer shows while the pointer is over the frame, keyboard focus is inside it, or
 * it is [controlsPinned] (a pick is open), or the header is hovered; it then takes its height from the
 * bottom of the visible viewport, fading in over [FORK_LYRICS_CHROME_MS]. The lyric list itself keeps
 * its full size and scroll anchor all the while: only its clipping parent gets shorter, so hovering
 * never moves the sung line.
 */
@Composable
internal fun ForkLyricsFrame(
    controlsPinned: Boolean,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    lyrics: @Composable BoxScope.() -> Unit,
    controls: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var hasFocus by remember { mutableStateOf(false) }
    var keyboardFocused by remember { mutableStateOf(false) }
    val chrome = LocalForkLyricsChrome.current
    SideEffect { chrome?.bodyActive = hovered || keyboardFocused || controlsPinned }
    DisposableEffect(chrome) { onDispose { chrome?.bodyActive = false } }
    val visible = hovered || keyboardFocused || controlsPinned || chrome?.headerHovered == true
    val reveal by animateFloatAsState(
        if (visible) 1f else 0f,
        if (reduceMotion) snap() else tween(FORK_LYRICS_CHROME_MS),
        label = "forkLyricsControls",
    )
    Layout(
        modifier = modifier
            .fillMaxSize()
            .forkClipLyricsVertically()
            .hoverable(interaction)
            .onFocusChanged {
                val entered = it.hasFocus && !hasFocus
                hasFocus = it.hasFocus
                if (!it.hasFocus) keyboardFocused = false
                else if (entered && !hovered) keyboardFocused = true
            }
            .onPreviewKeyEvent { if (forkLyricsNavKey(it)) keyboardFocused = true; false }
            // the pointer back over the frame: hover decides again, not a key pressed earlier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Move || e.type == PointerEventType.Press) keyboardFocused = false
                    }
                }
            }
            .focusable(),
        content = {
            Layout(
                modifier = Modifier.forkLyricEdges(fadeTop = false),
                content = { Box(Modifier.fillMaxSize(), content = lyrics) },
            ) { measurables, bounds ->
                val content = measurables.single().measure(Constraints.fixed(bounds.maxWidth, bounds.maxHeight))
                layout(bounds.maxWidth, bounds.minHeight) { content.placeRelative(0, 0) }
            }
            Column(Modifier.then(if (visible) Modifier else Modifier.clearAndSetSemantics {})) { controls() }
        },
    ) { measurables, bounds ->
        val width = bounds.maxWidth
        val height = bounds.maxHeight
        val footer = measurables[1].measure(Constraints(minWidth = width, maxWidth = width, maxHeight = height))
        val reserved = (footer.height * reveal).roundToInt().coerceIn(0, height)
        val viewportHeight = height - reserved
        val viewport = measurables[0].measure(
            Constraints(minWidth = width, maxWidth = width, minHeight = viewportHeight, maxHeight = height),
        )
        layout(width, height) {
            viewport.placeRelative(0, 0)
            if (reserved > 0) footer.placeRelativeWithLayer(0, viewportHeight) { alpha = reveal }
        }
    }
}

/**
 * Upstream's [LandscapeLyricsPane] inside the PC's layouts (its one-line hook hands over here, same
 * parameters): the same sheet, placeholder and bar, but the bar in a [ForkLyricsFrame] that shows it on
 * hover, as Revived's desktop does (83eb2eaa).
 */
@Composable
internal fun ForkLandscapeLyricsPane(
    hasLyrics: Boolean,
    placeholder: String,
    status: String,
    onStatusClick: () -> Unit,
    picking: Boolean,
    pickBar: @Composable () -> Unit,
    romanizationToggle: @Composable () -> Unit,
    translationToggle: @Composable () -> Unit,
    modifier: Modifier,
    panel: @Composable (Modifier) -> Unit,
) {
    val reduceMotion by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    ForkLyricsFrame(
        controlsPinned = picking,
        reduceMotion = reduceMotion,
        modifier = modifier,
        lyrics = {
            if (hasLyrics) {
                panel(Modifier.fillMaxSize())
            } else {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        },
        controls = {
            if (picking) {
                Box(Modifier.fillMaxWidth()) { pickBar() }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(34.dp)) { if (hasLyrics) romanizationToggle() }
                    Box(
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LyricsStatusWithChange(status = status, onStatusClick = onStatusClick)
                    }
                    Box(Modifier.size(34.dp)) { if (hasLyrics) translationToggle() }
                }
            }
        },
    )
}

/**
 * The lyric pane's body in the PC's layouts: provides [LocalForkLyricsChrome] to the pane inside, gives
 * it a soft top edge, and with [withHeader] draws the track's title and artist over its top.
 *
 * The header (Revived c81bdaac, the Halves layouts' equivalent of their two-column player) shows for
 * [FORK_LYRICS_HEADER_INTRO_MS] whenever the lyrics open or the track changes, then slides up and
 * fades; it comes back while the pointer is over the lyrics or over the header's own strip. While it
 * is up, the lyric list fades out under its lower edge rather than drawing through it.
 */
@Composable
internal fun ForkWideLyricsBody(
    withHeader: Boolean,
    modifier: Modifier = Modifier,
    lyrics: @Composable () -> Unit,
) {
    val reduceMotion by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val chrome = remember { ForkLyricsChrome() }
    val song by ForkWideTrack.song
    val trackKey = song?.videoId
    val headerInteraction = remember { MutableInteractionSource() }
    val headerHovered by headerInteraction.collectIsHoveredAsState()
    SideEffect { chrome.headerHovered = headerHovered && withHeader }
    var introduced by remember(trackKey) { mutableStateOf(true) }
    LaunchedEffect(trackKey) {
        delay(FORK_LYRICS_HEADER_INTRO_MS)
        introduced = false
    }
    val header = song.takeIf { withHeader }
    val showHeader = header != null && (introduced || chrome.bodyActive || headerHovered)
    val reveal by animateFloatAsState(
        if (showHeader) 1f else 0f,
        if (reduceMotion) snap() else tween(FORK_LYRICS_CHROME_MS),
        label = "forkLyricsHeader",
    )
    var headerHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    // the list starts under the header and its faded edge (each row's glow inset handed back), header or not on screen
    SideEffect {
        chrome.listTop = if (header == null || headerHeight == 0) 0.dp
        else with(density) { headerHeight.toDp() } + FORK_LYRIC_FADE - FORK_LYRIC_ROW_GLOW
    }
    CompositionLocalProvider(LocalForkLyricsChrome provides chrome) {
        Box(modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .forkLyricEdges(top = { if (header != null) headerHeight * reveal else 0f }, fadeBottom = false),
            ) { lyrics() }
            if (header != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clipToBounds()
                        .hoverable(headerInteraction)
                        .onSizeChanged { headerHeight = it.height },
                ) {
                    Box(
                        Modifier
                            .then(if (showHeader) Modifier else Modifier.clearAndSetSemantics {})
                            .graphicsLayer {
                                translationY = -(1f - reveal) * size.height
                                alpha = reveal
                            },
                    ) {
                        ForkMetadataMotion(header, { it.videoId }, animate = !reduceMotion) { shown, moving ->
                            ForkWideLyricsHeader(shown, marquee = !reduceMotion && !moving)
                        }
                    }
                }
            }
        }
    }
}

/** Title (a marquee when it is too long, as the player's credits) and artist, over the lyrics. */
@Composable
private fun ForkWideLyricsHeader(song: Song, marquee: Boolean) {
    val artistColor = Color.White.copy(alpha = 0.55f)
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        MarqueeText(
            text = song.title,
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            enabled = marquee,
            leading = if (song.isExplicit == true) ({ ExplicitBadge(artistColor) }) else null,
        )
        Spacer(Modifier.height(2.dp))
        MarqueeText(
            text = song.artist,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.W500),
            color = artistColor,
            enabled = marquee,
            startDelayMillis = MARQUEE_ARTIST_STAGGER_MS,
        )
    }
}

/** Revived's MetadataPose: a layer's slide (in its own heights) and opacity. */
internal data class ForkMetadataPose(val y: Float = 0f, val alpha: Float = 1f) {
    fun towards(other: ForkMetadataPose, fraction: Float) = ForkMetadataPose(
        y + (other.y - y) * fraction,
        alpha + (other.alpha - alpha) * fraction,
    )
}

/** Revived's MetadataFrame: the incoming track, the outgoing one and the one clock they share. */
internal class ForkMetadataFrame<T>(
    val incoming: T,
    val outgoing: T? = null,
    val incomingStart: ForkMetadataPose = ForkMetadataPose(),
    val outgoingStart: ForkMetadataPose = ForkMetadataPose(),
    val progress: Animatable<Float, AnimationVector1D> = Animatable(1f),
) {
    fun incomingPose() = incomingStart.towards(ForkMetadataPose(), progress.value)
    fun outgoingPose() = outgoingStart.towards(ForkMetadataPose(-1f, 0f), progress.value)
    fun refreshed(value: T) = ForkMetadataFrame(value, outgoing, incomingStart, outgoingStart, progress)
}

/**
 * Revived's LandscapeMetadataState: at most two snapshots and one clock, also when a skip interrupts
 * another skip. A corrected title for the same track replaces the text without restarting the slide.
 */
internal class ForkMetadataState<T>(initial: T, private val identity: (T) -> String) {
    var frame by mutableStateOf(ForkMetadataFrame(initial))
        private set

    fun refresh(value: T) {
        if (identity(frame.incoming) == identity(value) && frame.incoming != value) frame = frame.refreshed(value)
    }

    fun begin(value: T): ForkMetadataFrame<T>? {
        if (identity(frame.incoming) == identity(value)) {
            refresh(value)
            return null
        }
        val incomingPose = frame.incomingPose()
        val outgoingPose = frame.outgoingPose()
        val useOutgoing = frame.outgoing != null && outgoingPose.alpha > incomingPose.alpha
        val visible = if (useOutgoing) requireNotNull(frame.outgoing) else frame.incoming
        val pose = if (useOutgoing) outgoingPose else incomingPose
        // Returning to the visible track continues from where it is; otherwise the less visible
        // layer is replaced and an older third one is never brought back.
        frame = if (identity(visible) == identity(value)) {
            ForkMetadataFrame(value, incomingStart = pose, progress = Animatable(0f))
        } else {
            ForkMetadataFrame(value, visible, ForkMetadataPose(1f, 0f), pose, Animatable(0f))
        }
        return frame
    }

    fun finish(finished: ForkMetadataFrame<T>) {
        if (frame.progress === finished.progress) frame = ForkMetadataFrame(frame.incoming)
    }
}

/**
 * Revived's LandscapeMetadataMotion: on a track change the old title slides up and out while the new
 * one rises into place (340 ms). Only the current track sets the slot's height, so the lyric list
 * under it never moves. [content] gets `moving` so a marquee holds still during the slide (Revived's
 * PlayerMarqueeMotion pauses it; ours holds it at its start, MarqueeText has no pause).
 */
@Composable
internal fun <T> ForkMetadataMotion(
    value: T,
    identity: (T) -> String,
    animate: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (value: T, moving: Boolean) -> Unit,
) {
    if (!animate) {
        Box(modifier) { content(value, false) }
        return
    }
    val state = remember { ForkMetadataState(value, identity) }
    SideEffect { state.refresh(value) }
    LaunchedEffect(identity(value)) {
        val frame = state.begin(value) ?: return@LaunchedEffect
        frame.progress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        state.finish(frame)
    }
    val frame = state.frame
    val moving by remember(frame.progress) { derivedStateOf { frame.progress.value < 1f } }
    val layers = listOfNotNull(frame.outgoing, frame.incoming)
    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            layers.forEachIndexed { index, item ->
                key(identity(item)) {
                    val incoming = index == layers.lastIndex
                    Box(
                        Modifier
                            .then(if (incoming) Modifier else Modifier.clearAndSetSemantics {})
                            .drawWithContent {
                                if (incoming) drawContent() else clipRect(
                                    bottom = (frame.incomingPose().y * size.height).coerceIn(0f, size.height),
                                ) { this@drawWithContent.drawContent() }
                            }
                            .graphicsLayer {
                                val pose = if (incoming) frame.incomingPose() else frame.outgoingPose()
                                translationY = pose.y * size.height
                                alpha = pose.alpha
                            },
                    ) { content(item, moving) }
                }
            }
        },
    ) { measurables, constraints ->
        val incoming = measurables.last().measure(constraints)
        val outgoing = measurables.dropLast(1).map { it.measure(constraints) }
        layout(incoming.width, incoming.height) {
            outgoing.forEach { it.placeRelative(0, 0) }
            incoming.placeRelative(0, 0)
        }
    }
}
