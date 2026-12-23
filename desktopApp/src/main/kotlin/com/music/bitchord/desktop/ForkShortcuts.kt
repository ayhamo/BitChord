package com.music.bitchord.desktop

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.desktop.forkicons.DesktopIcons
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent as AwtKeyEvent

/** The help dialog's groups (Revived's `DesktopShortcutCategory`). */
internal enum class ForkShortcutCategory(val label: String) {
    GENERAL("General"),
    PLAYBACK("Playback"),
    NAVIGATION("Navigation"),
    LYRICS("Lyrics"),
}

/**
 * The keyboard shortcuts (fork; ported from BitChord Desktop Revived v1.10.1
 * `DesktopShortcuts.kt:28-60`): the one list both the dispatcher and the Ctrl+/ dialog read.
 *
 * Revived's fourteen bindings are all here and none of them collides with a key the app already had
 * (Ctrl+K is ForkQuickSearch's own; Alt+Left is Back and Ctrl+R / F5 refresh, while Revived uses
 * Shift+Left to seek and Alt+R for repeat). Two are the fork's own, so picture in picture and the
 * Details column have a key: [PICTURE_IN_PICTURE] and [DETAILS]. [ForkShortcuts.existing] lists the
 * keys the app handled before, so the dialog shows every key, not only these.
 */
internal enum class ForkShortcut(
    val category: ForkShortcutCategory,
    val label: String,
    val keyCode: Int,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
    val keyLabel: String,
) {
    QUICK_SEARCH(ForkShortcutCategory.GENERAL, "Open Quick Search", AwtKeyEvent.VK_K, ctrl = true, keyLabel = "K"),
    SHOW_SHORTCUTS(ForkShortcutCategory.GENERAL, "Toggle Keyboard Shortcuts modal", AwtKeyEvent.VK_SLASH, ctrl = true, keyLabel = "/"),
    PICTURE_IN_PICTURE(ForkShortcutCategory.GENERAL, "Picture in picture", AwtKeyEvent.VK_P, ctrl = true, shift = true, keyLabel = "P"),
    PLAY_PAUSE(ForkShortcutCategory.PLAYBACK, "Play / Pause", AwtKeyEvent.VK_SPACE, keyLabel = "Space"),
    PREVIOUS(ForkShortcutCategory.PLAYBACK, "Previous track", AwtKeyEvent.VK_LEFT, ctrl = true, keyLabel = "←"),
    NEXT(ForkShortcutCategory.PLAYBACK, "Next track", AwtKeyEvent.VK_RIGHT, ctrl = true, keyLabel = "→"),
    SEEK_BACKWARD(ForkShortcutCategory.PLAYBACK, "Seek backward", AwtKeyEvent.VK_LEFT, shift = true, keyLabel = "←"),
    SEEK_FORWARD(ForkShortcutCategory.PLAYBACK, "Seek forward", AwtKeyEvent.VK_RIGHT, shift = true, keyLabel = "→"),
    VOLUME_UP(ForkShortcutCategory.PLAYBACK, "Volume up", AwtKeyEvent.VK_UP, alt = true, keyLabel = "↑"),
    VOLUME_DOWN(ForkShortcutCategory.PLAYBACK, "Volume down", AwtKeyEvent.VK_DOWN, alt = true, keyLabel = "↓"),
    SHUFFLE(ForkShortcutCategory.PLAYBACK, "Shuffle", AwtKeyEvent.VK_S, alt = true, keyLabel = "S"),
    REPEAT(ForkShortcutCategory.PLAYBACK, "Repeat", AwtKeyEvent.VK_R, alt = true, keyLabel = "R"),
    HOME(ForkShortcutCategory.NAVIGATION, "Home", AwtKeyEvent.VK_H, alt = true, shift = true, keyLabel = "H"),
    SEARCH_PAGE(ForkShortcutCategory.NAVIGATION, "Search page", AwtKeyEvent.VK_L, ctrl = true, shift = true, keyLabel = "L"),
    DETAILS(ForkShortcutCategory.NAVIGATION, "Now playing details", AwtKeyEvent.VK_D, ctrl = true, alt = true, keyLabel = "D"),
    LYRICS(ForkShortcutCategory.LYRICS, "Toggle lyrics", AwtKeyEvent.VK_L, ctrl = true, alt = true, keyLabel = "L"),
    ;

    val keycaps: List<String>
        get() = buildList {
            if (ctrl) add("Ctrl")
            if (alt) add("Alt")
            if (shift) add("Shift")
            add(keyLabel)
        }

    companion object {
        /**
         * [codePoint] is the character the key-down carries. Ctrl+/ is also matched by its slash and
         * by the keypad's /: on QWERTZ and AZERTY layouts / is Shift+7 or Shift+:, so VK_SLASH with
         * Ctrl alone (Revived's only binding) cannot be typed there (audit area 1, item 11).
         */
        fun matching(keyCode: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, codePoint: Int = 0): ForkShortcut? =
            entries.firstOrNull { it.keyCode == keyCode && it.ctrl == ctrl && it.alt == alt && it.shift == shift }
                ?: SHOW_SHORTCUTS.takeIf { ctrl && !alt && (codePoint == '/'.code || keyCode == AwtKeyEvent.VK_DIVIDE) }
    }
}

internal data class ForkShortcutKey(
    val keyCode: Int,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
    val pressed: Boolean = true,
    /** The character the key-down carries, for [ForkShortcut.matching]'s layout-independent Ctrl+/. */
    val codePoint: Int = 0,
)

/**
 * One action per physical press even while the OS repeats key-downs (Revived's
 * `DesktopShortcutDispatcher`, unchanged but for the names).
 */
internal class ForkShortcutDispatcher {
    private val heldKeys = mutableSetOf<Int>()

    /**
     * A key-up can be lost when the window itself loses focus (Alt+Tab, or picture in picture
     * hiding the main window mid-press); [ForkShortcuts.resetHeld] calls this then, else the next
     * press of that key would be taken for a repeat and ignored.
     */
    fun reset() { heldKeys.clear() }

    /** True only when this key-down was captured as a shortcut. */
    fun release(keyCode: Int): Boolean = heldKeys.remove(keyCode)

    fun dispatch(
        key: ForkShortcutKey,
        editableFocused: Boolean,
        shortcutsModalOpen: Boolean,
        anotherModalOpen: Boolean,
    ): ForkShortcut? {
        if (!key.pressed) {
            release(key.keyCode)
            return null
        }
        val shortcut = ForkShortcut.matching(key.keyCode, key.ctrl, key.alt, key.shift, key.codePoint) ?: return null
        if (shortcutsModalOpen && shortcut != ForkShortcut.SHOW_SHORTCUTS) return null
        if (anotherModalOpen) return null
        if (editableFocused && shortcut != ForkShortcut.SHOW_SHORTCUTS && shortcut != ForkShortcut.QUICK_SEARCH) return null
        if (!heldKeys.add(key.keyCode)) return null
        return shortcut
    }
}

/** What the app does for each shortcut; DesktopApp.kt hands these over each composition. */
internal class ForkShortcutActions(
    val playPause: () -> Unit,
    val previous: () -> Unit,
    val next: () -> Unit,
    val seekBy: (Long) -> Unit,
    val volumeBy: (Float) -> Unit,
    val toggleShuffle: () -> Unit,
    val cycleRepeat: () -> Unit,
    val home: () -> Unit,
    val searchPage: () -> Unit,
    val toggleLyrics: () -> Unit,
)

/**
 * Where the keys come in (fork). Revived puts every shortcut in the window's preview handler and
 * asks each search field to report its focus. Ours lets a focused text field go first instead:
 *
 * - [onPreviewKey] (first in the frame's preview handler, after Quick Search) takes only Ctrl+/,
 *   which works from inside a text field as in Revived, holds the other keys while the dialog is
 *   open, and swallows the release of a key it acted on.
 * - [onKey] (the frame's bubbling handler) gets a key-down only when nothing focused used it, so a
 *   text field keeps Ctrl+Left, Shift+Left and the rest for its caret. Space acts on the typed
 *   character instead: a text field consumes the typed space, while its key-down would still
 *   bubble here and pause the music in the middle of a search.
 *
 * A text field does not consume a key-down it has no command for, so Alt+S, Alt+Up or Ctrl+Alt+L
 * still bubbled to [onKey] while typing; Ctrl+Alt is also AltGr on Polish, German and other
 * layouts, where Ctrl+Alt+L types ł. So, as Revived's dispatcher asks, [onKey] passes whether a text
 * field owns the keyboard ([editableFocused]) and whether a modal flyout or dialog is up
 * ([modalCount], the window's Escape stack), and both hold the keys (audit area 1, item 3).
 */
internal object ForkShortcuts {
    private val dispatcher = ForkShortcutDispatcher()

    /** Whether the Ctrl+/ dialog is up. */
    var dialogOpen by mutableStateOf(false)
        private set

    internal var actions: ForkShortcutActions? = null

    /** The open modal flyouts of the window's Escape stack ([ForkFlyoutSnapshot.modalCount]); set by [ForkShortcutsOverlay]. */
    internal var modalCount: () -> Int = { 0 }

    /** Forgets held keys and the typed space's latch; called when the window loses the keyboard. */
    fun resetHeld() {
        dispatcher.reset()
        spaceArmed = true
    }

    /**
     * Whether a text field owns the keyboard: Compose desktop hands its window's content component
     * the field's input-method requests while a text input session is open (ComposeSceneMediator's
     * `currentInputMethodRequests`, set by `enableInput`, cleared by `disableInput`), and nothing
     * else does. Read from the AWT component the key came from, else the focus owner.
     */
    private fun KeyEvent.editableFocused(): Boolean {
        val component = awtEventOrNull?.component
            ?: runCatching { KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner }.getOrNull()
        return runCatching { component?.inputMethodRequests != null }.getOrDefault(false)
    }

    /** Modal flyouts other than the Ctrl+/ dialog itself (a [ForkDialogFrame], so one of them while open). */
    private fun otherModals(): Int = (modalCount() - if (dialogOpen) 1 else 0).coerceAtLeast(0)

    /** The typed space acts once per press: re-armed by its release, or by a pause in the repeats. */
    private var spaceArmed = true
    private var lastSpaceAt = 0L

    fun toggleDialog() { dialogOpen = !dialogOpen }
    fun dismissDialog() { dialogOpen = false }

    private fun KeyEvent.toKey(pressed: Boolean) = ForkShortcutKey(
        keyCode = key.nativeKeyCode,
        ctrl = isCtrlPressed || (DesktopPlatform.isMac && isMetaPressed),
        alt = isAltPressed,
        shift = isShiftPressed,
        pressed = pressed,
        codePoint = utf16CodePoint,
    )

    fun onPreviewKey(event: KeyEvent): Boolean {
        if (event.type == KeyEventType.KeyUp) {
            if (event.key.nativeKeyCode == AwtKeyEvent.VK_SPACE) spaceArmed = true
            return dispatcher.release(event.key.nativeKeyCode)
        }
        if (event.type != KeyEventType.KeyDown) return false
        val key = event.toKey(pressed = true)
        val match = ForkShortcut.matching(key.keyCode, key.ctrl, key.alt, key.shift, key.codePoint) ?: return false
        if (match == ForkShortcut.SHOW_SHORTCUTS) {
            if (dispatcher.dispatch(key, editableFocused = false, shortcutsModalOpen = dialogOpen, anotherModalOpen = otherModals() > 0) != null) toggleDialog()
            return true
        }
        // The dialog holds the keys it lists; Escape and the rest still reach it.
        return dialogOpen && match != ForkShortcut.QUICK_SEARCH
    }

    fun onKey(event: KeyEvent): Boolean {
        if (dialogOpen || ForkQuickSearch.open) return false
        val actions = actions ?: return false
        // KEY_TYPED arrives as neither down nor up.
        if (event.type != KeyEventType.KeyDown && event.type != KeyEventType.KeyUp) {
            if (event.utf16CodePoint != ' '.code || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
            if (otherModals() > 0) return false
            val now = System.currentTimeMillis()
            val fresh = spaceArmed || now - lastSpaceAt > 700
            lastSpaceAt = now
            if (fresh) {
                spaceArmed = false
                actions.playPause()
            }
            return true
        }
        if (event.type != KeyEventType.KeyDown) return false
        val key = event.toKey(pressed = true)
        if (key.keyCode == AwtKeyEvent.VK_SPACE) return false
        val shortcut = dispatcher.dispatch(key, editableFocused = event.editableFocused(), shortcutsModalOpen = false, anotherModalOpen = otherModals() > 0) ?: return false
        when (shortcut) {
            ForkShortcut.QUICK_SEARCH, ForkShortcut.SHOW_SHORTCUTS, ForkShortcut.PLAY_PAUSE -> return false.also { dispatcher.release(key.keyCode) }
            ForkShortcut.PICTURE_IN_PICTURE -> ForkPip.toggle()
            ForkShortcut.DETAILS -> ForkNowPlayingDetails.toggle()
            ForkShortcut.PREVIOUS -> actions.previous()
            ForkShortcut.NEXT -> actions.next()
            ForkShortcut.SEEK_BACKWARD -> actions.seekBy(-SEEK_STEP_MS)
            ForkShortcut.SEEK_FORWARD -> actions.seekBy(SEEK_STEP_MS)
            ForkShortcut.VOLUME_UP -> actions.volumeBy(VOLUME_STEP)
            ForkShortcut.VOLUME_DOWN -> actions.volumeBy(-VOLUME_STEP)
            ForkShortcut.SHUFFLE -> actions.toggleShuffle()
            ForkShortcut.REPEAT -> actions.cycleRepeat()
            ForkShortcut.HOME -> actions.home()
            ForkShortcut.SEARCH_PAGE -> actions.searchPage()
            ForkShortcut.LYRICS -> actions.toggleLyrics()
        }
        return true
    }

    /** Revived's steps: five seconds, five per cent. */
    const val SEEK_STEP_MS = 5_000L
    const val VOLUME_STEP = 0.05f

    /** Keys the app handled before this port, shown in the dialog beside Revived's. */
    val existing: List<Triple<ForkShortcutCategory, String, List<String>>> = listOf(
        Triple(ForkShortcutCategory.GENERAL, "Full screen", listOf("F11")),
        Triple(ForkShortcutCategory.GENERAL, "Refresh library and playlists", listOf("F5")),
        Triple(ForkShortcutCategory.GENERAL, "Refresh library and playlists", listOf("Ctrl", "R")),
        Triple(ForkShortcutCategory.GENERAL, "Select all songs", listOf("Ctrl", "A")),
        Triple(ForkShortcutCategory.GENERAL, "Close the top layer", listOf("Esc")),
        Triple(ForkShortcutCategory.PLAYBACK, "Media keys: play, next, previous", listOf("Media")),
        Triple(ForkShortcutCategory.NAVIGATION, "Back", listOf("Alt", "←")),
    )
}

/**
 * Mounted in DesktopApp.kt's overlay slot: takes this composition's actions and draws the Ctrl+/
 * dialog when it is open.
 */
@Composable
internal fun ForkShortcutsOverlay(actions: ForkShortcutActions) {
    SideEffect { ForkShortcuts.actions = actions }
    val flyouts = currentForkFlyouts()
    SideEffect { ForkShortcuts.modalCount = { flyouts?.snapshot?.value?.modalCount ?: 0 } }
    // A key-up is lost when the window loses focus mid-press (Alt+Tab, picture in picture).
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (!focused) ForkShortcuts.resetHeld() }
    if (ForkShortcuts.dialogOpen) ForkKeyboardShortcutsDialog(onDismiss = ForkShortcuts::dismissDialog)
}

/**
 * Settings > Player, last row: opens the Ctrl+/ list. Revived reaches it by the key alone; a row
 * keeps it reachable where the layout makes Ctrl+/ awkward (audit area 1, item 11).
 */
@Composable
internal fun ForkShortcutsSettingsRow() {
    SettingsRow(
        DesktopIcons.Settings.Tune,
        "Keyboard shortcuts",
        "Every key the app answers to. Ctrl+/ opens this list from anywhere",
        onClick = ForkShortcuts::toggleDialog,
    )
}

/**
 * The Ctrl+/ list (fork; Revived v1.10.1 `DesktopKeyboardShortcutsModal.kt:34`) in our glass dialog
 * ([ForkDialogFrame]), which also puts it on the window's Escape stack.
 */
@Composable
internal fun ForkKeyboardShortcutsDialog(onDismiss: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availableHeight = maxHeight
        ForkDialogFrame(onDismiss = onDismiss, maxWidth = 540.dp, dismissOnEscape = true) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Keyboard Shortcuts", modifier = Modifier.weight(1f), color = DesktopForeground,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                )
                DesktopToolbarButton(onClick = onDismiss, size = 32.dp) {
                    Icon(DesktopIcons.Actions.Close, "Close keyboard shortcuts", tint = DesktopSecondary, modifier = Modifier.size(16.dp))
                }
            }
            Row(
                Modifier.padding(start = 22.dp, end = 22.dp, top = 4.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Press", color = DesktopSecondary, style = MaterialTheme.typography.bodySmall)
                ShortcutKeycap("Ctrl")
                ShortcutKeycap("/")
                Text("to toggle this modal.", color = DesktopSecondary, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(thickness = 0.5.dp, color = DesktopDivider)
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = (availableHeight - 160.dp).coerceAtLeast(0.dp)),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 12.dp),
            ) {
                ForkShortcutCategory.entries.forEach { category ->
                    item(key = "category:${category.name}") {
                        Text(
                            category.label.uppercase(), modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
                            color = DesktopSecondary, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    val rows = ForkShortcut.entries.filter { it.category == category }.map { it.name to (it.label to it.keycaps) } +
                        ForkShortcuts.existing.filter { it.first == category }.mapIndexed { i, (_, label, caps) -> "existing:${category.name}:$i" to (label to caps) }
                    items(rows, key = { it.first }) { (_, row) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                row.first, modifier = Modifier.weight(1f).padding(end = 12.dp),
                                color = DesktopForeground, style = MaterialTheme.typography.bodyMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { row.second.forEach { ShortcutKeycap(it) } }
                        }
                    }
                    item(key = "space:${category.name}") { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ShortcutKeycap(label: String) {
    Text(
        label,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, DesktopForeground.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        color = DesktopForeground,
        style = MaterialTheme.typography.labelMedium,
    )
}
