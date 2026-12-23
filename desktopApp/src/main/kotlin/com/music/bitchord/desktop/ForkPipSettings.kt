package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal data class ForkPipPreferences(
    /** Closing the main window to the tray opens the mini window. */
    val onClose: Boolean = false,
    val lyrics: Boolean = true,
    /** Always on top. */
    val pinned: Boolean = true,
    val bounds: ForkPipBounds? = null,
)

/**
 * The picture-in-picture window's choices and last place (fork; ported from BitChord Desktop
 * Revived v1.10.1 `DesktopPipSettings.kt`). Saved in the fork switches' node with a `pip_` prefix
 * rather than Revived's own `pip-v2` node, so a backup of the fork's settings carries them.
 *
 * Kept from Revived: one conflated snapshot written on one lazy IO thread 250 ms after the last
 * change. Dragging the window reports its place many times a second, and a Preferences flush on the
 * UI thread for each made the drag stutter. A shutdown hook writes what is still pending.
 */
internal object ForkPipSettings {
    internal const val KEY_ON_CLOSE = "pip_on_close"
    internal const val KEY_LYRICS = "pip_lyrics"
    internal const val KEY_PINNED = "pip_pinned"
    internal const val KEY_BOUNDS = "pip_bounds"

    const val ON_CLOSE_TITLE = "Switch to picture in picture when closing"
    const val ON_CLOSE_SUBTITLE = "With Keep playing when closed on, closing the window opens the mini player while music continues"

    private val preferences by lazy { Preferences.userRoot().node("com/music/bitchord/navidrome_fork") }
    private val _state by lazy { MutableStateFlow(read()) }
    val state: StateFlow<ForkPipPreferences> get() = _state
    private val lock = Any()
    private var pending = false
    private val writer by lazy {
        Executors.newSingleThreadScheduledExecutor { work -> Thread(work, "BitChord-PipStore").apply { isDaemon = true } }.also { service ->
            Runtime.getRuntime().addShutdownHook(Thread({ runCatching { service.submit(::persist).get(2, TimeUnit.SECONDS) } }, "BitChord-PipStoreFlush"))
        }
    }

    fun update(change: (ForkPipPreferences) -> ForkPipPreferences) = synchronized(lock) {
        val next = change(_state.value)
        if (next == _state.value) return@synchronized
        _state.value = next
        if (!pending) { pending = true; writer.schedule(::persist, 250, TimeUnit.MILLISECONDS) }
    }

    private fun persist() {
        val snapshot = synchronized(lock) { pending = false; _state.value }
        runCatching {
            preferences.putBoolean(KEY_ON_CLOSE, snapshot.onClose)
            preferences.putBoolean(KEY_LYRICS, snapshot.lyrics)
            preferences.putBoolean(KEY_PINNED, snapshot.pinned)
            snapshot.bounds?.let { preferences.put(KEY_BOUNDS, "${it.x},${it.y},${it.width},${it.height}") }
                ?: preferences.remove(KEY_BOUNDS)
            preferences.flush()
        }.onFailure { DesktopTrackLog.log("PiP preferences could not be saved: ${it.javaClass.simpleName}") }
    }

    /** Writes now; tests use it. */
    internal fun flush() { writer.submit(::persist).get() }

    private fun read() = runCatching {
        ForkPipPreferences(
            preferences.getBoolean(KEY_ON_CLOSE, false),
            preferences.getBoolean(KEY_LYRICS, true),
            preferences.getBoolean(KEY_PINNED, true),
            decodeBounds(preferences.get(KEY_BOUNDS, "")),
        )
    }.getOrDefault(ForkPipPreferences())

    internal fun decodeBounds(value: String): ForkPipBounds? {
        val parts = value.split(',').map { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it == null }) return null
        return ForkPipBounds(parts[0]!!, parts[1]!!, parts[2]!!, parts[3]!!)
    }
}

/**
 * Settings > Player, after Revived's "Switch to PiP Mode When Closing App" (its
 * DesktopSettingsScreen, shown under "Keep playing when closed"). Placed at the end of
 * [ForkPlayerMiscRows] so no upstream settings line moves.
 */
@Composable
internal fun ForkPipOnCloseRow() {
    val pip by ForkPipSettings.state.collectAsState()
    SettingsToggle(ForkPipSettings.ON_CLOSE_TITLE, ForkPipSettings.ON_CLOSE_SUBTITLE, pip.onClose) { value ->
        ForkPipSettings.update { it.copy(onClose = value) }
    }
}
