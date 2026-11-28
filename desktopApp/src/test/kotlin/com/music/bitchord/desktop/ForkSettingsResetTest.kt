package com.music.bitchord.desktop

import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Revived v1.10.1's DesktopSettingsResetTest, on our reset: every tree here is a portable-style
 * `data\prefs` in a temp folder ([ForkFilePreferences.rootAt]), never the real preferences.
 */
class ForkSettingsResetTest {
    private val temp: File = Files.createTempDirectory("fork-reset-test").toFile()
    private val root: Preferences = ForkFilePreferences.rootAt(File(temp, "data/prefs/user"))

    private fun main() = root.node(ForkSettingsReset.MAIN_NODE)
    private fun fork() = root.node(ForkSettingsReset.FORK_NODE)
    private fun allRoots() = listOf(
        main(),
        root.node(ForkSettingsReset.STATS_NODE),
        root.node(ForkSettingsReset.SPOTIFY_WEB_NODE),
        root.node(ForkSettingsReset.FORK_TREE),
    )

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun `reset settings clears settings and keeps accounts, logins, library and the welcome flag`() {
        val main = main()
        // Settings, and an unknown key from some other version: removed.
        main.put("desktop_ui_scale_percent", "125")
        main.put("hide_volume_bar", "true")
        main.put("fork_window_x", "10")
        main.put("legacy_setting_xyz", "x")
        main.put("lyrics_sources.0", "chunk")
        // Kept: Revived's user data, and ours.
        main.put("google_accounts_v1.0", "a0")
        main.put("google_accounts_v1.1", "a1")
        main.put("google_cookie_acc-1", "cookie")
        main.put("liked_ids", "song-1")
        main.put("history.0", "h")
        main.put("playlists.0", "p")
        main.put("downloads.0", "d")
        main.put("source_configs_dpapi_v1.0", "sealed")
        main.put("lastfm_session_key", "k")
        main.put("discord_token", "t")
        main.put("paxsenix_api_key_protected", "p")
        main.put("listen_together_nickname", "me")
        main.put("fork_spotify_web_tokens", "t")
        main.put("fork_apple_token_backup", "t")
        main.put("search_entities.0", "s")
        main.put(ForkWelcome.KEY, "true")
        val fork = fork()
        fork.put("wide_player_layout", "Classic")
        fork.put(ForkAppIconSettings.KEY, "LIGHT")
        fork.put("offline_mode", "true")
        fork.put("server_url", "https://music.example")
        fork.put("offline_index.0", "kept")

        ForkSettingsReset.resetSettings(main, fork)

        val left = main.keys().toSet()
        for (gone in listOf("desktop_ui_scale_percent", "hide_volume_bar", "fork_window_x", "legacy_setting_xyz", "lyrics_sources.0")) {
            assertFalse(gone in left, gone)
        }
        for (kept in listOf(
            "google_accounts_v1.0", "google_accounts_v1.1", "google_cookie_acc-1", "liked_ids", "history.0",
            "playlists.0", "downloads.0", "source_configs_dpapi_v1.0", "lastfm_session_key", "discord_token",
            "paxsenix_api_key_protected", "listen_together_nickname", "fork_spotify_web_tokens",
            "fork_apple_token_backup", "search_entities.0", ForkWelcome.KEY,
        )) {
            assertTrue(kept in left, kept)
        }
        assertEquals(setOf("server_url", "offline_index.0"), fork.keys().toSet())
    }

    @Test
    fun `reset all clears every node of this app and its caches, and nothing else`() {
        val main = main()
        main.put("google_accounts_v1.0", "a")
        main.put("desktop_ui_scale_percent", "125")
        main.node("child").put("x", "1")
        root.node(ForkSettingsReset.STATS_NODE).put("buckets", "99")
        root.node(ForkSettingsReset.SPOTIFY_WEB_NODE).put("fork_spotify_web_tokens", "t")
        fork().put("server_url", "https://music.example")
        root.node("com/music/bitchord/handoff").put("last", "x")
        // Another program's preferences in the same store, and a downloaded file: untouched.
        root.node("com/other/app").put("keep", "1")
        val song = File(temp, "data/.local/share/bitchord/offline/song.flac").apply { parentFile.mkdirs(); writeText("audio") }
        var cachesCleared = false

        ForkSettingsReset.resetAllAppData(allRoots()) { cachesCleared = true }

        assertTrue(main.keys().isEmpty())
        assertTrue(main.node("child").keys().isEmpty())
        assertTrue(root.node(ForkSettingsReset.STATS_NODE).keys().isEmpty())
        assertTrue(root.node(ForkSettingsReset.SPOTIFY_WEB_NODE).keys().isEmpty())
        assertTrue(fork().keys().isEmpty())
        assertTrue(root.node("com/music/bitchord/handoff").keys().isEmpty())
        assertTrue(cachesCleared)
        assertEquals("1", root.node("com/other/app").get("keep", null))
        assertTrue(song.isFile)
        // The settings folder stays, so the portable first-start import is not run again.
        assertTrue(File(temp, "data/prefs/user").isDirectory)
    }

    @Test
    fun `nothing changes until a reset is scheduled, and a scheduled one runs once`() {
        val main = main()
        main.put("desktop_ui_scale_percent", "125")
        var cleared = false
        assertNull(ForkSettingsReset.applyPending(main, fork(), allRoots()) { cleared = true })
        assertEquals("125", main.get("desktop_ui_scale_percent", null))

        ForkSettingsReset.schedule(ForkResetMode.SETTINGS_ONLY, main)
        assertEquals(ForkResetMode.SETTINGS_ONLY, ForkSettingsReset.applyPending(main, fork(), allRoots()) { cleared = true })
        assertNull(main.get("desktop_ui_scale_percent", null))
        assertNull(main.get(ForkSettingsReset.PENDING_KEY, null))
        assertFalse(cleared)
        assertNull(ForkSettingsReset.applyPending(main, fork(), allRoots()) { cleared = true })
    }

    @Test
    fun `a scheduled reset of all data clears accounts too`() {
        val main = main()
        main.put("google_accounts_v1.0", "a")
        var cleared = false
        ForkSettingsReset.schedule(ForkResetMode.ALL_DATA, main)
        assertEquals(ForkResetMode.ALL_DATA, ForkSettingsReset.applyPending(main, fork(), allRoots()) { cleared = true })
        assertTrue(main.keys().isEmpty())
        assertTrue(cleared)
    }

    @Test
    fun `an unknown pending value is dropped without resetting`() {
        val main = main()
        main.put("desktop_ui_scale_percent", "125")
        main.put(ForkSettingsReset.PENDING_KEY, "EVERYTHING")
        assertNull(ForkSettingsReset.applyPending(main, fork(), allRoots()) {})
        assertEquals("125", main.get("desktop_ui_scale_percent", null))
        assertNull(main.get(ForkSettingsReset.PENDING_KEY, null))
    }

    @Test
    fun `the restart prefers the portable exe, then AppImage, jpackage and a full command line`() {
        val exe = File(temp, "BitChord Portable/BitChord.exe").apply { parentFile.mkdirs(); writeText("exe") }.toPath()
        val image = File(temp, "BitChord.AppImage").apply { writeText("img") }.toPath()
        val jpackage = File(temp, "bitchord").apply { writeText("bin") }.toPath()
        val args = listOf("-cp", "app.jar", "MainKt")
        assertEquals(
            listOf(exe.toAbsolutePath().normalize().toString()),
            ForkSettingsReset.resolveRelaunchCommand(exe, image.toString(), jpackage.toString(), "/usr/bin/java", args),
        )
        assertEquals(
            listOf(image.toAbsolutePath().normalize().toString()),
            ForkSettingsReset.resolveRelaunchCommand(null, image.toString(), jpackage.toString(), "/usr/bin/java", args),
        )
        assertEquals(
            listOf(jpackage.toAbsolutePath().normalize().toString()),
            ForkSettingsReset.resolveRelaunchCommand(temp.toPath().resolve("missing.exe"), null, jpackage.toString(), "/usr/bin/java", args),
        )
        assertEquals(listOf("/usr/bin/java") + args, ForkSettingsReset.resolveRelaunchCommand(null, null, null, "/usr/bin/java", args))
        // Windows hides other processes' arguments: a bare java would start nothing.
        assertNull(ForkSettingsReset.resolveRelaunchCommand(null, null, null, "C:/runtime/bin/javaw.exe", emptyList()))
        assertNull(ForkSettingsReset.resolveRelaunchCommand(null, null, null, null, emptyList()))
    }
}
