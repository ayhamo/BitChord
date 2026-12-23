package com.music.bitchord

import com.music.bitchord.download.DownloadState
import com.music.bitchord.download.DownloadStore
import com.music.bitchord.download.Downloads
import com.music.bitchord.download.SavedCollection
import com.music.bitchord.download.PendingDownload
import com.music.bitchord.download.forkRecoverable
import com.music.bitchord.download.forkTakeUtf8
import com.music.bitchord.download.inFlightOnlyIn
import com.music.bitchord.fork.OfflineServiceStep
import com.music.bitchord.fork.offlineServiceStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fork: the phone's download fixes of the 2026-11-05 audit that need no device. */
class ForkDownloadFixesTest {

    @Test
    fun `a long CJK title is cut by bytes, not characters`() {
        // 120 CJK characters are 360 bytes; the file system's ceiling is 255 bytes and the download failed.
        val stem = DownloadStore.forkTakeUtf8("日".repeat(120), 200)
        assertTrue(stem.toByteArray(Charsets.UTF_8).size <= 200)
        assertEquals(66, stem.length)
        // Never half a surrogate pair.
        val emoji = DownloadStore.forkTakeUtf8("a" + "🎵".repeat(10), 7)
        assertEquals("a🎵", emoji)
        assertEquals("plain", DownloadStore.forkTakeUtf8("plain", 200))
    }

    /** Audit 2026-11-28 item 19: Android's refusal fails the rows ("Stopped by Android; tap to retry"); any other stop keeps recovery. */
    @Test
    fun `a stop Android forced keeps nothing queued, any other stop keeps the journal`() {
        fun song(id: String) = com.music.bitchord.data.model.Song(videoId = id, title = id, artist = "a", thumbnailUrl = null)
        val jobs = linkedMapOf(
            "a" to PendingDownload.from(song("a"), null),
            "b" to PendingDownload.from(song("b"), null),
        )
        assertEquals(listOf("a", "b"), Downloads.forkRecoverable(linkedSetOf("b", "a"), jobs, refused = false).map { it.videoId })
        assertTrue(Downloads.forkRecoverable(linkedSetOf("b", "a"), jobs, refused = true).isEmpty())
    }

    @Test
    fun `deleting a release calls off its queued and running tracks, not another release's`() {
        val collections = mapOf(
            "one" to SavedCollection(id = "one", title = "One", playlist = false, videoIds = listOf("a", "b", "c")),
            "two" to SavedCollection(id = "two", title = "Two", playlist = false, videoIds = listOf("c")),
        )
        val active = mapOf(
            "a" to DownloadState.Queued,
            "b" to DownloadState.Running(0.5f),
            "c" to DownloadState.Queued,
            "d" to DownloadState.Running(0.1f),
        )
        assertEquals(listOf("a", "b", "d"), Downloads.inFlightOnlyIn("one", collections, setOf("d"), active))
    }

    @Test
    fun `available offline waits for a network out of the foreground`() {
        assertEquals(OfflineServiceStep.LEAVE_FOREGROUND, offlineServiceStep(active = true, allowed = false, inForeground = true))
        assertEquals(OfflineServiceStep.PROMOTE, offlineServiceStep(active = true, allowed = true, inForeground = false))
        assertEquals(OfflineServiceStep.NOTIFY, offlineServiceStep(active = true, allowed = false, inForeground = false))
        assertEquals(OfflineServiceStep.FINISH, offlineServiceStep(active = false, allowed = true, inForeground = true))
    }
}
