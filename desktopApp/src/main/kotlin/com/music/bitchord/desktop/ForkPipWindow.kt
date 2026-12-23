package com.music.bitchord.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import bitchord.desktopapp.generated.resources.Res
import bitchord.desktopapp.generated.resources.logo
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.player.FullArtworkBlurBackdrop
import com.music.bitchord.ui.player.rememberFullArtworkBlurImage
import java.awt.EventQueue
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource

/**
 * The picture-in-picture window (fork; ported from BitChord Desktop Revived v1.10.1
 * `DesktopPipWindow.kt` and `DesktopPipUi.kt`). See [ForkPip] for how it reaches the app.
 *
 * Kept from Revived: a decorated, resizable frame with a native minimum ([ForkPipGeometry]), its
 * place remembered and put back on a monitor that still exists, Escape returning to the main
 * window, Space playing and pausing once per press (a held key's repeats ignored), always-on-top
 * and lyrics toggles, and the composition dropped while minimized.
 *
 * Left out, as our app has no counterpart for them: the X11 scale override and its logging, the
 * Automix ambient layer and overlay, the music-video surface in the cover, and Revived's lyric
 * clock (`rememberFloatingLyricsClock`); the playhead here is the engine's last reading carried
 * forward on the frame clock while playing, which is what that clock does for a line display.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun ForkPipWindow(controller: ForkPipController, session: ForkPipSession) {
    val preferences by ForkPipSettings.state.collectAsState()
    val reduceBlur by DesktopAppearanceSettings.reduceDynamicBlur.collectAsState()
    val reduceAnimation by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val raise by controller.raise.collectAsState()
    val engine by session.engine.collectAsState()
    var spaceHeld by remember { mutableStateOf(false) }
    val escape = remember { ForkPipEscape() }
    val initial = remember { ForkPipGeometry.restore(preferences.bounds, ForkPipGeometry.screens()) }
    val state = rememberWindowState(
        position = WindowPosition.Absolute(initial.x.dp, initial.y.dp),
        width = initial.width.dp,
        height = initial.height.dp,
    )
    val pinSupported = remember { runCatching { Toolkit.getDefaultToolkit().isAlwaysOnTopSupported }.getOrDefault(false) }

    val song by remember(session) { derivedStateOf { session.song() } }
    val lyrics = rememberForkPipLyrics(song, engine.durationMs.takeIf { engine.song?.videoId == song?.videoId } ?: 0L)
    val presentation = ForkPipState(
        song = song,
        playing = engine.isPlaying,
        loading = engine.isLoading,
        buffering = engine.awaitingAudio,
        durationMs = engine.durationMs,
        previous = session.hasPrevious(),
        next = song != null,
        controlsLocked = session.controlsLocked(),
        lyricsTrack = lyrics.track,
        lyrics = lyrics.lines,
        lyricsLoading = lyrics.loading || (lyrics.track != song?.videoId && session.lyricsLoading()),
        lyricsError = lyrics.error ?: session.lyricsError().takeIf { lyrics.track != song?.videoId },
    )
    val current by rememberUpdatedState(presentation)

    Window(
        onCloseRequest = { controller.close(raise) },
        state = state,
        title = "BitChord · Picture in picture",
        icon = painterResource(Res.drawable.logo),
        undecorated = false,
        transparent = false,
        resizable = true,
        alwaysOnTop = preferences.pinned && pinSupported,
        onPreviewKeyEvent = { event ->
            when {
                // Restored on the release: on the press, main came up and got the release, and its
                // own Escape (DesktopFrame acts on KeyUp) closed the side column, sheet or full screen.
                event.key == Key.Escape -> { if (escape.onKey(event.type)) controller.restore(); true }
                event.key == Key.Spacebar -> {
                    if (event.type == KeyEventType.KeyUp) {
                        spaceHeld = false
                    } else if (event.type == KeyEventType.KeyDown && !spaceHeld) {
                        spaceHeld = true
                        if (!current.controlsLocked && current.song != null) session.onPlayPause()
                    }
                    true
                }
                else -> false
            }
        },
    ) {
        val native = window
        val density = LocalDensity.current.density
        val currentRequest by rememberUpdatedState(raise)
        DisposableEffect(native) {
            updatePipMinimumSize(native, density)
            val listener = object : WindowAdapter() {
                override fun windowLostFocus(event: WindowEvent) { spaceHeld = false; escape.reset() }
            }
            native.addWindowFocusListener(listener)
            onDispose {
                native.removeWindowFocusListener(listener)
                val bounds = native.bounds
                if (bounds.width > 0 && bounds.height > 0 && !state.isMinimized) ForkPipSettings.update {
                    it.copy(bounds = ForkPipBounds(bounds.x, bounds.y, bounds.width, bounds.height))
                }
            }
        }
        // Main is put away only once this window is really showing; six frames without it is a
        // failed open, and main stays (Revived's rule).
        LaunchedEffect(native, raise) {
            repeat(6) {
                withFrameNanos { }
                if (native.isShowing) {
                    updatePipMinimumSize(native, density)
                    controller.windowReady(currentRequest)
                    return@LaunchedEffect
                }
            }
            controller.failed(currentRequest)
        }
        LaunchedEffect(raise) {
            state.isMinimized = false
            EventQueue.invokeLater { native.toFront(); native.requestFocus() }
        }
        LaunchedEffect(state, native) {
            snapshotFlow { state.position to state.size }.debounce(350).collect {
                if (!state.isMinimized) {
                    val bounds = native.bounds
                    ForkPipSettings.update { it.copy(bounds = ForkPipBounds(bounds.x, bounds.y, bounds.width, bounds.height)) }
                }
            }
        }
        MaterialTheme(colorScheme = desktopColorScheme(), typography = MaterialTheme.typography) {
            // Nothing drawn while iconified; playback belongs to the app, not to this window.
            if (!state.isMinimized) {
                val position = rememberForkPipPosition(engine)
                ForkPipUi(
                    state = presentation,
                    positionMs = { position.longValue },
                    preferences = preferences,
                    reduceBlur = reduceBlur,
                    reduceAnimation = reduceAnimation,
                    onRestore = controller::restore,
                    onClose = { controller.close(raise) },
                    onPin = { ForkPipSettings.update { it.copy(pinned = !it.pinned) } },
                    onLyrics = { ForkPipSettings.update { it.copy(lyrics = !it.lyrics) } },
                    onPlayPause = { session.onPlayPause() },
                    onPrevious = { session.onPrevious() },
                    onNext = { session.onNext() },
                    onSeek = { session.onSeek(it) },
                    pinSupported = pinSupported,
                )
            } else {
                Box(Modifier.fillMaxSize())
            }
        }
    }
}

/** The engine's last reading, carried forward on the frame clock while it plays. */
@Composable
private fun rememberForkPipPosition(engine: DesktopPlaybackState): androidx.compose.runtime.MutableLongState {
    val position = remember { mutableLongStateOf(engine.positionMs) }
    val latest by rememberUpdatedState(engine)
    LaunchedEffect(Unit) {
        while (true) {
            val s = latest
            val running = s.isPlaying && !s.awaitingAudio && s.positionSampledAtNanos > 0L
            val ahead = if (running) (System.nanoTime() - s.positionSampledAtNanos) / 1_000_000L else 0L
            val value = (s.positionMs + ahead.coerceAtLeast(0L)).let { if (s.durationMs > 0) it.coerceAtMost(s.durationMs) else it }
            if (value != position.longValue) position.longValue = value
            if (running) withFrameNanos { } else delay(200)
        }
    }
    return position
}

private class ForkPipLyrics(val track: String?, val lines: List<LyricLine>?, val loading: Boolean, val error: String?)

/**
 * The main window's lyrics when they are for [song]; otherwise, after 1.5 s, the mini window's own
 * lookup (cached by [DesktopLyricsClient] when main already asked). See [ForkPip].
 */
@Composable
private fun rememberForkPipLyrics(song: Song?, durationMs: Long): ForkPipLyrics {
    val (mainTrack, mainLines) = ForkPip.mainLyrics
    val id = song?.videoId
    val fromMain = id != null && mainTrack == id && mainLines != null
    val own by produceState<ForkPipLyrics?>(null, id, fromMain) {
        value = null
        if (song == null || fromMain) return@produceState
        delay(1_500)
        value = ForkPipLyrics(song.videoId, null, true, null)
        val length = durationMs.takeIf { it > 0 } ?: song.durationMillis()
        val result = withContext(Dispatchers.IO) { DesktopLyricsClient.lookup(song, length) }
        value = result.fold(
            onSuccess = { ForkPipLyrics(song.videoId, it.lines, false, null) },
            onFailure = { ForkPipLyrics(song.videoId, null, false, it.message ?: "Lyrics unavailable") },
        )
    }
    return when {
        fromMain -> ForkPipLyrics(id, mainLines, false, null)
        own != null -> own!!
        else -> ForkPipLyrics(null, null, id != null, null)
    }
}

@Composable
internal fun ForkPipUi(
    state: ForkPipState,
    positionMs: () -> Long,
    preferences: ForkPipPreferences,
    reduceBlur: Boolean,
    reduceAnimation: Boolean,
    onRestore: () -> Unit,
    onClose: () -> Unit,
    onPin: () -> Unit,
    onLyrics: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    pinSupported: Boolean = true,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF101012)).testTag("pip-root")) {
        val layout = ForkPipLayout.at(maxWidth.value, maxHeight.value)
        val url = state.song?.thumbnailUrl
        val art by produceState<ImageBitmap?>(null, url) {
            value = if (url == null) null else withContext(Dispatchers.IO) { ForkArtworkSource.load(url, CARD_ART_PX) /* a converted video's sddefault may not exist */ }
        }
        // Reduce dynamic blur asks for no blur pass at all, not a hidden one.
        if (!reduceBlur) {
            FullArtworkBlurBackdrop(rememberFullArtworkBlurImage(url, ForkArtworkSource.BLUR_PX, prepare = true), Modifier.fillMaxSize())
        }
        CompositionLocalProvider(
            LocalContentColor provides Color.White,
            LocalMinimumInteractiveComponentSize provides 0.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(layout.padding.dp), verticalArrangement = Arrangement.spacedBy(layout.gap.dp)) {
                Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "BitChord", fontWeight = FontWeight.SemiBold, fontSize = 11.sp,
                        color = Color.White.copy(alpha = .6f), modifier = Modifier.weight(1f), maxLines = 1,
                    )
                    PipAction("Return to main window", DesktopIcons.Navigation.OpenInNew, onRestore)
                    PipAction(
                        if (preferences.pinned) "Disable always on top" else "Always on top", DesktopIcons.Actions.Pin,
                        onPin, selected = preferences.pinned, enabled = pinSupported,
                    )
                    PipAction(if (preferences.lyrics) "Hide lyrics" else "Show lyrics", DesktopIcons.Player.Lyrics, onLyrics, selected = preferences.lyrics)
                    PipAction("Close picture in picture", DesktopIcons.Actions.Close, onClose)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val bodyWidth = maxWidth
                    val bodyHeight = maxHeight
                    if (layout.sideBySide) {
                        Row(
                            Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy((layout.gap * 2).dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val width = minOf(bodyWidth * .36f, bodyHeight, 240.dp)
                            PipCover(art, Modifier.width(width).aspectRatio(1f))
                            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(layout.gap.dp)) {
                                PipMetadata(state, layout)
                                if (preferences.lyrics) PipLyrics(state, positionMs, layout.lyricSp, reduceAnimation, Modifier.weight(1f).fillMaxWidth())
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(layout.gap.dp)) {
                            val height = minOf(bodyHeight * (if (preferences.lyrics) .48f else .9f), bodyWidth * .32f, 144.dp)
                            Row(
                                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy((layout.gap * 2).dp),
                            ) {
                                PipCover(art, Modifier.size(height))
                                Box(Modifier.weight(1f)) { PipMetadata(state, layout) }
                            }
                            if (preferences.lyrics) PipLyrics(state, positionMs, layout.lyricSp, reduceAnimation, Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
                PipProgress(state, positionMs, onSeek)
                Row(
                    Modifier.fillMaxWidth().height(layout.transport.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    val previous = state.previous && !state.controlsLocked
                    IconButton(onClick = onPrevious, enabled = previous, modifier = Modifier.size(layout.transport.dp).testTag("pip-previous")) {
                        Icon(DesktopIcons.Player.FastRewind, "Previous", tint = Color.White.copy(alpha = if (previous) 1f else .3f), modifier = Modifier.size(23.dp))
                    }
                    Spacer(Modifier.width(layout.gap.dp * 3))
                    FilledIconButton(
                        onClick = onPlayPause, enabled = state.song != null && !state.controlsLocked,
                        modifier = Modifier.size(layout.transport.dp).testTag("pip-play"),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White.copy(alpha = .17f), contentColor = Color.White),
                    ) {
                        if (state.loading || state.buffering) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            Icon(
                                if (state.playing) DesktopIcons.Player.Pause else DesktopIcons.Player.Play,
                                if (state.playing) "Pause" else "Play", modifier = Modifier.size(23.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(layout.gap.dp * 3))
                    val next = state.next && !state.controlsLocked
                    IconButton(onClick = onNext, enabled = next, modifier = Modifier.size(layout.transport.dp).testTag("pip-next")) {
                        Icon(DesktopIcons.Player.FastForward, "Next", tint = Color.White.copy(alpha = if (next) 1f else .3f), modifier = Modifier.size(23.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PipCover(image: ImageBitmap?, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = .06f)).testTag("pip-cover")) {
        if (image != null) Image(BitmapPainter(image), "Current artwork", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun PipMetadata(state: ForkPipState, layout: ForkPipLayout) {
    Column {
        Text(
            state.song?.title ?: "Nothing playing", fontWeight = FontWeight.Bold, fontSize = layout.titleSp.sp,
            lineHeight = (layout.titleSp * 1.22f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("pip-title"),
        )
        Text(
            state.song?.artist ?: "Choose a song in BitChord", color = Color.White.copy(alpha = .65f),
            fontSize = (layout.titleSp * .76f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PipAction(label: String, icon: ImageVector, onClick: () -> Unit, selected: Boolean = false, enabled: Boolean = true) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState(), focusable = false,
    ) {
        IconButton(onClick, enabled = enabled, modifier = Modifier.size(28.dp)) {
            Icon(icon, label, tint = Color.White.copy(alpha = if (!enabled) .25f else if (selected) 1f else .55f), modifier = Modifier.size(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PipProgress(state: ForkPipState, positionMs: () -> Long, onSeek: (Long) -> Unit) {
    var drag by remember(state.song?.videoId) { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.coerceAtLeast(0)
    // The playhead moves every frame while playing; the bar and the 1 s clock need it four times a
    // second, so only a new quarter-second recomposes this row (audit area 1, item 13). The lyric
    // keeps the per-frame reading through its own derivedStateOf.
    val latestPosition by rememberUpdatedState(positionMs)
    val shownMs by remember { derivedStateOf { latestPosition() / PIP_PROGRESS_STEP_MS * PIP_PROGRESS_STEP_MS } }
    val value = drag ?: if (duration > 0) (shownMs.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
    Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(pipTime((value * duration).toLong()), fontSize = 9.sp, color = Color.White.copy(alpha = .6f), modifier = Modifier.width(34.dp))
        val currentTrack by rememberUpdatedState(state.song?.videoId)
        val gestureTrack = state.song?.videoId
        key(gestureTrack) {
            Slider(
                value, onValueChange = { drag = it }, modifier = Modifier.weight(1f).height(20.dp).testTag("pip-seek"),
                enabled = duration > 0 && !state.controlsLocked,
                // A drag begun on one song never seeks the next one (Revived's rule).
                onValueChangeFinished = {
                    drag?.takeIf { currentTrack == gestureTrack && !state.controlsLocked }?.let { onSeek((it * duration).toLong()) }
                    drag = null
                },
                thumb = { Canvas(Modifier.size(7.dp)) { drawCircle(Color.White) } },
                track = { slider ->
                    Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                        val radius = CornerRadius(size.height / 2)
                        drawRoundRect(Color.White.copy(alpha = .22f), cornerRadius = radius)
                        drawRoundRect(
                            Color.White.copy(alpha = if (state.controlsLocked) .4f else 1f),
                            size = Size(size.width * slider.value.coerceIn(0f, 1f), size.height), cornerRadius = radius,
                        )
                    }
                },
            )
        }
        Text(pipTime(duration), fontSize = 9.sp, color = Color.White.copy(alpha = .6f), modifier = Modifier.width(34.dp).padding(start = 6.dp))
    }
}

/**
 * Escape returns to the main window on its release, not its press (audit area 1, item 4): Revived
 * restores on the press, and the release then reached our main window, whose DesktopFrame handles
 * Escape on KeyUp and closed whatever was open there. The press is consumed here and remembered, so
 * only a press that began in this window restores it.
 */
internal class ForkPipEscape {
    private var pressed = false

    /** True when this event should bring the main window back. */
    fun onKey(type: KeyEventType): Boolean = when (type) {
        KeyEventType.KeyDown -> { pressed = true; false }
        KeyEventType.KeyUp -> pressed.also { pressed = false }
        else -> false
    }

    /** The window lost focus mid-press; its release goes elsewhere. */
    fun reset() { pressed = false }
}

private const val PIP_PROGRESS_STEP_MS = 250L

private fun pipTime(ms: Long) = "${ms.coerceAtLeast(0) / 60000}:${((ms.coerceAtLeast(0) / 1000) % 60).toString().padStart(2, '0')}"

@Composable
private fun PipLyrics(state: ForkPipState, positionMs: () -> Long, fontSize: Float, reduceAnimation: Boolean, modifier: Modifier) {
    val lines = state.currentLyrics()
    val label = when {
        state.song == null -> "Your lyrics appear here"
        state.lyricsTrack != state.song.videoId || state.lyricsLoading -> "Finding lyrics…"
        lines.isNullOrEmpty() -> state.lyricsError ?: "Lyrics unavailable"
        else -> null
    }
    BoxWithConstraints(modifier.testTag("pip-lyrics"), contentAlignment = Alignment.CenterStart) {
        val lyricHeight = maxHeight
        if (label != null) {
            Text(label, color = Color.White.copy(alpha = .6f), fontSize = minOf(fontSize, 16f).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else if (lines != null && lines.none { it.timeMs > 0 }) {
            // Unsynced words: a plain scrolling list.
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(lines) { line -> Text(line.text, fontSize = fontSize.sp, color = Color.White.copy(alpha = .85f)) }
            }
        } else if (lines != null) {
            val selection by remember(lines) { derivedStateOf { forkPipLyricSelection(lines, positionMs()) } }
            val activeLineHeight = with(LocalDensity.current) { (fontSize * 1.15f).sp.toDp() }
            val smallLineHeight = with(LocalDensity.current) { (fontSize * .8f).sp.toDp() }
            val context = when {
                maxHeight >= activeLineHeight * 2 + smallLineHeight * 4 + 28.dp -> 2
                maxHeight >= activeLineHeight * 2 + smallLineHeight * 2 + 14.dp -> 1
                else -> 0
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (context > 0) for (i in (selection.index - context).coerceAtLeast(0) until selection.index.coerceAtLeast(0)) {
                    Text(
                        lines[i].text, fontSize = (fontSize * .66f).sp, lineHeight = (fontSize * .8f).sp,
                        color = Color.White.copy(alpha = .34f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                val activeText = if (selection.instrumental) (if (selection.index < 0) "Intro" else "Instrumental") else lines[selection.index].text
                Crossfade(activeText, animationSpec = tween(if (reduceAnimation) 0 else 160), label = "PiP lyric") { text ->
                    Text(
                        text, fontWeight = FontWeight.Bold, fontSize = fontSize.sp, lineHeight = (fontSize * 1.15f).sp,
                        maxLines = if (lyricHeight < activeLineHeight * 2) 1 else 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("pip-active-lyric"),
                    )
                }
                if (context > 0) for (i in (selection.index + 1).coerceAtLeast(0)..minOf(lines.lastIndex, selection.index + context)) {
                    Text(
                        lines[i].text, fontSize = (fontSize * .66f).sp, lineHeight = (fontSize * .8f).sp,
                        color = Color.White.copy(alpha = .34f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Keeps a 320 x 180 dp client area at any scale; see [ForkPipGeometry.minimumSize]. */
private fun updatePipMinimumSize(window: java.awt.Window, contentDensity: Float) {
    val configuration = window.graphicsConfiguration ?: return
    val workArea = Rectangle(configuration.bounds)
    runCatching { Toolkit.getDefaultToolkit().getScreenInsets(configuration) }.getOrNull()?.let {
        workArea.width -= it.left + it.right
        workArea.height -= it.top + it.bottom
    }
    val transform = configuration.defaultTransform
    val minimum = ForkPipGeometry.minimumSize(contentDensity, transform.scaleX, transform.scaleY, window.insets, workArea)
    if (window.minimumSize != minimum) window.minimumSize = minimum
}
