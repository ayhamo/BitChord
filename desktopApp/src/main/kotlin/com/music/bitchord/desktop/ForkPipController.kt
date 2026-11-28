package com.music.bitchord.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The picture-in-picture window's lifecycle, and only that (fork; ported from BitChord Desktop
 * Revived v1.10.1 `DesktopPipController.kt`). It never owns playback, a decoder or the lyrics.
 *
 * Every open is a numbered request ([raise]); events from an older request (its window closing
 * late, a failed first frame) are ignored, so a quick close-and-reopen cannot shut the new window.
 *
 * One change from Revived: [close] gives the main window back ([releaseMain]) instead of leaving
 * the app in the tray. Revived's main window and playback live apart (its DesktopPlaybackService);
 * ours live in the main window's composition, so leaving it hidden behind a closed mini window was
 * a choice we did not need. A PiP opened by closing the window to the tray (see
 * [ForkPip.onClosedToTray]) still leaves the app in the tray, because the tray hid main, not us.
 */
internal class ForkPipController(
    private val canOpen: () -> Boolean = { ForkPipGeometry.screens().isNotEmpty() },
    /** Puts the main window away; called once the mini window is really on screen. */
    private val hideMain: () -> Unit = {},
    /** Lets the main window show again, wherever the tray left it (a close). */
    private val releaseMain: () -> Unit = {},
    /** Brings the main window back and to the front (the mini window's "Return" and Escape). */
    private val restoreMain: () -> Unit = {},
) {
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open
    private val _raise = MutableStateFlow(0L)
    val raise: StateFlow<Long> = _raise
    private var disposed = false
    private var ready = false
    private var hid = false

    @Synchronized fun show(): Boolean {
        if (disposed || !canOpen()) return false
        if (_open.value) { _raise.value += 1; return true }
        ready = false
        _raise.value += 1
        _open.value = true
        return true
    }

    /** Main is hidden only after a real floating window exists; a failed open keeps main usable. */
    @Synchronized fun windowReady(request: Long = _raise.value) {
        if (disposed || !_open.value || ready || request != _raise.value) return
        ready = true
        hid = true
        hideMain()
    }

    @Synchronized fun restore() {
        if (disposed || !_open.value) return
        ready = false
        _open.value = false
        hid = false
        restoreMain()
    }

    /** Main came back by another way (the tray, a second start): the mini window steps aside. */
    @Synchronized fun mainShown() {
        ready = false
        _open.value = false
        hid = false
    }

    @Synchronized fun close(request: Long = _raise.value) {
        if (!_open.value || request != _raise.value) return
        _open.value = false
        ready = false
        giveBack()
    }

    @Synchronized fun failed(request: Long = _raise.value) {
        if (request != _raise.value || !_open.value) return
        _open.value = false
        ready = false
        giveBack()
    }

    @Synchronized fun dispose() { disposed = true; ready = false; _open.value = false }

    private fun giveBack() {
        if (!hid) return
        hid = false
        releaseMain()
    }
}
