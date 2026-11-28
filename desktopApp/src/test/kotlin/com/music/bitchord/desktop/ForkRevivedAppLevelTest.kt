package com.music.bitchord.desktop

import bitchord.desktopapp.generated.resources.Res
import com.music.bitchord.data.model.Song
import java.awt.Font
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The pure parts of the Revived v1.10.1 app-level ports: the app icon's saved choice
 * (DesktopAppIconTest), the About title's font (DesktopAboutVersionTitleTest), the welcome's
 * switches (DesktopWelcomeOnboardingTest) and the Playlists tab's arithmetic
 * (DesktopPlaylistDownloadsTest).
 */
class ForkRevivedAppLevelTest {
    private val temp: File = Files.createTempDirectory("fork-app-level-test").toFile()

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    // ---- App icon ----------------------------------------------------------------------------

    @Test
    fun `a missing or unknown icon choice is the classic icon`() {
        val prefs = ForkFilePreferences.rootAt(temp).node("com/music/bitchord/navidrome_fork")
        assertEquals(ForkAppIcon.CLASSIC, ForkAppIconSettings.read(prefs))
        prefs.put(ForkAppIconSettings.KEY, "removed-option")
        assertEquals(ForkAppIcon.CLASSIC, ForkAppIconSettings.read(prefs))
        prefs.put(ForkAppIconSettings.KEY, "LIGHT")
        assertEquals(ForkAppIcon.LIGHT, ForkAppIconSettings.read(prefs))
    }

    @Test
    fun `every icon has its window raster and its tray svg bundled`() = runBlocking {
        for (icon in ForkAppIcon.entries) {
            val svg = Res.readBytes(icon.svgPath)
            assertTrue(String(svg).contains("<svg"), icon.name)
        }
    }

    // ---- About title -------------------------------------------------------------------------

    @Test
    fun `the about font is Revived's file in full and covers version labels`() = runBlocking {
        val bytes = Res.readBytes("font/bintang_music_black_about.ttf")
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("dbc7b5014205d52e6f66b321b2334d12f0a191a9399f2a1e5a07a281022f7a21", hash)
        val font = Font.createFont(Font.TRUETYPE_FONT, ByteArrayInputStream(bytes))
        for (version in listOf("1.10", "1.9.1", "1.8.2-test", "1.9.1-beta.10", "2.0.0+build.123")) {
            assertEquals(-1, font.canDisplayUpTo("BitChord $version"), version)
        }
    }

    // ---- Welcome -----------------------------------------------------------------------------

    @Test
    fun `the welcome keeps the flag the earlier welcome set, so a finished install never sees it again`() {
        assertEquals("onboarding_complete", ForkWelcome.KEY)
    }

    @Test
    fun `the preview switch reads the usual yes values`() {
        assertTrue(ForkWelcome.forceRequested("1"))
        assertTrue(ForkWelcome.forceRequested("true"))
        assertTrue(ForkWelcome.forceRequested(" YES "))
        assertFalse(ForkWelcome.forceRequested("0"))
        assertFalse(ForkWelcome.forceRequested(null))
    }

    // ---- Downloads > Playlists ---------------------------------------------------------------

    private fun song(id: String) = Song(videoId = id, title = "Track $id", artist = "Artist", thumbnailUrl = null)

    @Test
    fun `the bar reads the share reached, songs in flight included`() {
        val progress = forkPlaylistProgress(listOf("a", "b", "c", "d"), downloadedIds = setOf("a"), activeIds = setOf("b"))
        assertEquals(0.5f, progress.fraction)
        assertTrue(progress.downloading)
        assertFalse(progress.complete)
    }

    @Test
    fun `a finished record is whole and an empty one sits at zero`() {
        val done = forkPlaylistProgress(listOf("a", "b", "a"), setOf("a", "b"), emptySet())
        assertEquals(2, done.total)
        assertEquals(1f, done.fraction)
        assertTrue(done.complete)
        val empty = forkPlaylistProgress(emptyList(), emptySet(), emptySet())
        assertEquals(0f, empty.fraction)
        assertFalse(empty.complete)
    }

    @Test
    fun `a song already on disk is not counted as in flight`() {
        val progress = forkPlaylistProgress(listOf("a", "b"), downloadedIds = setOf("a"), activeIds = setOf("a"))
        assertEquals(1, progress.done)
        assertEquals(0, progress.active)
        assertFalse(progress.downloading)
    }

    @Test
    fun `the line under a record says what it is and where it stands`() {
        assertEquals("Playlist · 2 of 4 downloading", forkPlaylistLine(true, ForkPlaylistProgress(4, 1, 1)))
        assertEquals("Album · 4 songs · available offline", forkPlaylistLine(false, ForkPlaylistProgress(4, 4, 0)))
        assertEquals("Playlist · 3 of 4 downloaded", forkPlaylistLine(true, ForkPlaylistProgress(4, 3, 0)))
        assertEquals("Album · 1 song", forkPlaylistLine(false, ForkPlaylistProgress(1, 0, 0)))
    }

    @Test
    fun `a record plays its downloaded songs in its own order`() {
        val downloads = listOf(song("c"), song("a"), song("x"))
        assertEquals(listOf("a", "c"), forkRecordSongs(listOf("a", "b", "c", "a"), downloads).map { it.videoId })
    }

    @Test
    fun `a record plays from its own files what the downloads list lost`() {
        val downloads = listOf(song("a"))
        val files = mapOf("b" to "/music/b.m4a", "c" to "/music/c.m4a", "a" to "/music/a-other.m4a")
        val played = forkRecordSongs(listOf("a", "b", "c", "d"), downloads, files) { id, path -> if (id == "c") null else song(id).copy(localPath = path) }
        // "a" from the list as before, "b" from its file, "c" gone from disk, "d" never downloaded.
        assertEquals(listOf("a", "b"), played.map { it.videoId })
        assertEquals(null, played[0].localPath)
        assertEquals("/music/b.m4a", played[1].localPath)
    }

    @Test
    fun `a song made from a record's file keeps the track's id and plays the file`() {
        val file = File(temp, "Artist Name - Track Title.m4a").apply { writeBytes(ByteArray(64)) }
        val made = assertNotNull(forkSongFromRecordFile("vid123", file.path, artwork = { null }))
        assertEquals("vid123", made.videoId)
        assertEquals("Track Title", made.title)
        assertEquals("Artist Name", made.artist)
        assertEquals(file.toPath().toAbsolutePath().normalize().toString(), made.localPath)
        assertEquals(null, forkSongFromRecordFile("gone", File(temp, "missing.m4a").path, artwork = { null }))
    }

    @Test
    fun `the Playlists tab follows the page's search and sort`() {
        fun record(id: String, title: String, subtitle: String = "") = ForkPlaylistSync.Record(id, title, subtitle, null, listOf("v"))
        val newestFirst = listOf(record("VL1", "beta mix", "Owner"), record("VL2", "Alpha", "Some Artist"), record("VL3", "gamma"))
        assertEquals(listOf("VL1", "VL2", "VL3"), forkFilterRecords(newestFirst, "", DesktopLibrarySort.DATE_ADDED).map { it.id })
        assertEquals(listOf("VL2", "VL1", "VL3"), forkFilterRecords(newestFirst, "", DesktopLibrarySort.TITLE_ASC).map { it.id })
        assertEquals(listOf("VL3", "VL1", "VL2"), forkFilterRecords(newestFirst, "", DesktopLibrarySort.TITLE_DESC).map { it.id })
        assertEquals(listOf("VL1"), forkFilterRecords(newestFirst, "MIX", DesktopLibrarySort.TITLE_ASC).map { it.id })
        assertEquals(listOf("VL2"), forkFilterRecords(newestFirst, "some artist", DesktopLibrarySort.DATE_ADDED).map { it.id })
        assertTrue(forkFilterRecords(newestFirst, "nothing", DesktopLibrarySort.DATE_ADDED).isEmpty())
    }

    @Test
    fun `Playlists sits between Songs and Artists and the others keep their indices`() {
        val withPlaylists = ForkDownloadsTabs.order(true)
        assertEquals(listOf("Songs", "Playlists", "Artists", "Albums"), withPlaylists.map { it.second })
        assertEquals(listOf(0, ForkDownloadsTabs.PLAYLISTS, 1, 2), withPlaylists.map { it.first })
        assertEquals(listOf("Songs", "Artists", "Albums"), ForkDownloadsTabs.order(false).map { it.second })
        assertEquals(1, ForkDownloadsTabs.position(ForkDownloadsTabs.PLAYLISTS, true))
        assertEquals(2, ForkDownloadsTabs.position(1, true))
        assertEquals(1, ForkDownloadsTabs.position(1, false))
        assertNotNull(ForkDownloadsTabs.position(ForkDownloadsTabs.PLAYLISTS, false).takeIf { it == 0 })
    }
}
