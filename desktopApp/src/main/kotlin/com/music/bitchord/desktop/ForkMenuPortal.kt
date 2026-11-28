package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlin.math.roundToInt

/**
 * Context menus drawn inside the main window rather than in a native Popup, so the menu's glass can
 * blur the page actually under it (fork, restyle phase b; ported from BitChord Desktop Revived
 * 1.10.0's `DesktopMenuPortal.kt` and the portal half of its `DesktopMenuSurface`).
 *
 * [DesktopFrame] holds one, captures the page and chrome into [haze] with [forkMenuSource], records
 * presses with [forkMenuPointer] (a menu opened by a click hangs off that point), and draws
 * [ForkMenuPortal] last, over everything. Without a portal in scope [forkMenuOnPortal] returns false
 * and the caller keeps its own Popup.
 */
internal class ForkMenuPortalState {
    internal val entry: MutableState<ForkMenuPortalEntry?> = mutableStateOf(null)
    internal var originInRoot: Offset = Offset.Zero

    /** What the menu glass blurs: the frame's chrome and page, never the menu itself. */
    internal val haze = HazeState()
    private var press: Offset? = null
    private var pressedAt = 0L

    internal fun show(next: ForkMenuPortalEntry) {
        val previous = entry.value
        if (previous?.owner === next.owner && previous.anchor == next.anchor &&
            previous.keepAdjacent == next.keepAdjacent && previous.content === next.content
        ) return

        entry.value = next
        // One menu at a time: a second one opening closes the first, as a focusable Popup did.
        if (previous?.owner !== next.owner) previous?.onDismiss?.invoke()
    }

    internal fun recordPress(position: Offset) {
        press = position + originInRoot
        pressedAt = System.nanoTime()
    }

    internal fun recentPress(): Rect? = press
        ?.takeIf { System.nanoTime() - pressedAt < 500_000_000L }
        ?.let { Rect(it, Size.Zero) }
}

internal data class ForkMenuPortalEntry(
    val owner: Any,
    val anchor: Rect,
    val onDismiss: () -> Unit,
    val content: @Composable () -> Unit,
    val keepAdjacent: Boolean = false,
)

internal val LocalForkMenuPortal = staticCompositionLocalOf<ForkMenuPortalState?> { null }

@Composable
internal fun rememberForkMenuPortal(): ForkMenuPortalState = remember { ForkMenuPortalState() }

/** On the frame's root: where the last press landed, without taking the press. */
internal fun Modifier.forkMenuPointer(state: ForkMenuPortalState): Modifier =
    onGloballyPositioned { state.originInRoot = it.positionInRoot() }
        .pointerInput(state) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press) {
                        event.changes.firstOrNull()?.let { state.recordPress(it.position) }
                    }
                }
            }
        }

/** On the frame's column (title bar, chrome, page): what the menu glass samples. */
internal fun Modifier.forkMenuSource(state: ForkMenuPortalState): Modifier = hazeSource(state.haze)

/**
 * Immediate, un-dimmed context menu. A transparent full-window hit target dismisses on an outside
 * click and keeps the page from scrolling under the menu; only the card itself is glass.
 */
@Composable
internal fun ForkMenuPortal(state: ForkMenuPortalState) {
    ForkFlyoutFocusSink()
    val shown = state.entry.value ?: return
    // Escape goes through the window's flyout stack: our frame acts on Escape's release, which
    // reaches it before anything drawn here, and would close the player under the menu.
    ForkRegisterFlyout(ForkFlyoutLayer.MENU, onDismiss = shown.onDismiss)
    val focusRequester = remember(shown.owner) { FocusRequester() }
    LaunchedEffect(shown.owner) { runCatching { focusRequester.requestFocus() } }

    Box(
        Modifier.fillMaxSize()
            .focusRequester(focusRequester)
            .onPreviewKeyEvent {
                if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                    shown.onDismiss()
                    true
                } else false
            }
            .focusable(),
    ) {
        Box(
            Modifier.fillMaxSize()
                .focusProperties { canFocus = false }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { shown.onDismiss() }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Scroll) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                },
        )
        Layout(
            content = { Box { key(shown.owner) { shown.content() } } },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val margin = 12.dp.roundToPx()
            val minAdjacentHeight = 96.dp.roundToPx()
            val anchor = shown.anchor.translate(-state.originInRoot)
            val below = anchor.bottom.roundToInt() + margin
            val maxWindowHeight = (constraints.maxHeight - 2 * margin).coerceAtLeast(0)
            val adjacentHeight = maxOf(
                anchor.top.roundToInt() - 2 * margin,
                constraints.maxHeight - below - margin,
            )
            val maxHeight = if (shown.keepAdjacent && adjacentHeight >= minAdjacentHeight) {
                minOf(maxWindowHeight, adjacentHeight)
            } else maxWindowHeight
            val child = measurables.single().measure(constraints.copy(
                minWidth = 0,
                minHeight = 0,
                maxWidth = (constraints.maxWidth - 2 * margin).coerceAtLeast(0),
                maxHeight = maxHeight,
            ))
            val above = anchor.top.roundToInt() - child.height - margin
            val placeAbove = below + child.height + margin > constraints.maxHeight && above >= margin
            val y = if (placeAbove) above else below
            val x = anchor.left.roundToInt().coerceIn(
                margin, (constraints.maxWidth - child.width - margin).coerceAtLeast(margin),
            )
            val finalY = y.coerceIn(
                margin, (constraints.maxHeight - child.height - margin).coerceAtLeast(margin),
            )
            layout(constraints.maxWidth, constraints.maxHeight) {
                child.place(x, finalY)
            }
        }
    }
}

/**
 * Draws [content] as a menu card on the window's portal, hung off [anchor], else the press that
 * opened it, else the caller's own spot. Returns false, drawing nothing, when there is no portal,
 * so the caller falls back to its Popup.
 *
 * The caller's composition locals are carried over: the menu is composed at the frame's root, and
 * without them it would lose what the rows read where they were asked for (Revived's portal does
 * not do this; ours provides locals such as the now-playing song and LocalContentColor between the
 * frame and the rows that open menus).
 */
@Composable
internal fun forkMenuOnPortal(
    onDismiss: () -> Unit,
    anchor: Rect? = null,
    maxHeight: Dp = 520.dp,
    content: @Composable () -> Unit,
): Boolean {
    val portal = LocalForkMenuPortal.current ?: return false
    val owner = remember { Any() }
    val pressAnchor = remember(owner) { portal.recentPress() }
    val locals = currentCompositionLocalContext
    val latestLocals = rememberUpdatedState(locals)
    val latestContent = rememberUpdatedState(content)
    val latestDismiss = rememberUpdatedState(onDismiss)
    val menuContent: @Composable () -> Unit = remember(owner, maxHeight) {
        {
            CompositionLocalProvider(latestLocals.value) {
                ForkMenuCard(portal.haze, maxHeight) { latestContent.value() }
            }
        }
    }
    Spacer(Modifier.size(1.dp).onGloballyPositioned {
        val bounds = anchor ?: pressAnchor ?: (it.parentLayoutCoordinates?.boundsInRoot() ?: it.boundsInRoot())
        portal.show(ForkMenuPortalEntry(
            owner = owner,
            anchor = bounds,
            onDismiss = { latestDismiss.value() },
            content = menuContent,
            keepAdjacent = anchor != null,
        ))
    })
    DisposableEffect(portal, owner) {
        onDispose {
            if (portal.entry.value?.owner === owner) portal.entry.value = null
        }
    }
    return true
}

/** Revived's menu card: 276–306 dp, 16 dp corners, capped and scrolled rather than run off the window. */
@Composable
private fun ForkMenuCard(haze: HazeState, maxHeight: Dp, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val scroll = rememberScrollState()
    Box(Modifier.widthIn(min = 276.dp, max = 306.dp).forkMenuGlass(shape, haze)) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .padding(vertical = 4.dp)
                .verticalScroll(scroll),
        ) {
            content()
        }
    }
}

/** Revived's `DesktopMenuGlassStyle` (sharedUi PlayerHost.kt). */
private const val MENU_TINT_ALPHA = 0.47f
private val MENU_BLUR_RADIUS = 35.dp

/**
 * Revived's menu glass (`desktopMenuGlass`): a soft shadow, the frosted fill over the page, and a
 * rim lit from the top. [haze] null, or Reduce dynamic blur, gives the opaque fill alone. The fill is
 * painted under the effect either way, so a source that cannot be sampled (a menu in a native
 * Popup, or the window over Mica where the page is clear) never shows through.
 */
@Composable
internal fun Modifier.forkMenuGlass(shape: Shape, haze: HazeState?, withShadow: Boolean = true): Modifier {
    val palette = ForkTheme.palette
    val reduceBlur by DesktopAppearanceSettings.reduceDynamicBlur.collectAsState()
    val rim = Brush.verticalGradient(
        0.0f to Color.White.copy(alpha = 0.22f),
        0.35f to Color.White.copy(alpha = 0.10f),
        1.0f to Color.White.copy(alpha = 0.045f),
    )
    val base = (if (withShadow) this.shadow(
        elevation = 20.dp,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = 0.45f),
        spotColor = Color.Black.copy(alpha = 0.55f),
    ) else this).clip(shape).background(palette.barGlass)
    val surface = if (haze == null || reduceBlur) base else base.hazeEffect(state = haze) {
        blurEnabled = true
        backgroundColor = palette.chromeSurface
        blurRadius = MENU_BLUR_RADIUS
        tints = listOf(HazeTint(palette.chromeSurface.copy(alpha = MENU_TINT_ALPHA)))
        noiseFactor = 0.04f
    }
    return surface.border(0.75.dp, rim, shape)
}
