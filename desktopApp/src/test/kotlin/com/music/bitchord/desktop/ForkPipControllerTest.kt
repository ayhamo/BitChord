package com.music.bitchord.desktop

import androidx.compose.ui.input.key.KeyEventType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ported from BitChord Desktop Revived v1.10.1 DesktopPipControllerTest; the tray case is ours:
 * a close gives main back once, and only when the mini window had hidden it.
 */
class ForkPipControllerTest {
    @Test fun `rapid show ready and restore never duplicate or recursively close a window`() {
        var hides = 0; var restores = 0
        val controller = ForkPipController({ true }, { hides++ }, {}, { restores++ })
        repeat(40) { assertTrue(controller.show()) }
        assertTrue(controller.open.value)
        assertEquals(40, controller.raise.value)
        repeat(40) { controller.windowReady() }
        assertEquals(1, hides)
        repeat(40) { controller.restore() }
        assertFalse(controller.open.value)
        assertEquals(1, restores)
        controller.windowReady()
        assertEquals(1, hides)
    }

    @Test fun `closing gives main back once and only after the mini window hid it`() {
        var releases = 0
        val controller = ForkPipController({ true }, {}, { releases++ }, {})
        controller.show(); controller.close()
        assertEquals(0, releases)
        controller.show(); controller.windowReady(); controller.close(); controller.close()
        assertEquals(1, releases)
        assertFalse(controller.open.value)
    }

    @Test fun `unavailable and failed openings preserve normal main or tray behavior`() {
        var hidden = false
        val unavailable = ForkPipController({ false }, { hidden = true })
        assertFalse(unavailable.show()); unavailable.windowReady(); assertFalse(hidden)
        val controller = ForkPipController({ true }, { hidden = true }, {}, {})
        controller.show(); controller.failed(); controller.windowReady()
        assertFalse(controller.open.value); assertFalse(hidden)
    }

    @Test fun `native close main raise and app disposal leave no retained open request`() {
        var releases = 0
        val controller = ForkPipController({ true }, {}, { releases++ }, {})
        repeat(100) { controller.show(); controller.windowReady(); controller.mainShown(); assertFalse(controller.open.value) }
        controller.close()
        assertEquals(0, releases)
        controller.show(); controller.dispose()
        assertFalse(controller.open.value); assertFalse(controller.show())
    }

    @Test fun `late events from an older open request cannot affect the new floating window`() {
        var hides = 0
        val controller = ForkPipController({ true }, { hides++ }, {}, {})
        controller.show(); val old = controller.raise.value
        controller.close(); controller.show(); val latest = controller.raise.value
        controller.windowReady(old); controller.close(old); controller.failed(old)
        assertTrue(controller.open.value); assertEquals(0, hides)
        controller.windowReady(latest); assertEquals(1, hides)
    }

    /** Fork (audit area 1, item 4): Escape restores main on its release, and only a press begun here. */
    @Test fun `escape restores on the release of a press begun in the mini window`() {
        val escape = ForkPipEscape()
        assertFalse(escape.onKey(KeyEventType.KeyDown))
        assertFalse(escape.onKey(KeyEventType.KeyDown)) // OS repeat
        assertTrue(escape.onKey(KeyEventType.KeyUp))
        assertFalse(escape.onKey(KeyEventType.KeyUp)) // a release with no press here
        escape.onKey(KeyEventType.KeyDown)
        escape.reset() // focus went elsewhere mid-press
        assertFalse(escape.onKey(KeyEventType.KeyUp))
    }
}
