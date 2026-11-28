package com.music.bitchord.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Fork: true where the shared screens take Desktop Revived's PC look (v1.10.1). Only the PC's
 * `DesktopApp` provides it; the phone leaves it false, so every hook below hands the phone
 * exactly what upstream drew. Revived does the same with its own `LocalDesktopCompactHeadings`;
 * ours is a separate local so upstream's shared screens keep one-line hooks only.
 */
val LocalForkPcLook = staticCompositionLocalOf { false }

/** Revived's `hoverHighlight`: a 7.5 % onSurface fill, 8 dp corners, faded over 170 ms. */
private const val FORK_HOVER_ALPHA = 0.075f
private const val FORK_HOVER_MS = 170

/** Revived's `LibraryLinkList` fill: lighter than a card's, 150 ms. */
private const val FORK_LINK_HOVER_ALPHA = 0.065f
private const val FORK_LINK_HOVER_MS = 150

/**
 * Fork: the hover fill on every shared row and card that opens on a click and a long press
 * (`longPressMenuClickable`: shelf cards, compact rows, song rows, browse rows, search results).
 * Upstream's are touch-first and show nothing under a mouse, so on the PC a row gave no sign it
 * was the one about to open. Inset by [liftPadding], the same trim the long-press lift uses, so the
 * fill sits where the row's content is, not across the page gutter. Drawn behind, never over
 * artwork or text. A bare Modifier on the phone.
 */
@Composable
fun Modifier.forkPcHover(liftPadding: PaddingValues): Modifier {
    if (!LocalForkPcLook.current) return this
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val alpha by animateFloatAsState(if (hovered) FORK_HOVER_ALPHA else 0f, tween(FORK_HOVER_MS), label = "forkPcHover")
    val color = MaterialTheme.colorScheme.onSurface
    val direction = LocalLayoutDirection.current
    return hoverable(source).drawBehind {
        if (alpha <= 0f) return@drawBehind
        val left = liftPadding.calculateLeftPadding(direction).toPx()
        val right = liftPadding.calculateRightPadding(direction).toPx()
        val radius = 8.dp.toPx()
        drawRoundRect(
            color = color.copy(alpha = alpha),
            topLeft = Offset(left, 0f),
            size = Size((size.width - left - right).coerceAtLeast(0f), size.height),
            cornerRadius = CornerRadius(radius, radius),
        )
    }
}

/**
 * Fork: Library's link rows (Liked songs, Downloads, …). On the PC, Revived's hover fill and no
 * ripple (a ripple across a whole page-wide row reads as a phone tap); upstream's plain
 * `clickable` on the phone.
 */
@Composable
fun Modifier.forkPcLinkClick(onClick: () -> Unit): Modifier {
    if (!LocalForkPcLook.current) return clickable(onClick = onClick)
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val alpha by animateFloatAsState(if (hovered) FORK_LINK_HOVER_ALPHA else 0f, tween(FORK_LINK_HOVER_MS), label = "forkPcLinkHover")
    val color = MaterialTheme.colorScheme.onSurface
    return drawBehind {
        if (alpha <= 0f) return@drawBehind
        val inset = 8.dp.toPx()
        val radius = 8.dp.toPx()
        drawRoundRect(
            color = color.copy(alpha = alpha),
            topLeft = Offset(inset, 0f),
            size = Size((size.width - 2 * inset).coerceAtLeast(0f), size.height),
            cornerRadius = CornerRadius(radius, radius),
        )
    }.clickable(interactionSource = source, indication = null, onClick = onClick)
}

/** Fork: a shelf heading's title, titleLarge (20 sp) on the PC as Revived's `SectionHeader`; [phone] elsewhere. */
@Composable
fun forkPcHeading(phone: TextStyle): TextStyle =
    if (LocalForkPcLook.current) MaterialTheme.typography.titleLarge else phone

/**
 * Fork: a page's title on the PC, Revived's `HomeTitle` / Library heading: headlineLarge at 30 sp,
 * weight 800, no wordmark (the PC's sidebar already carries the mark). [phone] elsewhere.
 */
@Composable
fun forkPcPageTitle(phone: TextStyle): TextStyle =
    if (LocalForkPcLook.current) MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, fontWeight = FontWeight.W800) else phone

/** Fork: Home's title on the PC in place of upstream's wordmark row ([forkPcPageTitle]). */
@Composable
fun ForkPcPageTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = forkPcPageTitle(MaterialTheme.typography.displayLarge),
        color = MaterialTheme.colorScheme.onBackground,
        modifier = modifier.padding(horizontal = PAGE_GUTTER, vertical = 8.dp),
    )
}
