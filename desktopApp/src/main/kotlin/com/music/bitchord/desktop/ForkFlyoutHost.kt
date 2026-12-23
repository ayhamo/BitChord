package com.music.bitchord.desktop

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

private val LocalForkFlyouts = staticCompositionLocalOf<ForkFlyoutState?> { null }

/**
 * The window's Escape stack and focus restore (fork, restyle phase b; ported from BitChord Desktop
 * Revived 1.10.0's `DesktopFlyoutHost.kt`).
 *
 * Mounted in Main.kt around the whole app, as Revived does, so its preview handler runs before
 * [DesktopFrame]'s: a flyout's Escape cannot also close the player beneath. It adds no native popup
 * and no focus target of its own. Focus is only put back when a flyout closed and nothing else holds
 * it, onto [ForkFlyoutState.restoreTarget] when the frame mounted one, else the app's first focusable.
 */
@Composable
internal fun ForkFlyoutHost(content: @Composable () -> Unit) {
    val state = remember { ForkFlyoutState() }
    val root = remember { FocusRequester() }
    var rootHasFocus by remember { mutableStateOf(false) }
    val currentRootHasFocus by rememberUpdatedState(rootHasFocus)
    val windowInfo = LocalWindowInfo.current
    val snapshot by state.snapshot.collectAsState()
    var restoredRevision by remember { mutableStateOf(0L) }

    LaunchedEffect(windowInfo.isWindowFocused) {
        if (!windowInfo.isWindowFocused) state.cancelPendingEscape()
    }
    LaunchedEffect(snapshot.revision, windowInfo.isWindowFocused, rootHasFocus) {
        if (snapshot.count != 0 || snapshot.closedRevision <= restoredRevision || !windowInfo.isWindowFocused) {
            return@LaunchedEffect
        }
        val expectedRevision = snapshot.revision
        repeat(3) {
            withFrameNanos { }
            if (!windowInfo.isWindowFocused || state.snapshot.value.revision != expectedRevision) {
                return@LaunchedEffect
            }
            // Preserve a real editor or another focused control. Only repair missing focus.
            val target = state.restoreTarget ?: root
            if (currentRootHasFocus || runCatching { target.requestFocus() }.getOrDefault(false)) {
                restoredRevision = snapshot.closedRevision
                return@LaunchedEffect
            }
        }
    }

    CompositionLocalProvider(LocalForkFlyouts provides state) {
        Box(
            Modifier.fillMaxSize()
                .focusRequester(root)
                .onFocusChanged { rootHasFocus = it.hasFocus }
                .onPreviewKeyEvent { event ->
                    when (event.type) {
                        KeyEventType.KeyDown -> state.handle(event.key.nativeKeyCode, pressed = true)
                        KeyEventType.KeyUp -> state.handle(event.key.nativeKeyCode, pressed = false)
                        else -> false
                    }
                },
        ) {
            content()
        }
    }
}

/** This window's flyout stack, for a reader outside it (ForkShortcutsOverlay); null outside a host. */
@Composable
internal fun currentForkFlyouts(): ForkFlyoutState? = LocalForkFlyouts.current

/**
 * Puts a flyout on the Escape stack for as long as it is composed. Null [onDismiss] is an Escape
 * barrier; [delegateEscape] leaves Escape to the flyout's own router (Quick Search).
 */
@Composable
internal fun ForkRegisterFlyout(
    layer: ForkFlyoutLayer,
    onDismiss: (() -> Unit)? = null,
    delegateEscape: Boolean = false,
) {
    val state = LocalForkFlyouts.current
    val token = remember { Any() }
    val currentDismiss by rememberUpdatedState(onDismiss)
    DisposableEffect(state, token, layer, delegateEscape, onDismiss != null) {
        state?.register(
            token = token,
            layer = layer,
            delegateEscape = delegateEscape,
            onDismiss = if (onDismiss == null) null else { { currentDismiss?.invoke() } },
        )
        onDispose { state?.unregister(token) }
    }
}

/**
 * An empty focus target inside DesktopFrame (mounted with the menu portal) that focus returns to
 * when a menu or Quick Search closes, so the frame's key handler still sees the keyboard.
 */
@Composable
internal fun ForkFlyoutFocusSink() {
    val state = LocalForkFlyouts.current ?: return
    val sink = remember { FocusRequester() }
    DisposableEffect(state, sink) {
        state.restoreTarget = sink
        onDispose { if (state.restoreTarget === sink) state.restoreTarget = null }
    }
    Box(Modifier.size(0.dp).focusRequester(sink).focusable())
}
