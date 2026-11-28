package com.music.bitchord.desktop

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import bitchord.desktopapp.generated.resources.Res
import bitchord.desktopapp.generated.resources.bitchord_logo_original
import bitchord.desktopapp.generated.resources.bitchord_wordmark
import com.music.bitchord.desktop.forkicons.DesktopIcons
import org.jetbrains.compose.resources.painterResource

/**
 * The sidebar's look from BitChord Desktop Revived 1.10.0 (`DesktopSidebar` / `DesktopSidebarItem`,
 * fork, restyle phase a): a 72 dp icon rail or the 220 dp list, the BitChord mark and wordmark at the
 * head, and a selected row drawn as a raised fill with a rose bar beside its icon.
 *
 * Ours keeps what Revived's does not have: the window buttons in the sidebar's caption over real
 * Mica (the translucent `desktopWindowGlass` stays, not Revived's opaque fill), the search field,
 * Navidrome and the hide-from-sidebar menu. The field is the Search page's own input, so on that
 * page the rail opens to the full width without changing the saved choice.
 */
internal val LocalForkSidebarCollapsed = staticCompositionLocalOf { false }

/** False where the list is held open by the Search page and its chevron would do nothing useful. */
private val LocalForkSidebarChevron = staticCompositionLocalOf { true }

/** Wraps the sidebar so it and its rows draw collapsed when [ForkTheme.sidebarCollapsed] is on. */
@Composable
internal fun ForkSidebarCollapse(onSearchPage: Boolean, content: @Composable () -> Unit) {
    val collapsed by ForkTheme.sidebarCollapsed.collectAsState()
    // A narrow window draws the rail whatever was saved (ForkSidebarWidthPolicy); the drawer's
    // copy is always the full list.
    val rail = !LocalForkSidebarInDrawer.current &&
        ForkSidebarWidthPolicy.isInlineCollapsed(LocalForkWindowWidthDp.current, collapsed)
    val inDrawer = LocalForkSidebarInDrawer.current
    CompositionLocalProvider(
        LocalForkSidebarCollapsed provides (rail && !onSearchPage),
        LocalForkSidebarChevron provides ForkSidebarWidthPolicy.showsCollapseChevron(rail, onSearchPage, inDrawer),
        content = content,
    )
}

/** [forkSidebarToggle] for the sidebar this is composed in. */
@Composable
private fun rememberForkSidebarToggle(): () -> Unit {
    val width = LocalForkWindowWidthDp.current
    val inDrawer = LocalForkSidebarInDrawer.current
    return { forkSidebarToggle(width, inDrawer) }
}

/** Revived's width, animated between the rail and the list. */
@Composable
internal fun forkSidebarWidth(): Dp {
    val width by animateDpAsState(
        targetValue = if (LocalForkSidebarCollapsed.current) 72.dp else 220.dp,
        animationSpec = tween(durationMillis = 180),
        label = "Sidebar width",
    )
    return width
}

/**
 * The caption's inset before the window buttons: their three 22 dp dots are 68 dp, so the rail
 * keeps 3 dp rather than our usual 10 / 16 dp to fit them in 72 dp.
 */
@Composable
internal fun forkCaptionStart(expanded: Dp): Dp = if (LocalForkSidebarCollapsed.current) 3.dp else expanded

/** Revived's head: logo, wordmark and the collapse chevron, or the logo alone as the expand button. */
@Composable
internal fun ForkSidebarHeader() {
    // UI zoom lowers density; Revived keeps the wordmark at no less than its 100% physical size.
    val uiScalePercent by ForkUiScale.percent.collectAsState()
    val wordmarkScaleCompensation = (100f / uiScalePercent.coerceAtLeast(1)).coerceAtLeast(1f)
    val toggle = rememberForkSidebarToggle()
    if (LocalForkSidebarCollapsed.current) {
        Box(Modifier.fillMaxWidth().height(35.dp), contentAlignment = Alignment.Center) {
            IconButton(onClick = toggle) {
                Image(
                    painter = painterResource(Res.drawable.bitchord_logo_original),
                    contentDescription = DesktopStrings["fork_expand_sidebar", "Expand sidebar"],
                    colorFilter = ColorFilter.tint(DesktopForeground),
                    modifier = Modifier.width(28.dp).height(18.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 9.dp, top = 1.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(Res.drawable.bitchord_logo_original),
            contentDescription = null,
            colorFilter = ColorFilter.tint(DesktopForeground),
            modifier = Modifier.width(28.dp).height(18.dp),
        )
        Spacer(Modifier.width(13.dp))
        Image(
            painter = painterResource(Res.drawable.bitchord_wordmark),
            contentDescription = "BitChord",
            modifier = Modifier
                .width(84.dp * wordmarkScaleCompensation)
                .height(18.dp * wordmarkScaleCompensation),
            alignment = Alignment.CenterStart,
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(DesktopForeground),
        )
        Spacer(Modifier.weight(1f))
        if (LocalForkSidebarChevron.current) IconButton(onClick = toggle, modifier = Modifier.size(28.dp)) {
            Icon(
                DesktopIcons.Navigation.ChevronLeft,
                DesktopStrings["fork_collapse_sidebar", "Collapse sidebar"],
                tint = DesktopSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** In the rail the playlists fold into one row that opens the list, as Revived's. */
@Composable
internal fun ColumnScope.ForkSidebarCollapsedPlaylists() {
    ForkSidebarRow(
        DesktopIcons.Actions.PlaylistPlay,
        DesktopStrings["fork_browse_playlists", "Browse playlists"],
        selected = false,
        onClick = rememberForkSidebarToggle(),
    )
    Spacer(Modifier.weight(1f))
}

/**
 * One row, Revived's `DesktopSidebarItem`: 8 dp corners, the selected fill and its hairline rim, a
 * 3 dp rose bar, rose icon and semibold label; in the rail the icon alone with the label as tooltip.
 * [modifier] carries our right-click hide menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForkSidebarRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = ForkTheme.palette
    // Revived's rose while Accent colour is on Default; a picked accent still colours the row, as
    // the Accent colour setting promises.
    val accentChoice by ForkAccent.choice.collectAsState()
    val navAccent = if (accentChoice == ForkAccent.DEFAULT) palette.navAccent else DesktopAccent
    val navShape = RoundedCornerShape(8.dp)
    val selectedRim = if (selected) {
        Modifier.border(
            width = 0.75.dp,
            brush = Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = 0.16f),
                0.4f to Color.White.copy(alpha = 0.08f),
                1.0f to Color.White.copy(alpha = 0.04f),
            ),
            shape = navShape,
        )
    } else {
        Modifier
    }
    val tint = if (selected) navAccent else DesktopSecondary
    // A row picked in the narrow window's drawer closes it, as Revived's dismissDrawer() wrappers.
    val inDrawer = LocalForkSidebarInDrawer.current
    val click: () -> Unit = if (inDrawer) ({ onClick(); ForkSidebarDrawer.close() }) else onClick
    if (LocalForkSidebarCollapsed.current) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
        ) {
            Box(
                modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(navShape)
                    .background(if (selected) palette.navSelectedSurface else Color.Transparent)
                    .then(selectedRim)
                    .desktopHoverFill(corner = 8.dp, alpha = if (selected) 0.035f else 0.075f)
                    .clickable(onClick = click),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        Modifier.align(Alignment.CenterStart).width(3.dp).height(18.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(navAccent),
                    )
                }
                Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp))
            }
        }
        return
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(navShape)
            .background(if (selected) palette.navSelectedSurface else Color.Transparent)
            .then(selectedRim)
            .desktopHoverFill(corner = 8.dp, alpha = if (selected) 0.035f else 0.075f)
            .clickable(onClick = click)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(
                Modifier.width(3.dp).height(18.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(navAccent),
            )
        } else {
            Spacer(Modifier.width(3.dp))
        }
        Spacer(Modifier.width(6.dp))
        Icon(icon, label, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            color = if (selected) DesktopForeground else DesktopSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
