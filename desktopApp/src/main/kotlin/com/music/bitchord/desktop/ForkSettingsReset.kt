package com.music.bitchord.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.music.bitchord.desktop.forkicons.DesktopIcons
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.prefs.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Revived v1.10.1's two resets (`DesktopResetMode`). */
internal enum class ForkResetMode { SETTINGS_ONLY, ALL_DATA }

/**
 * Fork: Revived v1.10.1's "Reset settings" and "Reset all app data", then a restart
 * (`DesktopSettingsReset.kt`, its rows and confirmation in DesktopSettingsScreen.kt). Ported with
 * three changes our PC needs:
 *
 * 1. **Done at the next start, not on the click.** Revived clears the preferences and then exits;
 *    ours still has shutdown work that writes (ForkPlaybackWrites' queue and history, the window's
 *    place, ForkFilePreferences' flush), which could put old values back after the clear. The
 *    click only leaves [PENDING_KEY]; [applyPending] runs first thing in `main`, right after
 *    [ForkPortable.install] and once [ForkSingleInstance] holds the data folder, so the old process
 *    has finished writing and nothing has read a setting yet. A restart that cannot be started
 *    still resets on the next start the listener makes.
 * 2. **Only this app's own data.** Only Java Preferences nodes this app writes ([MAIN_NODE],
 *    [STATS_NODE], [SPOTIFY_WEB_NODE] and the fork's tree [FORK_TREE]: `navidrome_fork`, `handoff`,
 *    `replay_genres`) and the media cache. In the portable app those are files under
 *    `BitChord Portable\data\prefs` (ForkFilePreferences) and `data\.cache\bitchord\media`, on a
 *    plain run the user's own Java preferences. Keys are removed through the Preferences API; the
 *    nodes and the `data\prefs` folder stay, so [ForkPortable]'s first-start import (which runs
 *    when that folder is missing) does not bring the old app's settings back. No file outside the
 *    media cache is deleted: downloads, offline copies, saved queues and Automix analyses stay.
 *    Secrets on Windows are DPAPI-sealed values inside those nodes ([DesktopWindowsCrypto]); the
 *    Linux Secret Service ([DesktopSecretStore]) is not touched.
 * 3. **"Reset settings" keeps more.** Revived keeps accounts, library and history. Ours also keeps
 *    every login and key (any key naming a token, secret, password, cookie, session, account,
 *    DPAPI value, ... as [ForkBackup] tells them apart), the sources and addons the owner set up,
 *    the welcome flag, search history and source pins; and of the fork's node only the switches in
 *    [FORK_NODE_SETTINGS] are reset, since that node also holds the Navidrome login and offline
 *    state.
 */
internal object ForkSettingsReset {

    internal const val MAIN_NODE = "com.music.bitchord.desktop"
    internal const val STATS_NODE = "com.music.bitchord.desktop.stats"
    internal const val SPOTIFY_WEB_NODE = "com.music.bitchord.desktop.spotifyweb"
    internal const val FORK_TREE = "com/music/bitchord"
    internal const val FORK_NODE = "com/music/bitchord/navidrome_fork"

    /** In [MAIN_NODE]: the reset asked for, applied by the next start. */
    internal const val PENDING_KEY = "fork_pending_reset"

    /** Revived's list, and ours (chunked values are stored as `key.0`, `key.1`, ...). */
    private val PRESERVED_KEYS = setOf(
        // Revived v1.10.1
        "google_accounts_v1", "active_google_account_v1", "active_google_profile_v1",
        "liked_ids", "disliked_ids", "original_versions", "history", "queue", "queue_index",
        "downloads", "downloaded_playlists", "playlists", "playlist_downloads", "pinned_playlists",
        // ours: library and the sources set up by hand
        "search_entities", "source_pins", "source_configs", "source_configs_dpapi_v1", "module_index_url",
        "local_music_folder",
        // ours: this machine's, not configuration (ForkBackup.PC_DEVICE)
        ForkWelcome.KEY, "presence_install_id", "device_id", "playlist_sync_last_complete_check",
        "discord_username", "lastfm_username",
    )

    private val PRESERVED_PREFIXES = listOf(
        "google_cookie_", "first_run_install_v2_", // Revived
        "fork_spotify_web_", // the Spotify Web API app and its sign-in (ForkSpotifyWebStore)
    )

    /** A key naming one of these is a login or a key: never reset ([ForkBackup]'s PC_SECRET_PARTS). */
    private val SECRET_PARTS = listOf(
        "token", "secret", "password", "cookie", "session", "credential", "api_key", "apikey", "auth",
        "account", "spdc", "protected", "dpapi", "listen_together",
    )

    /**
     * The switches of the fork's node that "Reset settings" puts back to their defaults. Everything
     * else there (the Navidrome login, offline copies, canvas source state) is left.
     */
    internal val FORK_NODE_SETTINGS = setOf(
        "youtube_history", "backdrop_videos", "animated_covers", "music_video_canvas",
        "report_plays", "home_shelves", "clip_cache_mb", "preload_songs", "offline_mode",
        "wide_player_layout", ForkAppIconSettings.KEY,
    )

    private val CHUNK = Regex("""^(.*)\.\d+$""")

    internal fun isPreservedUserDataKey(rawKey: String): Boolean {
        if (rawKey == PENDING_KEY) return false
        val key = CHUNK.matchEntire(rawKey)?.groupValues?.get(1) ?: rawKey
        if (key in PRESERVED_KEYS) return true
        if (PRESERVED_PREFIXES.any { rawKey.startsWith(it) }) return true
        val lower = key.lowercase(Locale.ROOT)
        return SECRET_PARTS.any { it in lower }
    }

    private fun node(path: String): Preferences = Preferences.userRoot().node(path)

    // ---- The resets ---------------------------------------------------------------------------

    /** Every key of [main] but the preserved ones, and [FORK_NODE_SETTINGS] of [fork]. */
    internal fun resetSettings(main: Preferences, fork: Preferences) {
        runCatching { main.keys() }.getOrDefault(emptyArray()).forEach { key ->
            if (!isPreservedUserDataKey(key)) main.remove(key)
        }
        runCatching { main.flush() }
        runCatching { fork.keys() }.getOrDefault(emptyArray()).forEach { key ->
            val base = CHUNK.matchEntire(key)?.groupValues?.get(1) ?: key
            if (base in FORK_NODE_SETTINGS) fork.remove(key)
        }
        runCatching { fork.flush() }
    }

    /** Every key of every node under each of [roots] (the nodes themselves stay), then [clearCaches]. */
    internal fun resetAllAppData(roots: List<Preferences>, clearCaches: () -> Unit) {
        roots.forEach { root ->
            runCatching {
                clearTree(root)
                root.flush()
            }.onFailure { DesktopTrackLog.log("reset: ${root.absolutePath()} not cleared: ${it.javaClass.simpleName}") }
        }
        runCatching { clearCaches() }
    }

    private fun clearTree(node: Preferences) {
        node.childrenNames().forEach { child -> clearTree(node.node(child)) }
        node.clear()
    }

    private fun clearCaches() {
        val freed = DesktopMediaCache.clear()
        DesktopArtworkCache.clear()
        DesktopTrackLog.log("reset: media cache cleared (${freed / 1024 / 1024} MB)")
    }

    // ---- Asked for now, done at the next start --------------------------------------------------

    /** Leaves [mode] for [applyPending]; the caller then restarts. */
    internal fun schedule(mode: ForkResetMode, main: Preferences = node(MAIN_NODE)) {
        main.put(PENDING_KEY, mode.name)
        main.flush()
    }

    /** The reset [schedule] left, if any; the key is gone afterwards whatever it held. */
    internal fun applyPending(
        main: Preferences,
        fork: Preferences,
        allRoots: List<Preferences>,
        clearCaches: () -> Unit,
    ): ForkResetMode? {
        val asked = main.get(PENDING_KEY, null) ?: return null
        main.remove(PENDING_KEY)
        runCatching { main.flush() }
        val mode = ForkResetMode.entries.firstOrNull { it.name == asked } ?: return null
        when (mode) {
            ForkResetMode.SETTINGS_ONLY -> resetSettings(main, fork)
            ForkResetMode.ALL_DATA -> resetAllAppData(allRoots, clearCaches)
        }
        return mode
    }

    /** Fork: in `main`, after [ForkPortable.install], before anything reads a setting. */
    fun applyPending() {
        runCatching {
            val main = node(MAIN_NODE)
            if (main.get(PENDING_KEY, null) == null) return
            val done = applyPending(
                main = main,
                fork = node(FORK_NODE),
                allRoots = listOf(main, node(STATS_NODE), node(SPOTIFY_WEB_NODE), node(FORK_TREE)),
                clearCaches = ::clearCaches,
            )
            DesktopTrackLog.log("reset: ${done?.name ?: "unknown request ignored"}")
        }.onFailure { DesktopTrackLog.log("reset: failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    // ---- The restart --------------------------------------------------------------------------

    /**
     * What starts this copy of BitChord again: the portable folder's `BitChord.exe` (the owner's
     * install, [ForkUpdater.appFolder]), else Revived's order (AppImage, jpackage launcher, this
     * process's own command line). On Windows a process's arguments are usually not readable, and
     * a bare `java` would start nothing, so that last one needs its arguments.
     */
    internal fun resolveRelaunchCommand(
        portableExe: Path?,
        appImagePath: String?,
        jpackageAppPath: String?,
        processCommand: String?,
        processArguments: List<String>,
    ): List<String>? {
        portableExe?.takeIf(Files::isRegularFile)?.let { return listOf(it.toAbsolutePath().normalize().toString()) }
        for (candidate in listOf(appImagePath, jpackageAppPath)) {
            val path = candidate?.takeIf(String::isNotBlank)?.let { runCatching { Path.of(it) }.getOrNull() } ?: continue
            if (Files.isRegularFile(path)) return listOf(path.toAbsolutePath().normalize().toString())
        }
        val command = processCommand?.takeIf(String::isNotBlank) ?: return null
        if (processArguments.isEmpty()) return null
        return listOf(command) + processArguments
    }

    private fun relaunchCommand(): List<String>? = resolveRelaunchCommand(
        portableExe = ForkUpdater.appFolder?.resolve("BitChord.exe"),
        appImagePath = if (DesktopPlatform.isLinux) System.getenv("APPIMAGE") else null,
        jpackageAppPath = System.getProperty("jpackage.app-path"),
        processCommand = runCatching { ProcessHandle.current().info().command().orElse(null) }.getOrNull(),
        processArguments = runCatching { ProcessHandle.current().info().arguments().orElse(emptyArray()).toList() }.getOrDefault(emptyList()),
    )

    /**
     * Starts a new BitChord and quits this one the tray's way (engine stopped first, then exit).
     * The single-instance claim is let go first: otherwise the new start finds this window still
     * answering, shows it and ends itself. It then waits for this process's lock, so it reads the
     * settings only after this one has written its last. Returns a message when nothing could be
     * started; the reset then happens at the listener's next start.
     */
    fun relaunch(): String? {
        val command = relaunchCommand()
            ?: return "BitChord could not restart itself. Close it and start it again to finish the reset."
        return runCatching {
            ForkSingleInstance.release()
            // Input stays a pipe, closed at once: Redirect.DISCARD is for output only.
            ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
                .outputStream.close()
            DesktopTrackLog.log("reset: restarting")
            javax.swing.SwingUtilities.invokeLater { DesktopTrayMenu.forkQuit() }
        }.exceptionOrNull()?.let { error ->
            "BitChord could not restart itself (${error.message ?: error.javaClass.simpleName}). Close it and start it again to finish the reset."
        }
    }
}

/** Advanced options: Revived's two reset rows, each behind its confirmation. */
@Composable
internal fun ForkResetRows() {
    var pending by remember { mutableStateOf<ForkResetMode?>(null) }
    SettingsRow(
        DesktopIcons.Actions.Refresh,
        "Reset settings",
        "Restore all settings to defaults while keeping accounts, logins, playlists, history and downloads",
    ) { pending = ForkResetMode.SETTINGS_ONLY }
    SettingsRow(
        DesktopIcons.Actions.DeleteSweep,
        "Reset all app data",
        "Clear all settings, accounts, playlists, listening stats and caches",
    ) { pending = ForkResetMode.ALL_DATA }
    pending?.let { mode -> ForkResetConfirmationDialog(mode, onDismiss = { pending = null }) }
}

/**
 * Revived's `DesktopResetConfirmationDialog` in our dialog frame. Nothing is changed until the
 * destructive button is pressed: a click outside, Escape or Cancel leaves everything as it was.
 */
@Composable
private fun ForkResetConfirmationDialog(mode: ForkResetMode, onDismiss: () -> Unit) {
    var resetting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val title = when (mode) {
        ForkResetMode.SETTINGS_ONLY -> "Reset settings?"
        ForkResetMode.ALL_DATA -> "Reset all app data?"
    }
    val body = when (mode) {
        ForkResetMode.SETTINGS_ONLY ->
            "All appearance, audio, playback, lyrics and window settings will be restored to their defaults. " +
                "Your accounts and logins, music sources and addons, playlists, liked songs, history, listening stats, " +
                "downloads and Navidrome server will be kept.\n\nBitChord will restart."
        ForkResetMode.ALL_DATA ->
            "All settings, signed-in accounts and logins, the Navidrome server, music sources, playlists, liked songs, " +
                "history, listening stats and the media cache of this BitChord will be cleared. This can't be undone. " +
                "Downloaded and offline song files stay on disk.\n\nBitChord will restart."
    }
    // A window-level Dialog, as ForkUpdaterUi's: drawn from a row inside Settings' list, a frame
    // filling "the whole size" would only fill the row's list item.
    Dialog(
        onDismissRequest = { if (!resetting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ForkFlyoutCard(Modifier.padding(16.dp).widthIn(max = 480.dp).fillMaxWidth()) {
            Column(Modifier.padding(bottom = 8.dp)) {
                ForkDialogHeading(title)
                Spacer(Modifier.height(10.dp))
                Text(
                    body,
                    color = DesktopSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 22.dp),
                )
                error?.let { ForkDialogError(it) }
                Spacer(Modifier.height(10.dp))
                ForkDialogButtons(
                    busy = resetting,
                    confirmLabel = when (mode) {
                        ForkResetMode.SETTINGS_ONLY -> if (resetting) "Restarting…" else "Reset & Restart"
                        ForkResetMode.ALL_DATA -> if (resetting) "Restarting…" else "Reset All & Restart"
                    },
                    onConfirm = {
                        resetting = true
                        error = null
                        scope.launch {
                            val failure = withContext(Dispatchers.IO) {
                                runCatching { ForkSettingsReset.schedule(mode) }.exceptionOrNull()?.let {
                                    "The reset could not be saved (${it.message ?: it.javaClass.simpleName}). Nothing was changed."
                                } ?: ForkSettingsReset.relaunch()
                            }
                            if (failure != null) {
                                resetting = false
                                error = failure
                            }
                        }
                    },
                    onDismiss = onDismiss,
                )
            }
        }
    }
}
