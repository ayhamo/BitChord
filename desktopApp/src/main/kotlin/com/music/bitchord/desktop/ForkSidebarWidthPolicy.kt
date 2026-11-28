package com.music.bitchord.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Fork: BitChord Desktop Revived v1.10.1's `DesktopSidebarWidthPolicy.kt`, as is.
 *
 * A window narrower than 980 dp used to drop the sidebar for the phone's floating tab bar and
 * mini player (`DesktopBottomChrome`'s compact branch). Revived keeps desktop navigation at every
 * width instead: the sidebar becomes the 72 dp icon rail and its full list opens as a drawer over
 * the page. The saved "Compact sidebar" choice ([ForkTheme.sidebarCollapsed]) only applies when
 * there is room for the full list; the automatic rail never writes it, so widening the window
 * brings back whatever the listener had picked.
 */
internal object ForkSidebarWidthPolicy {
    const val AUTOMATIC_RAIL_BREAKPOINT_DP = 980f

    fun shouldUseRail(windowWidthDp: Float): Boolean =
        windowWidthDp < AUTOMATIC_RAIL_BREAKPOINT_DP

    fun isInlineCollapsed(windowWidthDp: Float, userCollapsed: Boolean): Boolean =
        shouldUseRail(windowWidthDp) || userCollapsed

    fun isDrawerVisible(windowWidthDp: Float, drawerRequested: Boolean): Boolean =
        shouldUseRail(windowWidthDp) && drawerRequested

    /**
     * Fork: whether the full list's collapse chevron is offered. On the Search page the inline
     * sidebar is drawn full even where the rail applies (its field is the page's input,
     * [ForkSidebarCollapse]); there the chevron could not fold it, and in a narrow window it opened
     * the drawer, a second full sidebar over the first (audit area 1, item 6). The drawer's own copy
     * keeps it, to close itself.
     */
    fun showsCollapseChevron(rail: Boolean, onSearchPage: Boolean, inDrawer: Boolean): Boolean =
        inDrawer || !(rail && onSearchPage)
}

/**
 * The narrow window's drawer, open or not. Not saved: Revived's drawer is a passing overlay (its
 * `sidebarDrawerOpen`), and a stale one must not reopen after the window is widened and narrowed.
 */
internal object ForkSidebarDrawer {
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open

    fun show() { _open.value = true }
    fun close() { _open.value = false }
}

/** The window's width as [ForkSidebarWidthPolicy] reads it; set by [ForkInlineSidebar]. */
internal val LocalForkWindowWidthDp = staticCompositionLocalOf { Float.MAX_VALUE }

/** True inside the drawer's copy of the sidebar, which always draws the full 220 dp list. */
internal val LocalForkSidebarInDrawer = staticCompositionLocalOf { false }

/**
 * The sidebar beside the page, at every width (DesktopFrame used to leave it out of a compact
 * window). [windowWidthDp] reaches [ForkSidebarCollapse], which then draws the rail when narrow.
 */
@Composable
internal fun ForkInlineSidebar(windowWidthDp: Float, sidebar: @Composable () -> Unit) {
    CompositionLocalProvider(LocalForkWindowWidthDp provides windowWidthDp, content = sidebar)
}

/**
 * Revived's Task-Manager-style drawer (`DesktopFrame`, DesktopApp.kt v1.10.1): a scrim and the full
 * sidebar sliding in over the page, with no reflow under it. A click on the scrim, on any row of
 * the drawer or on its chevron, or Escape, closes it; widening the window past the breakpoint closes it too.
 */
@Composable
internal fun BoxScope.ForkSidebarDrawerHost(windowWidthDp: Float, sidebar: @Composable () -> Unit) {
    val narrow = ForkSidebarWidthPolicy.shouldUseRail(windowWidthDp)
    val requested by ForkSidebarDrawer.open.collectAsState()
    val visible = ForkSidebarWidthPolicy.isDrawerVisible(windowWidthDp, requested)
    // Resizing back to desktop width must not reopen a stale drawer later.
    LaunchedEffect(narrow) { if (!narrow) ForkSidebarDrawer.close() }
    // Escape closes it, as Revived's drawer; on the window's Escape stack below any menu opened from
    // it, and not a modal, so the keyboard shortcuts still work (audit area 1, item 7).
    if (visible) ForkRegisterFlyout(ForkFlyoutLayer.SIDEBAR_DRAWER, onDismiss = ForkSidebarDrawer::close)
    AnimatedVisibility(visible = visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.26f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    ForkSidebarDrawer.close()
                },
        )
    }
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.align(Alignment.CenterStart),
        enter = slideInHorizontally(initialOffsetX = { -it / 3 }, animationSpec = tween(180)),
        exit = slideOutHorizontally(targetOffsetX = { -it / 3 }, animationSpec = tween(140)),
    ) {
        val shape = RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
        Box(
            Modifier
                .fillMaxHeight()
                .shadow(elevation = 18.dp, shape = shape)
                .clip(shape)
                // The sidebar's own glass is translucent over Mica; the drawer floats over the
                // page, so it gets an opaque ground the way Revived's opaque sidebar has one.
                .background(ForkTheme.palette.sidebarSurface),
        ) {
            CompositionLocalProvider(
                LocalForkWindowWidthDp provides windowWidthDp,
                LocalForkSidebarInDrawer provides true,
                content = sidebar,
            )
        }
    }
}

/**
 * The rail's expand control (the logo, the "Browse playlists" row) and the list's collapse chevron:
 * in a narrow window they open or close the drawer, otherwise they flip the saved choice, as
 * Revived's `onSidebarCollapsedChange` / `onSidebarDrawerOpenChange` split.
 */
internal fun forkSidebarToggle(windowWidthDp: Float, inDrawer: Boolean) {
    when {
        inDrawer -> ForkSidebarDrawer.close()
        ForkSidebarWidthPolicy.shouldUseRail(windowWidthDp) -> ForkSidebarDrawer.show()
        else -> ForkTheme.toggleSidebar()
    }
}
