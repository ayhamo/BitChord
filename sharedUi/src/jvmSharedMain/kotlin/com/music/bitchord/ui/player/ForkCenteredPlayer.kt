package com.music.bitchord.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

/** Revived 1.10.1's caps (CenteredLandscapePlayer.kt): the content row, the sleeve, the controls' narrowest. */
private val FORK_CENTERED_MAX_CONTENT = 1200.dp
private val FORK_CENTERED_MAX_ART = 520.dp
private val FORK_CENTERED_MIN_CONTROLS = 280.dp

/**
 * Room kept under the sleeve for the controls before they are measured at their real width. Ours
 * carry the "Playing from" line, the credits and the volume bar on top of Revived's scrubber and
 * transport, so this is Revived's 238 / 204 dp plus that; the real height wins when it is taller.
 */
private val FORK_CENTERED_RESERVED = 300.dp
private val FORK_CENTERED_RESERVED_COMPACT = 230.dp

private enum class ForkCenteredSlot { Actions, Controls, Artwork, Pane }

/**
 * Fork: Revived 1.10.1's Centered player (#223), PC only ([ForkWideLayout.Centered]).
 *
 * With nothing open, the sleeve and the controls (our [LandscapeMainPane]: caption, credits, lyric
 * strip, scrubber, transport, volume) stack in one column centred in the window, and the lyrics /
 * output / queue row sits under that column. Opening the lyrics or the queue slides the column into
 * the left half of the content row in 360 ms (Revived's tween) while the pane fades in on the right,
 * so it turns into a split view and back.
 *
 * Revived's own column takes header / scrubber / transport as separate slots and puts the lyrics,
 * queue and volume buttons in the window's bottom corners. Upstream's [LandscapePlayerLayout] only
 * hands us `actions` and `mainPane`, and splitting those would mean editing NowPlayingScreen.kt, so
 * the same blocks are stacked whole: the look of the arrangement without a second upstream hook.
 * Geometry follows Revived's `centeredLandscapeGeometry` so the sizes match theirs.
 */
@Composable
internal fun ForkCenteredPlayerColumns(
    pane: PlayerPane,
    compact: Boolean,
    gutter: Dp,
    artwork: @Composable (Modifier) -> Unit,
    actions: @Composable () -> Unit,
    mainPane: @Composable (compact: Boolean) -> Unit,
    lyricsPane: @Composable () -> Unit,
    queuePane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion by PlayerSettings.reduceAnimation.collectAsStateWithLifecycle()
    val paneFraction by updateTransition(pane, label = "forkCenteredPosition").animateFloat(
        transitionSpec = { if (reduceMotion) snap() else tween(360) },
        label = "forkCenteredFraction",
    ) { if (it == PlayerPane.Main) 0f else 1f }
    // The action row's height as last measured in its real slot. Upstream's row is laid out by
    // width (a BoxWithConstraints, so no intrinsics) but its height does not change with it, and
    // the sleeve's size needs that height before the row's width is known.
    val knownActionsHeight = remember { mutableIntStateOf(-1) }

    SubcomposeLayout(
        modifier
            .fillMaxSize()
            // As upstream's LANDSCAPE_HANDLE_STRIP: room for the drag handle.
            .padding(top = 24.dp, bottom = if (compact) 8.dp else 20.dp),
    ) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val contentWidth = minOf(width, FORK_CENTERED_MAX_CONTENT.roundToPx())
        val contentLeft = (width - contentWidth) / 2
        val leftWidth = contentWidth / 2
        val rightWidth = contentWidth - leftWidth
        val inset = gutter.roundToPx().coerceAtMost(minOf(leftWidth, rightWidth) / 2)
        val leftContent = (leftWidth - inset * 2).coerceAtLeast(0)
        val stackGap = (if (compact) 10.dp else 22.dp).roundToPx()
        val rowGap = (if (compact) 8.dp else 16.dp).roundToPx()
        val reserved = (if (compact) FORK_CENTERED_RESERVED_COMPACT else FORK_CENTERED_RESERVED).roundToPx()
        val minControls = FORK_CENTERED_MIN_CONTROLS.roundToPx()

        // The row's height first. A probe slot composed `actions()` a second time on every layout,
        // with its own state and effects (audit area 1, item 14); now only the first pass probes,
        // and later ones use the real slot's last height (the row's height is width-independent).
        val known = knownActionsHeight.intValue
        val actionsHeight = if (known >= 0) known else subcompose("actionsProbe") { Column { actions() } }
            .firstOrNull()
            ?.measure(Constraints(maxWidth = maxOf(minControls, leftContent)))
            ?.height ?: 0
        val stackArea = (height - actionsHeight - rowGap).coerceAtLeast(0)

        val prelimArt = minOf(leftContent, (stackArea - reserved - stackGap).coerceAtLeast(0), FORK_CENTERED_MAX_ART.roundToPx())
        val stackWidth = maxOf(prelimArt, minOf(leftContent, minControls))

        val controls = subcompose(ForkCenteredSlot.Controls) {
            // The one-line lyric folds away while the lyrics are open beside it (Revived's Centered player).
            CompositionLocalProvider(LocalForkLyricStripShown provides (pane != PlayerPane.Lyrics)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) { mainPane(compact) }
            }
        }.single().measure(Constraints(minWidth = stackWidth, maxWidth = stackWidth, maxHeight = stackArea))

        // Revived's geometry: the sleeve takes what the measured controls leave, never past the cap.
        val art = minOf(
            leftContent,
            (stackArea - maxOf(controls.height, reserved) - stackGap).coerceAtLeast(0),
            FORK_CENTERED_MAX_ART.roundToPx(),
        )
        val sleeve = subcompose(ForkCenteredSlot.Artwork) {
            Box { artwork(Modifier.fillMaxSize()) }
        }.single().measure(Constraints.fixed(art, art))

        val row = subcompose(ForkCenteredSlot.Actions) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { actions() }
        }.single().measure(Constraints(minWidth = stackWidth, maxWidth = stackWidth, maxHeight = height))
        // A changed height (a party badge, say) lays out once more with the new one.
        if (row.height != known) knownActionsHeight.intValue = row.height

        val stackHeight = art + stackGap + controls.height + rowGap + row.height
        val stackTop = ((height - stackHeight) / 2).coerceAtLeast(0)
        val centeredX = ((width - stackWidth) / 2).coerceAtLeast(inset)
        val leftX = contentLeft + inset + ((leftContent - stackWidth) / 2).coerceAtLeast(0)
        val stackX = (centeredX + (leftX - centeredX) * paneFraction).roundToInt()

        val side = subcompose(ForkCenteredSlot.Pane) {
            AnimatedContent(
                targetState = pane,
                transitionSpec = {
                    if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None
                    else fadeIn(tween(180, delayMillis = 180)) togetherWith fadeOut(tween(100))
                },
                modifier = Modifier.fillMaxSize(),
                label = "forkCenteredPane",
            ) { shown ->
                // As upstream: the lyric sheet and the queue reach back across PLAYER_GUTTER themselves.
                Box(Modifier.fillMaxSize().padding(horizontal = PLAYER_GUTTER)) {
                    when (shown) {
                        PlayerPane.Main -> Unit
                        // Full height with soft edges and the hover footer (ForkWideLyrics.kt), as Revived's Centered.
                        PlayerPane.Lyrics -> ForkWideLyricsBody(withHeader = false) { lyricsPane() }
                        PlayerPane.Queue -> queuePane()
                    }
                }
            }
        }.single().measure(Constraints.fixed(rightWidth, height))

        layout(width, height) {
            sleeve.placeRelative(stackX + (stackWidth - art) / 2, stackTop)
            controls.placeRelative(stackX, stackTop + art + stackGap)
            row.placeRelative(stackX, stackTop + art + stackGap + controls.height + rowGap)
            if (pane != PlayerPane.Main || paneFraction > 0f) side.placeRelative(contentLeft + leftWidth, 0)
        }
    }
}
