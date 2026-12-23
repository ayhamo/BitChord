package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.StateFlow

/**
 * The live app the mini window reads (fork; Revived v1.10.1 `DesktopPipSession`). Lambdas, not
 * values: they read the main window's snapshot state when called, so the mini window follows a
 * skip even while the hidden main window is not recomposing. The playhead comes off the engine's
 * own flow for the same reason.
 */
internal class ForkPipSession(
    var song: () -> Song?,
    var engine: StateFlow<DesktopPlaybackState>,
    var hasPrevious: () -> Boolean,
    var controlsLocked: () -> Boolean,
    var lyricsLoading: () -> Boolean,
    var lyricsError: () -> String?,
    var onPlayPause: () -> Unit,
    var onPrevious: () -> Unit,
    var onNext: () -> Unit,
    var onSeek: (Long) -> Unit,
)

/**
 * Picture in picture: a small always-on-top window with the cover, the current lyric line, a seek
 * bar and the transport, while the main window is put away (fork; ported from BitChord Desktop
 * Revived v1.10.1: `DesktopPipController`, `DesktopPipHost`, `DesktopPipWindow`, `DesktopPipUi`,
 * and the PiP part of `DesktopBackgroundPlaybackHost.kt:28`).
 *
 * What differs from Revived and why:
 * - Revived runs playback in a `DesktopBackgroundPlaybackHost` composition outside the main window
 *   and hands PiP a session from there. Ours plays from the main window's composition, so the
 *   session is published from there ([Publish], one hook line in DesktopApp.kt) and the window is
 *   mounted beside the main Window in Main.kt ([HostWindow]): a window composed inside another
 *   stops with it when that one is hidden.
 * - Main is hidden through [hidesMain], which Main.kt's `visible` reads, not through
 *   DesktopWindowVisibility's own flag, so closing the mini window shows main again exactly as it
 *   was (see [ForkPipController]).
 * - Lyrics: the main window's lookup, tagged with the song it was found for. When it does not
 *   belong to the song shown for a while (the hidden main window does not recompose, so its lookup
 *   does not restart on a skip), the mini window asks [DesktopLyricsClient] itself, which answers
 *   from its cache when main already looked.
 *
 * Reachable from: the player's song menu ("Picture in picture"), Ctrl+Shift+P, and
 * [toggle] for the capsule's button.
 */
internal object ForkPip {
    /** True while the mini window stands in for the main window; Main.kt's `visible` reads it. */
    var hidesMain by mutableStateOf(false)
        private set

    val controller = ForkPipController(
        hideMain = { DesktopWindowMode.exit(); hidesMain = true; ForkShortcuts.resetHeld() }, // the main window loses the keyboard mid-press (ForkShortcuts.resetHeld)
        releaseMain = { hidesMain = false },
        restoreMain = { hidesMain = false; DesktopWindowVisibility.show() },
    )

    /** Whether the mini window is open. */
    val open: StateFlow<Boolean> get() = controller.open

    internal var session by mutableStateOf<ForkPipSession?>(null)
        private set

    /** The main window's lyrics and the song they were found for; see [Publish]. */
    internal var mainLyrics by mutableStateOf<Pair<String?, List<LyricLine>?>>(null to null)
        private set

    /** Opens the mini window, or brings main back when it is open. */
    fun toggle() {
        if (controller.open.value) controller.restore() else show()
    }

    fun show() {
        if (session?.song?.invoke() == null) return
        controller.show()
    }

    /** DesktopWindowVisibility.show(): main came back from the tray or a second start. */
    fun mainShown() {
        controller.mainShown()
        hidesMain = false
    }

    /** DesktopWindowVisibility.onCloseRequest() put the window in the tray. */
    fun onClosedToTray() {
        if (ForkPipSettings.state.value.onClose) show()
    }

    /**
     * Called by the main window's composition. [lyrics] is the object the main lookup produced; the
     * song it belongs to is taken when that object changes, so a skip seen before the new lookup
     * resets it never pairs the old words with the new song.
     */
    @Composable
    fun Publish(
        song: () -> Song?,
        lyrics: DesktopLyrics?,
        engine: StateFlow<DesktopPlaybackState>,
        hasPrevious: () -> Boolean,
        lyricsLoading: () -> Boolean,
        lyricsError: () -> String?,
        onPlayPause: () -> Unit,
        onPrevious: () -> Unit,
        onNext: () -> Unit,
        onSeek: (Long) -> Unit,
    ) {
        val track = remember(lyrics) { song()?.videoId }
        SideEffect {
            // By identity: a deep compare of every line on each main recomposition is wasted work.
            if (mainLyrics.first != track || mainLyrics.second !== lyrics?.lines) mainLyrics = track to lyrics?.lines
            // One session for the window's life; its plain fields take this composition's callbacks
            // without a snapshot write, so a main recomposition does not recompose the mini window.
            val held = session ?: ForkPipSession(song, engine, hasPrevious, { DesktopListenTogether.state.value.controlsLocked },
                lyricsLoading, lyricsError, onPlayPause, onPrevious, onNext, onSeek).also { session = it }
            held.song = song; held.engine = engine; held.hasPrevious = hasPrevious
            held.lyricsLoading = lyricsLoading; held.lyricsError = lyricsError
            held.onPlayPause = onPlayPause; held.onPrevious = onPrevious; held.onNext = onNext; held.onSeek = onSeek
        }
    }

    /** Mounted in Main.kt's application, beside (not inside) the main Window. */
    @Composable
    fun HostWindow() {
        val current = session ?: return
        val isOpen by controller.open.collectAsState()
        if (!isOpen) return
        ForkPipWindow(controller, current)
    }
}
