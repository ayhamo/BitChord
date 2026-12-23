package com.music.bitchord.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.open_lyrics
import com.music.bitchord.sharedui.resources.up_next
import org.jetbrains.compose.resources.stringResource

/** Revived's minimum window for its watch layout (NowPlayingScreen: `windowWidth >= 560.dp && windowHeight >= 420.dp`). */
private val FORK_VIDEO_MIN_WIDTH = 560.dp
private val FORK_VIDEO_MIN_HEIGHT = 420.dp

private val FORK_VIDEO_CORNER = RoundedCornerShape(20.dp)

/**
 * Revived's `desktopVideoSidebarWidth` (DesktopMusicVideoLayout.kt, v1.10.1): a narrow window gives the
 * queue 37 % (205-280 dp), a wide one 25 % (300-450 dp).
 */
internal fun forkVideoSidebarWidth(contentWidth: Dp): Dp =
    if (contentWidth < 760.dp) (contentWidth * .37f).coerceIn(205.dp, 280.dp)
    else (contentWidth * .25f).coerceIn(300.dp, 450.dp)

/**
 * Whether the PC's landscape player shows the playing music video in [ForkMusicVideoColumns] (the
 * watch layout) rather than in the sleeve's square. PC only ([forkWidePlayer]), for any of the wide
 * layouts including Classic, and only once the window has Revived's minimum size; the video's own
 * full screen (the corner button) still takes over the whole player as before.
 */
@Composable
internal fun forkVideoWatch(width: Dp, height: Dp): Boolean {
    if (!forkWidePlayer) return false
    val song by ForkWideTrack.song
    val playing = song ?: return false
    return width >= FORK_VIDEO_MIN_WIDTH && height >= FORK_VIDEO_MIN_HEIGHT && showsMusicVideo(playing)
}

/**
 * True inside the PC's watch layout ([ForkMusicVideoColumns] provides it; the phone and every other layout never do).
 * Read by NowPlayingScreen's landscape slots, each in a one-line hook (audit 2026-11-28 area 3 #5, #6): there the
 * video has its own stage beside the open lyrics or queue, so its quality / full-screen corner buttons stay while a
 * panel is open, a click on it no longer closes the panel (that click is the way back from the sleeve's square, which
 * the panel covers in the other layouts), and the always-shown "Up next" queue takes swipes without the queue button.
 */
internal val LocalForkVideoWatch = compositionLocalOf { false }

/**
 * Fork: whether the watch layout is on screen, for the sleeve's paused / scrub shrink, which NowPlayingScreen applies
 * in a `graphicsLayer` block where no CompositionLocal can be read. Written by [ForkMusicVideoColumns] only (PC).
 */
internal object ForkVideoWatchStage {
    var shown by mutableStateOf(false)
}

/**
 * The landscape sleeve's scale ([scale]: the paused or scrubbing shrink, and the dock's travel), or 1 in the watch
 * layout: there the video sits on its own fixed black stage, and shrinking it to 88 % on a pause left a black frame
 * inside the stage (audit 2026-11-28 area 3 #7; Revived's DesktopMusicVideoLayout does not shrink its video).
 */
internal fun forkVideoArtScale(scale: Float): Float = if (ForkVideoWatchStage.shown) 1f else scale

/**
 * Fork: Revived v1.10.1's music-video watch layout (DesktopMusicVideoLayout.kt, PC only), built from
 * the landscape player's own slots so NowPlayingScreen needs no second video branch.
 *
 * Left: the video on a black 20 dp-rounded stage filling the width and what height the controls leave
 * (the sleeve slot, which draws our MusicVideoSurface letterboxed, its quality/full-screen corner
 * buttons and the loading backdrop), and under it the credits, lyric line, scrubber, transport and
 * volume ([LandscapeMainPane], kept whole: Revived lays them in one strip, which would need the slot
 * split apart in NowPlayingScreen). Right: a sidebar ([forkVideoSidebarWidth]) on a dark glass card
 * with "Up next" and the queue, or the lyrics while they are open, and the lyrics / output / queue row
 * at its foot. The backdrop is darkened by 55 % as Revived's is, so the video is the brightest thing.
 */
@Composable
internal fun ForkMusicVideoColumns(
    pane: PlayerPane,
    compact: Boolean,
    artwork: @Composable (Modifier) -> Unit,
    actions: @Composable () -> Unit,
    mainPane: @Composable (compact: Boolean) -> Unit,
    lyricsPane: @Composable () -> Unit,
    queuePane: @Composable () -> Unit,
) {
    DisposableEffect(Unit) {
        ForkVideoWatchStage.shown = true
        onDispose { ForkVideoWatchStage.shown = false }
    }
    CompositionLocalProvider(LocalForkVideoWatch provides true) { ForkMusicVideoStage(pane, compact, artwork, actions, mainPane, lyricsPane, queuePane) }
}

@Composable
private fun ForkMusicVideoStage(
    pane: PlayerPane,
    compact: Boolean,
    artwork: @Composable (Modifier) -> Unit,
    actions: @Composable () -> Unit,
    mainPane: @Composable (compact: Boolean) -> Unit,
    lyricsPane: @Composable () -> Unit,
    queuePane: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)))
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                // 24 dp of it is upstream's LANDSCAPE_HANDLE_STRIP, room for the drag handle.
                .padding(start = 14.dp, end = 14.dp, top = 36.dp, bottom = 12.dp),
        ) {
            val sidebar = forkVideoSidebarWidth(maxWidth)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(FORK_VIDEO_CORNER)
                            .background(Color.Black)
                            .border(1.dp, Color.White.copy(alpha = .08f), FORK_VIDEO_CORNER),
                        contentAlignment = Alignment.Center,
                    ) { artwork(Modifier.fillMaxSize()) }
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { mainPane(compact) }
                }
                Column(
                    Modifier
                        .width(sidebar)
                        .fillMaxHeight()
                        .clip(FORK_VIDEO_CORNER)
                        .background(Color.Black.copy(alpha = .28f))
                        .border(1.dp, Color.White.copy(alpha = .08f), FORK_VIDEO_CORNER),
                ) {
                    val lyrics = pane == PlayerPane.Lyrics
                    Text(
                        stringResource(if (lyrics) Res.string.open_lyrics else Res.string.up_next),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                    )
                    // As upstream's panes: the queue and the lyric sheet reach back across PLAYER_GUTTER themselves.
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = PLAYER_GUTTER)) {
                        if (lyrics) ForkWideLyricsBody(withHeader = false) { lyricsPane() } else queuePane()
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) { actions() }
                }
            }
        }
    }
}
