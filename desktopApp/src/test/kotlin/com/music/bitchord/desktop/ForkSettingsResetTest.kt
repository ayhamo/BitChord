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
    fun `reset settings keeps the sources, addons and yt-dlp path and resets the Listen Together button`() {
        val main = main()
        main.put("source_jiosaavn_enabled", "false")
        main.put("source_addon-x_enabled", "true")
        main.put("fork_addon_ua_addon-x", "Mozilla/5.0")
        main.put("fork_addon_quality_addon-x", "LOSSLESS")
        main.put("fork_addon_quality_options_addon-x", "a,b")
        main.put("fork_ytdlp_path", "D:/tools/yt-dlp.exe")
        main.put("fork_ytdlp_enabled", "true")
        main.put("show_listen_together_button", "false")
        main.put("listen_together_server", "wss://lt.example")

        ForkSettingsReset.resetSettings(main, fork())

        val left = main.keys().toSet()
        for (kept in listOf(
            "source_jiosaavn_enabled", "source_addon-x_enabled", "fork_addon_ua_addon-x", "fork_addon_quality_addon-x",
            "fork_addon_quality_options_addon-x", "fork_ytdlp_path", "listen_together_server",
        )) {
            assertTrue(kept in left, kept)
        }
        assertFalse("fork_ytdlp_enabled" in left)
        assertFalse("show_listen_together_button" in left)
    }

    @Test
    fun `reset settings puts the Revived switches of the fork node back and leaves its other stores`() {
        val fork = fork()
        val switches = mapOf(
            "use_old_explore_cards" to "true", "revived_artist_page" to "false", "window_buttons_style" to "WINDOWS",
            "enable_old_top_music_player_style" to "true", "pip_on_close" to "true", "pip_lyrics" to "false",
            "pip_pinned" to "false", "pip_bounds" to "1,2,300,200", ForkAppIconSettings.KEY to "LIGHT",
        )
        switches.forEach { (key, value) -> fork.put(key, value) }
        // The canvas settings' own store and anything unknown: not this reset's to drop.
        fork.put("canvas_order", "apple,tidal")
        fork.put("some_future_store_entry", "x")

        ForkSettingsReset.resetSettings(main(), fork)

        assertEquals(setOf("canvas_order", "some_future_store_entry"), fork.keys().toSet())
        // The real key names, through their owners' constants.
        assertTrue(switches.keys.all { it in ForkSettingsReset.FORK_NODE_SETTINGS })
    }

    @Test
    fun `a reset saved before a failed restart can be called off`() {
        val main = main()
        main.put("desktop_ui_scale_percent", "125")
        ForkSettingsReset.schedule(ForkResetMode.ALL_DATA, main)
        ForkSettingsReset.unschedule(main)
        var cleared = false
        assertNull(ForkSettingsReset.applyPending(main, fork(), allRoots()) { cleared = true })
        assertEquals("125", main.get("desktop_ui_scale_percent", null))
        assertFalse(cleared)
        // The failure text says the reset is still saved and how to call it off.
        val text = ForkSettingsReset.relaunchFailed("boom")
        assertTrue("boom" in text && "saved" in text && "Cancel reset" in text, text)
    }

    @Test
    fun `the resets are offered only in the portable app`() {
        assertFalse(ForkSettingsReset.offered(null))
        assertTrue(ForkSettingsReset.offered(temp.toPath()))
    }

    @Test
    fun `reset all empties the cache's own folders and nothing outside them`() {
        val cache = File(temp, "data/.cache/bitchord/media").apply { mkdirs() }
        val inside = listOf(
            "audio_ranges/abc.span", "audio_ranges/songs.index", "navidrome_preload/nd-1.flac",
            "navidrome_lyrics/x.lrc", "fork_canvas/video/clip.mp4", "fork_canvas/choices.json", "home/home-v1.json",
        ).map { File(cache, it).apply { parentFile.mkdirs(); writeText("cached") } }
        // Not the reset's: a loose cache file (DesktopMediaCache.clear's), an unknown folder, and the
        // downloads and offline copies outside the cache.
        val loose = File(cache, "clip.mp4").apply { writeText("clip") }
        val unknown = File(cache, "someone_elses/file.bin").apply { parentFile.mkdirs(); writeText("keep") }
        val download = File(temp, "Music/BitChord/song.m4a").apply { parentFile.mkdirs(); writeText("audio") }
        val offline = File(temp, "data/.local/share/bitchord/offline/song.flac").apply { parentFile.mkdirs(); writeText("audio") }

        val freed = ForkSettingsReset.clearCacheFolders(cache.toPath())

        assertTrue(inside.none { it.exists() })
        assertEquals(inside.size * "cached".length.toLong(), freed)
        for (name in ForkSettingsReset.CACHE_FOLDERS) assertTrue(File(cache, name).isDirectory, name)
        assertTrue(loose.isFile && unknown.isFile && download.isFile && offline.isFile)
    }

    @Test
    fun `reset all does not follow a link out of the cache`() {
        val cache = File(temp, "cache").apply { mkdirs() }
        val outside = File(temp, "precious").apply { mkdirs() }
        val keep = File(outside, "song.flac").apply { writeText("audio") }
        val linked = runCatching { Files.createSymbolicLink(File(cache, "fork_canvas").toPath(), outside.toPath()) }.isSuccess
        val inner = File(cache, "audio_ranges").apply { mkdirs() }
        val innerLinked = runCatching { Files.createSymbolicLink(File(inner, "link").toPath(), outside.toPath()) }.isSuccess
        if (!linked && !innerLinked) return // no symbolic links on this file system / account

        ForkSettingsReset.clearCacheFolders(cache.toPath())

        assertTrue(keep.isFile)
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
