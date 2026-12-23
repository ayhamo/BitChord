package com.music.bitchord.fork

import com.music.bitchord.data.stats.StoredBucket
import com.music.bitchord.data.stats.TrackEntry
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Phone sides of the Spotify fixes of audit 2026-11-28 (#1 the Replay merge, #9 nothing at launch for non-users). */
class ForkSpotifyAuditPhoneTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun encode(b: StoredBucket) = json.encodeToString(StoredBucket.serializer(), b)
    private fun decode(f: File) = json.decodeFromString(StoredBucket.serializer(), f.readText())
    private fun bucket(month: String, vararg tracks: Pair<String, Long>) = StoredBucket(month = month, tracks = tracks.map { (id, ms) -> TrackEntry(id = id, ms = ms) })
    private val addSpotifyPlay: (StoredBucket) -> StoredBucket = { b -> b.copy(tracks = b.tracks + TrackEntry(id = "spotify:x", ms = 200_000)) }

    @Test
    fun onlyTheMonthsWithPlaysAreRewrittenAndAnUnreadableOneIsLeftAlone() {
        val dir = Files.createTempDirectory("fork-stats").toFile()
        try {
            File(dir, "2026-09.json").writeText(encode(bucket("2026-09", "a" to 1000L)))
            File(dir, "2026-10.json").writeText("{ not json")
            val untouched = File(dir, "2026-09.json").readText()
            // The open month: in memory only, newer than its file.
            val open = bucket("2026-11", "live" to 5000L)
            File(dir, "2026-11.json").writeText(encode(bucket("2026-11", "live" to 1000L)))
            val adopted = HashMap<String, StoredBucket>()

            val written = ForkStatsMonths.merge(
                dir,
                mapOf("2026-10" to addSpotifyPlay, "2026-11" to addSpotifyPlay, "2026-12" to addSpotifyPlay),
                current = { k ->
                    if (k == "2026-11") open
                    else File(dir, "$k.json").takeIf { it.exists() }?.let { runCatching { decode(it) }.getOrNull() }
                },
                encode = ::encode,
                adopt = { k, b -> adopted[k] = b },
            )

            assertEquals(setOf("2026-11", "2026-12"), written)
            // Not deleted, not rewritten.
            assertEquals(untouched, File(dir, "2026-09.json").readText())
            assertEquals("{ not json", File(dir, "2026-10.json").readText())
            // Built on the open month's own bucket, so nothing the player sampled since its last flush is lost.
            assertEquals(listOf("live" to 5000L, "spotify:x" to 200_000L), decode(File(dir, "2026-11.json")).tracks.map { it.id to it.ms })
            assertEquals(listOf("spotify:x"), decode(File(dir, "2026-12.json")).tracks.map { it.id })
            assertEquals(setOf("2026-11", "2026-12"), adopted.keys)
            assertFalse(dir.listFiles()!!.any { it.name.endsWith(".tmp") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun spotifyIsSetUpAtLaunchOnlyForSomeoneWhoUsesIt() {
        assertFalse(ForkSpotifyStartup.inUse(false, emptySet()))
        assertFalse(ForkSpotifyStartup.inUse(false, setOf("spotify_client_id", "spotify_user_name")))
        assertTrue(ForkSpotifyStartup.inUse(true, emptySet()))
        assertTrue(ForkSpotifyStartup.inUse(false, setOf("spotify_on_likes")))
    }
}
