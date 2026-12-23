package com.music.bitchord.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize

/**
 * Fork: upstream's [FloatingBarsTapGuard] (dcfecfcb) held to the floating bars' own bounds.
 *
 * Upstream's guard is a dead strip across the whole width of the screen, as tall as the bars plus
 * 8 dp, so a thumb that misses a tab or the mini player lands on nothing instead of on a row passing
 * under the bars. In portrait that strip is the bars' width anyway. In landscape it is not: the bars
 * are capped at [FLOATING_BAR_MAX_WIDTH] (440 dp) and centred, while the strip ran to both edges and
 * covered about 38% of a 1080 px tall screen. Settings' search results under it couldn't be tapped at
 * all: the list is short, so it can't scroll the rows clear of it (seen on the emulator, 2026-11-28).
 *
 * The owner's fix: the guard is the bars' own box, the Column holding the mini player pill and the tab
 * pill, both capped at the same width and aligned to the same edge, so it is centred and sized as they
 * are. The protection upstream wrote it for stays where the bars are: the gap between the two pills,
 * the gutters beside them, the lift and gesture inset under the tab pill are still dead, so a near miss
 * on the bars still plays nothing. Beyond the bars the page takes its touches again, the 8 dp above
 * them included.
 *
 * [barsHeight] is read in layout only, as upstream's: the glass bar changes height on every frame of
 * its fold, and read in composition that would recompose the app root with it.
 */
@Composable
fun ForkFloatingBarsTapGuard(
    barsHeight: () -> Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .layout { measurable, constraints ->
                val size = ForkTapGuard.size(
                    maxWidthPx = constraints.maxWidth,
                    maxHeightPx = constraints.maxHeight,
                    barsMaxWidthPx = FLOATING_BAR_MAX_WIDTH.roundToPx(),
                    barsHeightPx = barsHeight(),
                )
                val placeable = measurable.measure(Constraints.fixed(size.width, size.height))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .pointerInput(Unit) {
                // As upstream's: being hit is what keeps the page underneath from being hit, and
                // consuming keeps anything above it in the tree from reading a tap out of it.
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
    )
}

/** The guard's size, apart from Compose so it can be tested. */
internal object ForkTapGuard {

    /**
     * The guard for bars [barsHeightPx] tall in a parent [maxWidthPx] x [maxHeightPx]: as wide as the
     * bars' Column (the parent's width capped at [barsMaxWidthPx], the Column's `widthIn(max)` and
     * `fillMaxWidth`) and as tall as it, nothing added. Nothing while no bar has reported a height.
     */
    fun size(maxWidthPx: Int, maxHeightPx: Int, barsMaxWidthPx: Int, barsHeightPx: Int): IntSize {
        if (barsHeightPx <= 0) return IntSize(0, 0)
        return IntSize(minOf(maxWidthPx, barsMaxWidthPx).coerceAtLeast(0), minOf(barsHeightPx, maxHeightPx))
    }
}
