package com.music.bitchord.desktop

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.awaitCancellation
import java.awt.EventQueue
import java.awt.Window
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Fork: Windows 11's snap layouts on the window's Maximize button (Desktop Revived v1.10.1, #221).
 *
 * Windows offers the layouts flyout only over a button the window reports as HTMAXBUTTON, and this
 * window's buttons are Compose drawings in its client area, so hovering them showed nothing. Revived
 * replaced its caption with Windows-style buttons at the top right and a native hit test; this fork
 * keeps its own traffic lights where they are and has `fork_native_caption.cpp` answer HTMAXBUTTON
 * over the green dot instead (or over the Windows-style Maximize button when Appearance > Window
 * buttons asks for those, ForkWindowButtons.kt: same hook, same label). The rest of #221 is here already: window_jni.cpp gives Compose the
 * whole window, hit-tests the resize border, and hands caption drags to the system (Aero Snap).
 *
 * Compose arms the native side while its own hit test has the pointer on the dot, so anything drawn
 * over it — the player sheet, a dialog, a menu — keeps the dot unreachable, as it keeps its clicks
 * today. Once Windows treats the dot as non-client, Compose no longer sees the pointer there; the
 * native side reports that hold back through [onNativeHover] and the dot keeps its glyph.
 *
 * Mica and Acrylic are untouched: nothing here changes the frame, the client area or the styles.
 */
internal object ForkNativeCaption {

    private val available: Boolean by lazy {
        DesktopPlatform.isWindows &&
            runCatching { DesktopAnalysisRuntime.loadNative(LIBRARY) }
                .onFailure { DesktopTrackLog.log("native caption unavailable: ${it.message}") }
                .isSuccess
    }

    @Volatile
    private var attached = false

    /** The button that last armed the native side; another one's release must not disarm it. */
    private var owner: Any? = null

    /**
     * Puts the native hit test on the window. Only after [DesktopWindowsFrame.install] succeeded:
     * this subclass must sit above window_jni.cpp's frame procedure, never beneath it.
     */
    fun attach(window: Window) {
        if (!available || attached) return
        val handle = runCatching { Native.getWindowPointer(window) }.getOrNull()
            ?.let { Pointer.nativeValue(it) }
            ?.takeIf { it != 0L } ?: return
        attached = runCatching { nativeAttach(handle) }.getOrElse {
            DesktopTrackLog.log("native caption attach failed: ${it.message}")
            false
        }
        if (!attached) DesktopTrackLog.log("native caption not attached")
    }

    /** Whether Windows holds the pointer on the Maximize button, out of Compose's sight. */
    var nativeHover by mutableStateOf(false)
        private set

    @JvmStatic
    fun onNativeHover(on: Boolean) {
        // From the window's own thread, inside a hit test: only queued from here.
        EventQueue.invokeLater { nativeHover = on }
    }

    internal fun arm(from: Any, on: Boolean, bounds: Rect) {
        if (!attached) return
        if (on) owner = from else if (owner !== from) return
        // Not in the borderless full screen: SC_MAXIMIZE would maximize the popup itself, the
        // state Main.kt's toggleMaximize leaves full screen to avoid.
        val armed = on && !DesktopWindowsFrame.fullscreenActive
        val rect = nativeRect(bounds)
        runCatching { nativeArm(armed, rect[0], rect[1], rect[2], rect[3]) }
    }

    internal fun release(from: Any) {
        if (owner !== from) return
        owner = null
        if (attached) runCatching { nativeArm(false, 0, 0, 0, 0) }
    }

    /**
     * Client pixels, rounded outward so the whole dot answers; an empty or unplaced box gives an
     * empty rectangle, which the native side never takes for the button.
     */
    internal fun nativeRect(bounds: Rect): IntArray =
        if (bounds.isEmpty || !bounds.isFinite) {
            intArrayOf(0, 0, 0, 0)
        } else {
            intArrayOf(
                floor(bounds.left).toInt(),
                floor(bounds.top).toInt(),
                ceil(bounds.right).toInt(),
                ceil(bounds.bottom).toInt(),
            )
        }

    /** Only the green dot: Windows' layouts hang off Maximize, and the other two work as they are. */
    internal fun isMaximizeButton(label: String): Boolean = label == "Maximize" || label == "Restore"

    @JvmStatic
    private external fun nativeAttach(handle: Long): Boolean

    @JvmStatic
    private external fun nativeArm(on: Boolean, left: Int, top: Int, right: Int, bottom: Int)

    private const val LIBRARY = "bitchord_window"
}

/**
 * Fork hook on DesktopWindowChrome's caption button: on the Maximize dot, reports where it is and
 * whether Compose has the pointer on it, and holds [interaction]'s hover while Windows has the
 * pointer instead. Watches its own hover source, so the hold it adds is never read back as the
 * pointer being there. Anything but the Maximize dot on Windows passes through unchanged.
 */
@Composable
internal fun Modifier.forkNativeCaption(label: String, interaction: MutableInteractionSource): Modifier {
    if (!DesktopPlatform.isWindows || !ForkNativeCaption.isMaximizeButton(label)) return this
    val token = remember { Any() }
    val pointer = remember { MutableInteractionSource() }
    val pointerOn by pointer.collectIsHoveredAsState()
    var bounds by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(pointerOn, bounds) { ForkNativeCaption.arm(token, pointerOn, bounds) }
    DisposableEffect(Unit) { onDispose { ForkNativeCaption.release(token) } }
    val held = ForkNativeCaption.nativeHover
    LaunchedEffect(held) {
        if (!held) return@LaunchedEffect
        val enter = HoverInteraction.Enter()
        interaction.emit(enter)
        try {
            awaitCancellation()
        } finally {
            interaction.tryEmit(HoverInteraction.Exit(enter))
        }
    }
    return this
        .onGloballyPositioned { bounds = it.boundsInWindow() }
        .hoverable(pointer)
}
