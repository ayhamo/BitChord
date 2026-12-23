package com.music.bitchord.data.spotify

import com.music.bitchord.data.spotify.ForkSpotifyExport.FileKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fork: [ForkSpotifyExport], the data-download reader ported from Prism's SpotifyExport.kt. */
class ForkSpotifyExportTest {

    private val extended = """
        [
          {"ts":"2024-03-01T10:00:30Z","ms_played":200000,"master_metadata_track_name":"Song A",
           "master_metadata_album_artist_name":"Artist A","master_metadata_album_album_name":"Album A",
           "spotify_track_uri":"spotify:track:aaa","reason_end":"trackdone","skipped":false},
          {"ts":"2024-03-01T10:05:00Z","ms_played":12000,"master_metadata_track_name":"Song B",
           "master_metadata_album_artist_name":"Artist B","master_metadata_album_album_name":null,
           "spotify_track_uri":"spotify:track:bbb","reason_end":"fwdbtn","skipped":null},
          {"ts":"2024-03-01T10:06:00Z","ms_played":9000,"master_metadata_track_name":"Song C",
           "master_metadata_album_artist_name":"Artist C","spotify_track_uri":"spotify:track:ccc",
           "reason_end":"endplay","skipped":true},
          {"ts":"2024-03-01T11:00:00Z","ms_played":1000000,"master_metadata_track_name":null,
           "master_metadata_album_artist_name":null,"episode_name":"A podcast"}
        ]
    """.trimIndent()

    private val account = """
        [
          {"endTime":"2024-03-01 10:00","artistName":"Artist A","trackName":"Song A","msPlayed":200000},
          {"endTime":"2024-03-02 09:15","artistName":"Unknown Artist","trackName":"Unknown Track","msPlayed":60000},
          {"endTime":"2024-03-02 09:20","artistName":"Artist D","trackName":"Song D","msPlayed":45000}
        ]
    """.trimIndent()

    private val library = """
        {"tracks":[{"artist":"Artist A","album":"Album A","track":"Song A","uri":"spotify:track:aaa"},
                   {"artist":"Artist A","album":"Album A","track":"Song A","uri":"spotify:track:aaa"}],
         "albums":[{"artist":"Artist A","album":"Album A","uri":"spotify:album:x"}],
         "artists":[{"name":"Artist A","uri":"spotify:artist:y"}],
         "shows":[],"episodes":[]}
    """.trimIndent()

    private val playlists = """
        {"playlists":[{"name":"Road","lastModifiedDate":"2024-01-01","items":[
            {"track":{"trackName":"Song A","artistName":"Artist A","albumName":"Album A","trackUri":"spotify:track:aaa"},"episode":null,"localTrack":null},
            {"track":null,"episode":{"episodeName":"Ep"},"localTrack":null}
        ]}]}
    """.trimIndent()

    @Test
    fun `extended history rows`() {
        val parsed = ForkSpotifyExport.parse(listOf("Streaming_History_Audio_2024_0.json" to extended))
        assertEquals(3, parsed.plays.size, "the podcast row is left out")
        val a = parsed.plays[0]
        assertEquals("Song A", a.title)
        assertEquals("Artist A", a.artist)
        assertEquals("Album A", a.album)
        assertEquals("spotify:track:aaa", a.uri)
        assertEquals(Instant.parse("2024-03-01T10:00:30Z").toEpochMilli(), a.playedAt)
        assertEquals(200_000, a.msPlayed)
        assertTrue(a.full)
        assertFalse(a.skipped)
        val b = parsed.plays[1]
        assertTrue(b.skipped, "fwdbtn is a skip even with skipped null")
        assertFalse(b.full)
        assertNull(b.album)
        assertTrue(parsed.plays[2].skipped)
        assertEquals(setOf(FileKind.EXTENDED), parsed.kinds)
    }

    @Test
    fun `older endsong files are extended history`() {
        assertEquals(FileKind.EXTENDED, ForkSpotifyExport.kindOf("MyData/endsong_0.json"))
        assertEquals(FileKind.ACCOUNT, ForkSpotifyExport.kindOf("StreamingHistory0.json"))
        assertNull(ForkSpotifyExport.kindOf("StreamingHistory_podcast_0.json"))
        assertNull(ForkSpotifyExport.kindOf("Streaming_History_Video_2020.json"))
        assertEquals(FileKind.PLAYLISTS, ForkSpotifyExport.kindOf("Playlist1.json"))
        assertEquals(FileKind.LIBRARY, ForkSpotifyExport.kindOf("YourLibrary.json"))
    }

    @Test
    fun `account history drops unknown tracks and reads utc minutes`() {
        val parsed = ForkSpotifyExport.parse(listOf("StreamingHistory_music_0.json" to account))
        assertEquals(listOf("Song A", "Song D"), parsed.plays.map { it.title })
        assertEquals(Instant.parse("2024-03-01T10:00:00Z").toEpochMilli(), parsed.plays[0].playedAt)
        assertFalse(parsed.plays[0].full)
        assertNull(parsed.plays[0].uri)
        assertEquals(0, parsed.droppedAccountPlays)
    }

    @Test
    fun `extended history wins over account history`() {
        val parsed = ForkSpotifyExport.parse(
            listOf("StreamingHistory_music_0.json" to account, "Streaming_History_Audio_2024_0.json" to extended),
        )
        assertEquals(3, parsed.plays.size)
        assertTrue(parsed.plays.all { it.uri != null })
        assertEquals(2, parsed.droppedAccountPlays)
        assertEquals(setOf(FileKind.ACCOUNT, FileKind.EXTENDED), parsed.kinds)
    }

    @Test
    fun `library and playlists`() {
        val parsed = ForkSpotifyExport.parse(
            listOf("YourLibrary.json" to library, "Playlist1.json" to playlists, "Userdata.json" to "{}"),
        )
        assertEquals(1, parsed.library.liked.size, "the same track twice is one")
        assertEquals(ForkSpotifyExport.Album("Album A", "Artist A"), parsed.library.albums.single())
        assertEquals(listOf("Artist A"), parsed.library.artists)
        val road = parsed.library.playlists.single()
        assertEquals("Road", road.name)
        assertEquals(listOf("Song A"), road.tracks.map { it.title }, "the episode is skipped")
        assertEquals(1, parsed.skippedFiles)
        assertTrue(parsed.plays.isEmpty())
    }

    @Test
    fun `zip input with folders and a BOM`() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("Spotify Extended Streaming History/"))
                z.closeEntry()
                z.putNextEntry(ZipEntry("Spotify Extended Streaming History/Streaming_History_Audio_2024_0.json"))
                z.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + extended.toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("Spotify Extended Streaming History/ReadMeFirst_ExtendedStreamingHistory.pdf"))
                z.write(ByteArray(10))
                z.closeEntry()
                z.putNextEntry(ZipEntry("Spotify Account Data/StreamingHistory_music_0.json"))
                z.write(account.toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("Spotify Account Data/YourLibrary.json"))
                z.write(library.toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("Spotify Account Data/Identity.json"))
                z.write("{}".toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        // A SAF name without an extension: the zip is told by its signature.
        val parsed = ForkSpotifyExport.read("document", ByteArrayInputStream(bytes))
        assertEquals(3, parsed.plays.size)
        assertEquals(2, parsed.droppedAccountPlays)
        assertEquals(1, parsed.library.liked.size)
        assertEquals(1, parsed.skippedFiles)
    }

    @Test
    fun `a single json file`() {
        val parsed = ForkSpotifyExport.read("StreamingHistory_music_0.json", ByteArrayInputStream(account.toByteArray()))
        assertEquals(2, parsed.plays.size)
    }

    @Test
    fun `a cut-short file reads as nothing rather than failing`() {
        val parsed = ForkSpotifyExport.parse(listOf("Streaming_History_Audio_2024_0.json" to extended.take(120)))
        assertTrue(parsed.plays.isEmpty())
    }

    @Test
    fun `song keys fold features, brackets and tails but keep other scripts`() {
        assertEquals(
            ForkSpotifyExport.songKey("Song (feat. X) - Remastered 2011", "Artist feat. X"),
            ForkSpotifyExport.songKey("song", "ARTIST"),
        )
        assertEquals("夜に駆ける|yoasobi", ForkSpotifyExport.songKey("夜に駆ける", "YOASOBI"))
        assertEquals("beyonce", ForkSpotifyExport.norm("Beyoncé"))
    }
}
