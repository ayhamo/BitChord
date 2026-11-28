package com.music.bitchord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.ui.components.LocalForkPcLook
import com.music.bitchord.ui.components.PAGE_GUTTER
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Fork: two PC-only treatments of the shared Explore grid, from BitChord Desktop Revived v1.10.1
 * (`sharedUi/.../ui/screens/ExploreScreen.kt` there: `showSectionHeadings`, `useOldCards`,
 * `OldMoodGenreCard`). Revived added them as parameters to the shared screen; ours come in through
 * composition locals and a flag so `ExploreScreen` keeps one-line hooks, and every one of them is
 * read only under [LocalForkPcLook], which the phone never provides: the phone's Explore is
 * upstream's, whatever the PC's setting says.
 */

/**
 * The PC's Search page sets this around its Explore landing (Revived's `landingContent =
 * ExploreScreen(showSectionHeadings = true)`): each server section — "Moods & moments", "Genres" —
 * gets its own heading, where the Explore page runs them together as one grid.
 */
val LocalForkExploreSectionHeadings = staticCompositionLocalOf { false }

/**
 * Rows drawn at the head of the Explore list, before the panels and the grid. The PC's Search
 * landing puts the recent searches here, so they stay reachable once Explore's grid fills the
 * page under the empty field (Revived's landing drops them; ours keeps them above the grid).
 */
val LocalForkExploreHeader = compositionLocalOf<(LazyListScope.() -> Unit)?> { null }

/**
 * "Use old Explore cards" (Revived's `DesktopAppearanceSettings.useOldExploreCards`). The PC's
 * settings write it; nothing on the phone does, and [forkOldExploreCards] ignores it there anyway.
 */
object ForkExploreCards {
    val old = MutableStateFlow(false)
}

/** True where the v1.7 cards are drawn: the PC, with the setting on. */
@Composable
internal fun forkOldExploreCards(): Boolean =
    LocalForkPcLook.current && ForkExploreCards.old.collectAsState().value

/**
 * Lazy-list keys of [forkSectionedMoods], by position. They were made from the section's title and
 * a row's first card, and the server can send two sections of one title, a blank one, or the same
 * card heading a row in two sections: a repeated key throws in LazyColumn and took the Search page
 * down (audit 2026-11-28). The index makes each unique; the title stays for readability.
 */
internal fun forkMoodSectionKey(sectionIndex: Int, title: String): String = "fork:mood-section:$sectionIndex:$title"

internal fun forkMoodRowKey(sectionIndex: Int, rowIndex: Int): String = "fork:mood-row:$sectionIndex:$rowIndex"

/** Revived's sectioned grid: a heading per section, then its cards in rows of [columns]. */
internal fun LazyListScope.forkSectionedMoods(
    sections: List<MoodGenreSection>,
    columns: Int,
    onCategoryClick: (MoodGenre) -> Unit,
) {
    sections.forEachIndexed { sectionIndex, section ->
        item(key = forkMoodSectionKey(sectionIndex, section.title)) {
            // Revived's compact (desktop) heading: titleLarge, bold, 14 dp above and 10 dp below.
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = PAGE_GUTTER, end = PAGE_GUTTER, top = 14.dp, bottom = 10.dp),
            )
        }
        val rows = section.items.distinctBy { it.browseId to it.params }.chunked(columns)
        itemsIndexed(rows, key = { rowIndex, _ -> forkMoodRowKey(sectionIndex, rowIndex) }) { _, row ->
            MoodGenreRow(row = row, columns = columns, onCategoryClick = onCategoryClick)
        }
    }
}

private val FORK_OLD_CARD_SHAPE = RoundedCornerShape(18.dp)

/** v1.7 used an 82 dp sleeve in a 100 dp card. */
private const val FORK_OLD_ARTWORK_FRACTION = .82f

/**
 * Revived's `OldMoodGenreCard`: the v1.7 card, one uninterrupted gradient with a cropped, tilted
 * sleeve in the lower right. Same size, corners and click as the modern card, so switching the
 * setting only changes the drawing and never reloads the feed.
 */
@Composable
internal fun ForkOldMoodGenreCard(
    item: MoodGenre,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = forkOldMoodColor(item.title)
    Box(
        modifier = modifier
            .aspectRatio(MOOD_CARD_ASPECT)
            .clip(FORK_OLD_CARD_SHAPE)
            .background(
                Brush.linearGradient(
                    listOf(color, color.copy(red = color.red * .68f, green = color.green * .68f, blue = color.blue * .68f)),
                ),
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Scale v1.7's proportion with the responsive card height rather than a fixed dp.
            val artworkSize = (maxHeight + 24.dp) * FORK_OLD_ARTWORK_FRACTION
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 10.dp, y = 12.dp)
                    .size(artworkSize)
                    .graphicsLayer { rotationZ = 16f }
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.White.copy(alpha = .22f)),
            ) {
                item.thumbnailUrl?.let { artwork ->
                    AsyncImage(
                        model = artwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).padding(end = 48.dp),
        )
    }
}

/** v1.7's own palette, independent of the server's stripe colours. */
private fun forkOldMoodColor(title: String): Color = when ((title.hashCode() and Int.MAX_VALUE) % 8) {
    0 -> Color(0xFFE64A19)
    1 -> Color(0xFFEC0B65)
    2 -> Color(0xFF8664AC)
    3 -> Color(0xFF6B4EFF)
    4 -> Color(0xFFBE6100)
    5 -> Color(0xFF233C78)
    6 -> Color(0xFF4D97E5)
    else -> Color(0xFFAA267E)
}
