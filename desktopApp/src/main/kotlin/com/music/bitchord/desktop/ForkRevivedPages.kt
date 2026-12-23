package com.music.bitchord.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.components.VideoThumbnails
import com.music.bitchord.ui.components.trackArtSize
import com.music.bitchord.ui.icons.BitChordIcons

/*
 * The pages' look from BitChord Desktop Revived 1.10.0 (fork, restyle phases c and f): its song-row
 * hover (the artwork darkens and shows Play, the row takes a faint fill, no ripple wash), its shelf
 * card (12 dp corners, 16:9 for a music video, darkened art on hover in place of our lift), its
 * compact web-player header on album and playlist pages, its scroll-edge fades and its side-panel
 * fill. Ported from Revived's DesktopApp.kt (DesktopShelfCard, DesktopSongRow,
 * DesktopCollectionSongRow, DesktopCollectionPage), DesktopHover.kt (desktopNoHoverClickable),
 * sharedUi Common.kt (ArtworkHover) and HomeScreen.kt (desktopTopScrollFade), DesktopSidePanel.kt.
 * Our call sites keep their behaviour; only what they draw changed.
 */

// ---- Row hover ---------------------------------------------------------------------------------

/** One row's hover state, shared by the row's fill and its artwork's darkening. */
internal class ForkRowHover(val interaction: MutableInteractionSource, private val state: State<Boolean>) {
    val hovered: Boolean get() = state.value
}

@Composable
internal fun rememberForkRowHover(): ForkRowHover {
    val interaction = remember { MutableInteractionSource() }
    val hovered = interaction.collectIsHoveredAsState()
    return remember(interaction) { ForkRowHover(interaction, hovered) }
}

/**
 * Revived's `desktopNoHoverClickable` fill: the row lights at 9 % ink while hovered, animated over
 * 170 ms. Replaces our 7 % [desktopHoverFill]; it takes the hover from [hover] so the artwork can
 * answer the same pointer.
 */
@Composable
internal fun Modifier.forkRowHoverFill(hover: ForkRowHover, corner: Dp = 10.dp): Modifier {
    val fill by animateColorAsState(
        targetValue = if (hover.hovered) DesktopForeground.copy(alpha = ROW_HOVER_ALPHA) else Color.Transparent,
        animationSpec = tween(HOVER_MS, easing = FastOutSlowInEasing),
        label = "forkRowHover",
    )
    return this.hoverable(hover.interaction).background(fill, RoundedCornerShape(corner))
}

/**
 * Revived's `ArtworkHover` over our [DesktopArtwork]: a black veil at 38 % while [hovered], and with
 * [play] the Play glyph fading in on it (track rows; cards only darken). The caller's [modifier]
 * sizes and clips it, as it did the plain artwork.
 */
@Composable
internal fun ForkRowArtwork(
    url: String?,
    modifier: Modifier,
    hovered: Boolean,
    px: Int? = null,
    play: Boolean = true,
    glyphSize: Dp = 22.dp,
) {
    val progress by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(HOVER_MS),
        label = "forkArtworkHover",
    )
    Box(modifier) {
        DesktopArtwork(url, Modifier.fillMaxSize(), px = px)
        if (progress > 0.001f) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.38f * progress)))
            if (play) {
                Icon(
                    BitChordIcons.Play,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.align(Alignment.Center).size(glyphSize).alpha(progress),
                )
            }
        }
    }
}

/** A track row's artwork box, 16:9 for a music video unless "Square video thumbnails" is on (the shared [trackArtSize]). */
internal fun Modifier.forkTrackArtSize(height: Dp, isVideo: Boolean): Modifier =
    trackArtSize(height, isVideo)

/**
 * Revived's trailing "…" on a collection row. Ours had only the right-click; this opens the same
 * menu ([LocalDesktopContextMenu], planted at the pointer, which is on the button).
 */
@Composable
internal fun ForkRowMoreButton(song: Song, enabled: Boolean = true) {
    val openContextMenu = LocalDesktopContextMenu.current
    IconButton(onClick = { openContextMenu(song) }, enabled = enabled, modifier = Modifier.size(34.dp)) {
        Icon(
            DesktopIcons.Actions.More,
            DesktopStrings["more", "More"],
            tint = DesktopSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** What [ForkRowMoreButton] adds to a collection row's fixed action column. */
internal val FORK_ROW_MORE_WIDTH = 34.dp

// ---- Shelf card --------------------------------------------------------------------------------

/**
 * Revived's shelf card: 158 dp square (252 dp 16:9 for a music video), 12 dp corners, the art
 * darkening on hover rather than the card lifting, titleMedium / bodyMedium captions 10 dp below.
 */
@Composable
internal fun ForkShelfCard(item: ShelfItem, onClick: (ShelfItem) -> Unit) {
    val wide = item.isVideo && !VideoThumbnails.square
    val width = if (wide) 252.dp else 158.dp
    val shape = RoundedCornerShape(12.dp)
    val hover = rememberForkRowHover()
    Column(
        Modifier
            .width(width)
            .hoverable(hover.interaction)
            .clickable(interactionSource = hover.interaction, indication = null) { onClick(item) },
    ) {
        ForkRowArtwork(
            item.thumbnailUrl,
            Modifier
                .width(width)
                .aspectRatio(if (wide) 16f / 9f else 1f)
                .clip(shape)
                .background(DesktopGlass)
                .border(1.dp, DesktopForeground.copy(alpha = 0.12f), shape),
            hovered = hover.hovered,
            play = false,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            item.title,
            color = DesktopForeground,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            item.subtitle,
            color = DesktopSecondary,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---- Scroll fades ------------------------------------------------------------------------------

/**
 * Revived's `desktopTopScrollFade`: an alpha mask, 34 dp at the top while there is more above and
 * 54 dp at the bottom while there is more below; a list that does not scroll keeps full contrast.
 * Alpha-only, so it is the same over Mica, the wallpaper tint and the artwork backdrop.
 */
internal fun Modifier.forkScrollFade(state: LazyListState): Modifier =
    forkScrollFadeWhen({ state.canScrollBackward }, { state.canScrollForward })

internal fun Modifier.forkScrollFade(state: LazyGridState): Modifier =
    forkScrollFadeWhen({ state.canScrollBackward }, { state.canScrollForward })

internal fun Modifier.forkScrollFade(state: ScrollState): Modifier =
    forkScrollFadeWhen({ state.value > 0 }, { state.value < state.maxValue })

private fun Modifier.forkScrollFadeWhen(
    canScrollBackward: () -> Boolean,
    canScrollForward: () -> Boolean,
): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        // Capped at a third of the viewport, so a short panel is never all fade.
        val topPx = minOf(34.dp.toPx(), size.height / 3f)
        val bottomPx = minOf(54.dp.toPx(), size.height / 3f)
        if (topPx <= 0f || bottomPx <= 0f) return@drawWithContent
        if (canScrollBackward()) {
            drawRect(
                brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = topPx),
                blendMode = BlendMode.DstIn,
            )
        }
        if (canScrollForward()) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Black, Color.Transparent),
                    startY = size.height - bottomPx,
                    endY = size.height,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    }

// ---- Collection header -------------------------------------------------------------------------

/**
 * The size [DesktopCircleButton] takes when its caller names none: 50 dp, or Revived's 40 dp inside
 * a compact collection header, so our own header buttons (sort, library, radio) shrink with it.
 */
internal val LocalForkHeaderButtonSize = compositionLocalOf { 50.dp }

/** True inside a compact header: [ForkHeaderPlayPill] draws Revived's small labelled pill. */
private val LocalForkCompactHeader = compositionLocalOf { false }

/**
 * Revived's album/playlist header: the web player's scale (180 dp art, a 26 sp title, the credit at
 * 14 sp, metadata at 11 sp), the title block at the top of the art and the controls along its foot,
 * stacked under a 132 dp sleeve below 520 dp. [compact] false (artists, other collections) keeps our
 * big 286 dp header with its eyebrow. [artwork] is handed the sized, clipped modifier.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ForkCollectionHeader(
    compact: Boolean,
    typeLabel: String,
    title: String,
    credit: String,
    metadata: String,
    artwork: @Composable (Modifier) -> Unit,
    actions: @Composable () -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(
            start = if (compact) 4.dp else 0.dp,
            top = if (compact) 10.dp else 0.dp,
            bottom = if (compact) 24.dp else 36.dp,
        ),
    ) {
        val stacked = compact && maxWidth < 520.dp
        val artSize = when {
            !compact -> 286.dp
            stacked -> 132.dp
            else -> 180.dp
        }
        val art: @Composable () -> Unit = { artwork(Modifier.size(artSize).clip(RoundedCornerShape(8.dp))) }
        val headline: @Composable () -> Unit = {
            Column {
                if (!compact) {
                    Text(
                        typeLabel.uppercase(),
                        color = DesktopSecondary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    title,
                    style = if (compact) {
                        MaterialTheme.typography.titleMedium.copy(
                            fontSize = if (stacked) 22.sp else 26.sp,
                            lineHeight = if (stacked) 28.sp else 32.sp,
                        )
                    } else MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = DesktopForeground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (credit.isNotBlank()) {
                    Spacer(Modifier.height(if (compact) 4.dp else 6.dp))
                    Text(
                        credit,
                        color = DesktopAccent,
                        style = if (compact) {
                            MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp, lineHeight = 18.sp)
                        } else MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (metadata.isNotBlank()) {
                    Spacer(Modifier.height(if (compact) 6.dp else 8.dp))
                    Text(
                        metadata,
                        color = DesktopSecondary,
                        style = if (compact) {
                            MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp)
                        } else MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val controls: @Composable () -> Unit = {
            CompositionLocalProvider(
                LocalForkHeaderButtonSize provides if (compact) 40.dp else 50.dp,
                LocalForkCompactHeader provides compact,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) { actions() }
            }
        }
        when {
            stacked -> Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    art()
                    Column(Modifier.weight(1f).padding(top = 6.dp)) { headline() }
                }
                Spacer(Modifier.height(8.dp))
                controls()
            }
            compact -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                art()
                Spacer(Modifier.width(26.dp))
                Column(
                    Modifier.weight(1f).heightIn(min = artSize),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.padding(top = 12.dp)) { headline() }
                    controls()
                }
            }
            else -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                art()
                Spacer(Modifier.width(30.dp))
                Column(Modifier.weight(1f)) {
                    headline()
                    Spacer(Modifier.height(24.dp))
                    controls()
                }
            }
        }
    }
}

/**
 * The header's Play: our white icon-only circle in a big header, Revived's compact labelled pill
 * (40 dp, 12 sp "Play") in a compact one.
 */
@Composable
internal fun ForkHeaderPlayPill(label: String, onClick: () -> Unit) {
    val compact = LocalForkCompactHeader.current
    if (!compact) {
        DesktopPlayPill(label = label, onClick = onClick, iconOnly = true)
        return
    }
    Row(
        Modifier
            .height(LocalForkHeaderButtonSize.current)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(BitChordIcons.Play, contentDescription = null, tint = Color.Black, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.titleMedium.copy(fontSize = 12.sp), color = Color.Black)
    }
}

// ---- Side panel --------------------------------------------------------------------------------

/**
 * Revived's side panel: lyrics and queue on one fill (its `lyricsSurface`, the page's own grey, the
 * divider setting it apart). Ours had the lyrics bare on the window and the chrome glass behind the
 * queue. Under Mica or Acrylic the fill is the translucent glass token instead, so the material
 * still shows through the column, as it does through the page.
 */
@Composable
internal fun Modifier.forkSidePanelSurface(): Modifier {
    val material by DesktopWindowBackdrop.active.collectAsState()
    val palette = ForkTheme.palette
    return background(if (material.isMaterial) palette.glass else palette.lyricsSurface)
}

private const val HOVER_MS = 170
private const val ROW_HOVER_ALPHA = 0.09f
