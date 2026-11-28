package com.music.bitchord.desktop

import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Ported from BitChord Desktop Revived v1.10.1 DesktopShortcutsTest. */
class ForkShortcutsTest {
    @Test
    fun canonicalRegistryHasOnlyTheRequestedBindings() {
        val expected = mapOf(
            ForkShortcut.QUICK_SEARCH to ForkShortcutKey(KeyEvent.VK_K, ctrl = true),
            ForkShortcut.SHOW_SHORTCUTS to ForkShortcutKey(KeyEvent.VK_SLASH, ctrl = true),
            ForkShortcut.PLAY_PAUSE to ForkShortcutKey(KeyEvent.VK_SPACE),
            ForkShortcut.PREVIOUS to ForkShortcutKey(KeyEvent.VK_LEFT, ctrl = true),
            ForkShortcut.NEXT to ForkShortcutKey(KeyEvent.VK_RIGHT, ctrl = true),
            ForkShortcut.SEEK_BACKWARD to ForkShortcutKey(KeyEvent.VK_LEFT, shift = true),
            ForkShortcut.SEEK_FORWARD to ForkShortcutKey(KeyEvent.VK_RIGHT, shift = true),
            ForkShortcut.VOLUME_UP to ForkShortcutKey(KeyEvent.VK_UP, alt = true),
            ForkShortcut.VOLUME_DOWN to ForkShortcutKey(KeyEvent.VK_DOWN, alt = true),
            ForkShortcut.SHUFFLE to ForkShortcutKey(KeyEvent.VK_S, alt = true),
            ForkShortcut.REPEAT to ForkShortcutKey(KeyEvent.VK_R, alt = true),
            ForkShortcut.HOME to ForkShortcutKey(KeyEvent.VK_H, alt = true, shift = true),
            ForkShortcut.SEARCH_PAGE to ForkShortcutKey(KeyEvent.VK_L, ctrl = true, shift = true),
            ForkShortcut.LYRICS to ForkShortcutKey(KeyEvent.VK_L, ctrl = true, alt = true),
            // The fork's own two (ForkShortcuts).
            ForkShortcut.PICTURE_IN_PICTURE to ForkShortcutKey(KeyEvent.VK_P, ctrl = true, shift = true),
            ForkShortcut.DETAILS to ForkShortcutKey(KeyEvent.VK_D, ctrl = true, alt = true),
        )
        assertEquals(expected.keys, ForkShortcut.entries.toSet())
        expected.forEach { (shortcut, key) ->
            assertEquals(shortcut, ForkShortcut.matching(key.keyCode, key.ctrl, key.alt, key.shift))
        }
    }

    /** The keys the app had before the port stay theirs: none of them is a shortcut here. */
    @Test
    fun existingKeysAreNotTakenOver() {
        assertNull(ForkShortcut.matching(KeyEvent.VK_LEFT, ctrl = false, alt = true, shift = false)) // Back
        assertNull(ForkShortcut.matching(KeyEvent.VK_R, ctrl = true, alt = false, shift = false)) // refresh
        assertNull(ForkShortcut.matching(KeyEvent.VK_A, ctrl = true, alt = false, shift = false)) // select all
        assertNull(ForkShortcut.matching(KeyEvent.VK_F11, ctrl = false, alt = false, shift = false))
        assertNull(ForkShortcut.matching(KeyEvent.VK_F5, ctrl = false, alt = false, shift = false))
        assertNull(ForkShortcut.matching(KeyEvent.VK_ESCAPE, ctrl = false, alt = false, shift = false))
    }

    @Test
    fun modifierCombinationsMustMatchExactly() {
        assertNull(ForkShortcut.matching(KeyEvent.VK_LEFT, ctrl = true, alt = true, shift = false))
        assertNull(ForkShortcut.matching(KeyEvent.VK_L, ctrl = false, alt = true, shift = true))
        assertNull(ForkShortcut.matching(KeyEvent.VK_SPACE, ctrl = true, alt = false, shift = false))
        assertNull(ForkShortcut.matching(KeyEvent.VK_SLASH, ctrl = false, alt = false, shift = false))
    }

    @Test
    fun editableFieldsAndOtherModalsSuppressGlobalActions() {
        val dispatcher = ForkShortcutDispatcher()
        assertNull(dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SPACE), true, false, false))
        dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SPACE, pressed = false), true, false, false)
        assertEquals(
            ForkShortcut.SHOW_SHORTCUTS,
            dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SLASH, ctrl = true), true, false, false),
        )
        dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SLASH, pressed = false), true, false, false)
        assertNull(dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SLASH, ctrl = true), false, false, true))
    }

    @Test
    fun shortcutModalAcceptsOnlyItsToggleAndRepeatedKeyDownsDoNotRetoggle() {
        val dispatcher = ForkShortcutDispatcher()
        val slash = ForkShortcutKey(KeyEvent.VK_SLASH, ctrl = true)
        assertEquals(ForkShortcut.SHOW_SHORTCUTS, dispatcher.dispatch(slash, false, false, false))
        assertNull(dispatcher.dispatch(slash, false, true, false))
        dispatcher.dispatch(slash.copy(pressed = false), false, true, false)
        assertNull(dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SPACE), false, true, false))
        assertEquals(ForkShortcut.SHOW_SHORTCUTS, dispatcher.dispatch(slash, false, true, false))
    }

    @Test
    fun capturedShortcutReleaseIsConsumedExactlyOnce() {
        val dispatcher = ForkShortcutDispatcher()
        assertEquals(
            ForkShortcut.PLAY_PAUSE,
            dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SPACE), false, false, false),
        )
        assertEquals(true, dispatcher.release(KeyEvent.VK_SPACE))
        assertEquals(false, dispatcher.release(KeyEvent.VK_SPACE))
        assertEquals(
            ForkShortcut.PLAY_PAUSE,
            dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_SPACE), false, false, false),
        )
    }

    /** Fork (audit area 1, item 11): Ctrl+/ by its character or the keypad, so QWERTZ can type it. */
    @Test
    fun slashByCharacterOrKeypadOpensTheList() {
        // German layout: / is Shift+7.
        assertEquals(ForkShortcut.SHOW_SHORTCUTS, ForkShortcut.matching(KeyEvent.VK_7, ctrl = true, alt = false, shift = true, codePoint = '/'.code))
        assertEquals(ForkShortcut.SHOW_SHORTCUTS, ForkShortcut.matching(KeyEvent.VK_DIVIDE, ctrl = true, alt = false, shift = false))
        // Not without Ctrl, and not as AltGr (Ctrl+Alt).
        assertNull(ForkShortcut.matching(KeyEvent.VK_7, ctrl = false, alt = false, shift = true, codePoint = '/'.code))
        assertNull(ForkShortcut.matching(KeyEvent.VK_7, ctrl = true, alt = true, shift = false, codePoint = '/'.code))
        // A real binding still wins over the character.
        assertEquals(ForkShortcut.QUICK_SEARCH, ForkShortcut.matching(KeyEvent.VK_K, ctrl = true, alt = false, shift = false, codePoint = '/'.code))
    }

    /** Fork (item 3): typing (AltGr is Ctrl+Alt, Ctrl+Alt+L types ł) holds every key but Ctrl+/ and Ctrl+K. */
    @Test
    fun aFocusedTextFieldHoldsTheGlobalKeys() {
        val dispatcher = ForkShortcutDispatcher()
        assertNull(dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_S, alt = true), true, false, false))
        assertNull(dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_L, ctrl = true, alt = true), true, false, false))
        assertNull(dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_UP, alt = true), true, false, false))
        assertEquals(ForkShortcut.QUICK_SEARCH, dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_K, ctrl = true), true, false, false))
        // Held keys were not latched while typing: the same key acts once the field lets go.
        assertEquals(ForkShortcut.SHUFFLE, dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_S, alt = true), false, false, false))
    }

    /** Fork (item 3): a modal on the Escape stack holds the keys; the narrow sidebar drawer is not modal. */
    @Test
    fun modalFlyoutsCountButTheDrawerDoesNot() {
        val flyouts = ForkFlyoutState()
        val drawer = Any()
        val dialog = Any()
        flyouts.register(drawer, ForkFlyoutLayer.SIDEBAR_DRAWER)
        assertEquals(0, flyouts.snapshot.value.modalCount)
        flyouts.register(dialog, ForkFlyoutLayer.DIALOG)
        assertEquals(1, flyouts.snapshot.value.modalCount)
        assertEquals(2, flyouts.snapshot.value.count)
        flyouts.unregister(dialog)
        assertEquals(0, flyouts.snapshot.value.modalCount)
        val dispatcher = ForkShortcutDispatcher()
        assertNull(dispatcher.dispatch(ForkShortcutKey(KeyEvent.VK_R, alt = true), false, false, anotherModalOpen = true))
    }

    /** Fork (item 7): Escape closes the drawer, but a menu opened above it goes first. */
    @Test
    fun escapeClosesTheDrawerAfterAMenuAboveIt() {
        val flyouts = ForkFlyoutState()
        var drawerOpen = true
        var menuOpen = true
        val drawer = Any()
        val menu = Any()
        flyouts.register(drawer, ForkFlyoutLayer.SIDEBAR_DRAWER, onDismiss = { drawerOpen = false })
        flyouts.register(menu, ForkFlyoutLayer.MENU, onDismiss = { menuOpen = false })
        flyouts.handle(KeyEvent.VK_ESCAPE, pressed = true)
        flyouts.handle(KeyEvent.VK_ESCAPE, pressed = false)
        assertEquals(false, menuOpen)
        assertEquals(true, drawerOpen)
        flyouts.unregister(menu)
        flyouts.handle(KeyEvent.VK_ESCAPE, pressed = true)
        assertEquals(true, flyouts.handle(KeyEvent.VK_ESCAPE, pressed = false))
        assertEquals(false, drawerOpen)
    }

    @Test
    fun resetClearsHeldKeysAfterWindowFocusLoss() {
        val dispatcher = ForkShortcutDispatcher()
        val key = ForkShortcutKey(KeyEvent.VK_SPACE)
        assertEquals(ForkShortcut.PLAY_PAUSE, dispatcher.dispatch(key, false, false, false))
        assertNull(dispatcher.dispatch(key, false, false, false))
        dispatcher.reset()
        assertEquals(ForkShortcut.PLAY_PAUSE, dispatcher.dispatch(key, false, false, false))
    }
}
