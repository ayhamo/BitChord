package com.music.bitchord.playback.smart.automixv2

import com.music.bitchord.data.model.Song
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Audit 2026-11-28 item 17: Best Mix notes queue songs without a length; that note must not wipe the length the
 * playing service noted, and a row picked without a length must not be kept on disk for good.
 */
class ForkAppleLookupLengthTest {

    private lateinit var dir: File
    private var before: ((String) -> String?)? = null
    private var asks = 0

    // Apple has the single (200 s) and the extended cut (300 s) under the same title
    private val search = """{"results":{"songs":{"data":[
        {"id":"a1","attributes":{"name":"Long Night","artistName":"Lumen","durationInMillis":200000}},
        {"id":"a2","attributes":{"name":"Long Night","artistName":"Lumen","durationInMillis":300000}}]}}}"""

    @BeforeTest
    fun setUp() {
        dir = Files.createTempDirectory("apple-length").toFile()
        ForkAppleAnalysisStore.install(dir)
        before = ForkAppleAnalysisStore.ampGet
        ForkAppleAnalysisStore.ampGet = { url ->
            asks++
            when {
                "/search?" in url -> search
                "/audio-analysis?ids=" in url -> """{"data":[{"id":"${url.substringAfter("ids=")}","attributes":{}}]}"""
                else -> null
            }
        }
    }

    @AfterTest
    fun tearDown() {
        ForkAppleAnalysisStore.ampGet = before
        dir.deleteRecursively()
    }

    private fun attrsFile(id: String) = File(File(dir, ForkAppleAnalysisStore.DIR_NAME), "$id.attrs.json")

    private fun song(id: String) = Song(videoId = id, title = "Long Night", artist = "Lumen", thumbnailUrl = null, durationText = null)

    @Test
    fun aNoteWithoutALengthKeepsTheKnownOne() {
        val id = "lenKept1"
        ForkAppleAnalysisStore.noteSong(id, "Long Night", "Lumen", null, 300.0) // the playing service
        ForkAppleAnalysisStore.noteSong(song(id)) // Best Mix, no durationText
        assertEquals("a2", ForkAppleAnalysisStore.lookup(id)?.appleId)
        assertTrue(attrsFile(id).isFile)
    }

    @Test
    fun aRowPickedWithoutALengthIsNotKeptForGood() {
        val id = "lenGuess1"
        ForkAppleAnalysisStore.noteSong(song(id))
        val guess = ForkAppleAnalysisStore.lookup(id)
        assertTrue(guess != null)
        assertFalse(attrsFile(id).isFile, "a row picked without a length is not written")
        // the same session without a length: reused, no new request
        val n = asks
        ForkAppleAnalysisStore.lookup(id)
        assertEquals(n, asks)
        // once the length is known it is looked up again and the right cut kept
        ForkAppleAnalysisStore.noteSong(id, "Long Night", "Lumen", null, 300.0)
        assertEquals("a2", ForkAppleAnalysisStore.lookup(id)?.appleId)
        assertTrue(attrsFile(id).isFile)
    }
}
