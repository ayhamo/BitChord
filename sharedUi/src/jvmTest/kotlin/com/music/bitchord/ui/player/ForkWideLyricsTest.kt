package com.music.bitchord.ui.player

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Fork: Desktop Revived v1.10.1's LandscapeMetadataStateTest (desktopUi jvmTest), on our port
 * [ForkMetadataState], plus its DesktopMusicVideoLayout sidebar widths ([forkVideoSidebarWidth]).
 */
class ForkWideLyricsTest {
    private data class Metadata(val id: String, val title: String = id, val artist: String = "artist")
    private fun state() = ForkMetadataState(Metadata("a")) { it.id }

    @Test fun initialMetadataIsAtRestAndAllFieldsShareOneProgress() = runBlocking {
        val state = state()
        assertNull(state.frame.outgoing)
        assertEquals(ForkMetadataPose(), state.frame.incomingPose())
        val frame = requireNotNull(state.begin(Metadata("b", "New title", "New artist")))
        assertEquals(Metadata("a"), frame.outgoing)
        assertEquals(ForkMetadataPose(1f, 0f), frame.incomingPose())
        frame.progress.snapTo(.5f)
        assertEquals(ForkMetadataPose(.5f, .5f), frame.incomingPose())
        assertEquals(ForkMetadataPose(-.5f, .5f), frame.outgoingPose())
        assertEquals("New artist", frame.incoming.artist)
    }

    @Test fun metadataCorrectionsDoNotRestartTheSongTransition() = runBlocking {
        val state = state()
        val frame = requireNotNull(state.begin(Metadata("b")))
        frame.progress.snapTo(.7f)
        assertNull(state.begin(Metadata("b", "Corrected title", "Corrected artist")))
        assertSame(frame.progress, state.frame.progress)
        assertEquals(.7f, state.frame.progress.value)
        assertEquals("Corrected title", state.frame.incoming.title)
    }

    @Test fun interruptedSkipPreservesTheVisibleLayerPoseAndDropsOlderTracks() = runBlocking {
        val state = state()
        val first = requireNotNull(state.begin(Metadata("b")))
        first.progress.snapTo(.8f)
        val visiblePose = first.incomingPose()
        val next = requireNotNull(state.begin(Metadata("c")))
        assertEquals("b", next.outgoing?.id)
        assertEquals(visiblePose, next.outgoingPose())
        state.finish(first) // A cancelled completion must not clear the newest animation.
        assertSame(next.progress, state.frame.progress)
        next.progress.snapTo(1f)
        state.finish(next)
        assertEquals("c", state.frame.incoming.id)
        assertNull(state.frame.outgoing)
    }

    @Test fun returningToTheDominantOutgoingTrackContinuesRatherThanReappears() = runBlocking {
        val state = state()
        val first = requireNotNull(state.begin(Metadata("b")))
        first.progress.snapTo(.2f)
        val pose = first.outgoingPose()
        val back = requireNotNull(state.begin(Metadata("a", "Updated a")))
        assertNull(back.outgoing)
        assertEquals(pose, back.incomingPose())
        assertEquals("Updated a", back.incoming.title)
    }

    @Test fun rapidChangesKeepOnlyTheCurrentPairAndFinishAtTheLatestSong() = runBlocking {
        val state = state()
        repeat(30) { index ->
            val frame = requireNotNull(state.begin(Metadata("song-$index")))
            frame.progress.snapTo(.65f)
            assertTrue(frame.outgoing == null || frame.outgoing.id != frame.incoming.id)
        }
        val last = state.frame
        last.progress.snapTo(1f)
        state.finish(last)
        assertEquals("song-29", state.frame.incoming.id)
        assertNull(state.frame.outgoing)
    }

    @Test fun videoSidebarFollowsRevivedWidths() {
        assertEquals(205.dp, forkVideoSidebarWidth(500.dp))
        assertEquals(280.dp, forkVideoSidebarWidth(759.dp))
        assertEquals(300.dp, forkVideoSidebarWidth(800.dp))
        assertEquals(360.dp, forkVideoSidebarWidth(1440.dp))
        assertEquals(450.dp, forkVideoSidebarWidth(2400.dp))
    }

    /** Audit 2026-11-28 area 3 #8: only keys that move focus or the list show the lyric frame's footer for the keyboard. */
    @Test fun onlyNavigationKeysCountAsKeyboardUse() {
        for (k in listOf(Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.PageUp, Key.PageDown)) {
            assertTrue(forkLyricsNavKey(k), "$k")
        }
        for (k in listOf(Key.Spacebar, Key.MediaPlayPause, Key.A, Key.CtrlLeft, Key.Enter, Key.Escape)) {
            assertFalse(forkLyricsNavKey(k), "$k")
        }
    }

    /** Audit 2026-11-28 area 3 #7: the watch layout's video is not shrunk on a pause; elsewhere the sleeve's scale stands. */
    @Test fun theWatchLayoutKeepsItsVideoFullSize() {
        assertEquals(0.88f, forkVideoArtScale(0.88f))
        ForkVideoWatchStage.shown = true
        try {
            assertEquals(1f, forkVideoArtScale(0.88f))
            assertEquals(1f, forkVideoArtScale(0.94f))
        } finally {
            ForkVideoWatchStage.shown = false
        }
    }
}
