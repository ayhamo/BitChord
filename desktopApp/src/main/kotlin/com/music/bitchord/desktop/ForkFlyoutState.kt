package com.music.bitchord.desktop

import androidx.compose.ui.focus.FocusRequester
import java.awt.event.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The in-window flyouts that own Escape, in the order they paint (fork, restyle phase b; ported from
 * BitChord Desktop Revived 1.10.0's `DesktopFlyoutState.kt`). Revived's ACCOUNT and SHORTCUTS layers
 * are kept for the order; [MENU] is ours: the in-window menu portal ([ForkMenuPortal]) paints above
 * everything else in the frame, and a menu drawn there no longer gets the native Popup's own focus,
 * so without a layer its Escape release would reach [DesktopFrame]'s handler and close the player
 * beneath it.
 */
internal enum class ForkFlyoutLayer(val order: Int, val modal: Boolean = true) {
    /**
     * The narrow window's sidebar drawer (ForkSidebarWidthPolicy): Escape closes it, below every
     * other layer, but it is not a modal, so the keyboard shortcuts keep working while it is open.
     */
    SIDEBAR_DRAWER(5, modal = false),
    ACCOUNT(10), DIALOG(20), SHORTCUTS(30), QUICK_SEARCH(40), MENU(50),
}

internal data class ForkFlyoutSnapshot(
    val revision: Long = 0,
    val count: Int = 0,
    val closedRevision: Long = 0,
    /** Open flyouts on a [ForkFlyoutLayer.modal] layer; ForkShortcuts holds its keys while any is up. */
    val modalCount: Int = 0,
)

/**
 * Per-window Escape ownership. Ordinary keys and Quick Search's own key router are untouched.
 * All calls come from the Compose UI thread; entries live only as long as their flyout composition.
 *
 * Only flyouts that register take part: our existing dialogs do not, so their Escape behaviour
 * (DesktopFrame's KeyUp handler) is what it was.
 */
internal class ForkFlyoutState {
    private data class Entry(
        val token: Any,
        val layer: ForkFlyoutLayer,
        val sequence: Long,
        val delegateEscape: Boolean,
        val onDismiss: (() -> Unit)?,
    )

    private data class EscapePress(val owner: Entry, var cancelled: Boolean = false)

    private val entries = mutableListOf<Entry>()
    private var sequence = 0L
    private var press: EscapePress? = null
    private val mutable = MutableStateFlow(ForkFlyoutSnapshot())
    val snapshot: StateFlow<ForkFlyoutSnapshot> = mutable.asStateFlow()

    /**
     * Where focus goes back to when the last flyout closed and nothing holds it: the frame's sink
     * ([ForkFlyoutFocusSink]), inside DesktopFrame's key handler, so its shortcuts keep working.
     * Ours has no shortcut root of its own as Revived's frame does, and the host's first focusable
     * child could be a text field.
     */
    var restoreTarget: FocusRequester? = null

    fun register(
        token: Any,
        layer: ForkFlyoutLayer,
        delegateEscape: Boolean = false,
        onDismiss: (() -> Unit)? = null,
    ) {
        check(entries.none { it.token === token }) { "Flyout is already registered" }
        entries += Entry(token, layer, ++sequence, delegateEscape, onDismiss)
        publish(closed = false)
    }

    fun unregister(token: Any) {
        if (entries.removeAll { it.token === token }) publish(closed = true)
        // Retain a claimed press until KeyUp even if the mouse already closed its owner.
    }

    fun cancelPendingEscape() {
        press?.cancelled = true
    }

    /** True means consumed. Never dismiss on KeyDown or on an unmatched release. */
    fun handle(keyCode: Int, pressed: Boolean): Boolean {
        if (keyCode != KeyEvent.VK_ESCAPE) return false
        if (pressed) {
            press?.let { return !it.owner.delegateEscape || it.cancelled }
            val owner = top() ?: return false
            press = EscapePress(owner)
            return !owner.delegateEscape
        }

        val captured = press
        press = null
        if (captured != null) {
            if (captured.cancelled) return true
            // Its router must drain the release even if Quick Search was dismissed by mouse.
            if (captured.owner.delegateEscape) return false
            top()?.takeIf { it === captured.owner }?.onDismiss?.invoke()
            return true
        }
        // A flyout opened mid-press must not inherit that press or expose the player behind it.
        return top()?.delegateEscape == false
    }

    private fun top(): Entry? = entries.maxWithOrNull(compareBy<Entry> { it.layer.order }.thenBy { it.sequence })

    private fun publish(closed: Boolean) {
        val previous = mutable.value
        val revision = previous.revision + 1
        mutable.value = ForkFlyoutSnapshot(
            revision = revision,
            count = entries.size,
            modalCount = entries.count { it.layer.modal },
            closedRevision = if (closed) revision else previous.closedRevision,
        )
    }
}
