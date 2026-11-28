package com.music.bitchord.desktop

import com.music.bitchord.playback.smart.automixv2.ForkMixQueueRules.Boundary
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** playback.md "The queue during a mix" rule 7 on the PC: the window between the engine's hand-over and the queue naming the new song. */
class ForkMixBoundaryDesktopTest {

    @AfterTest
    fun clear() = ForkMixBoundaryDesktop.reset()

    @Test
    fun betweenTheHandOverAndTheQueueAPressActsOnTheNewSong() {
        ForkMixBoundaryDesktop.handedOver("b")
        assertEquals(Boundary.CONTINUE_NEW, ForkMixBoundaryDesktop.boundary(next = true))
        assertEquals(Boundary.RESTART_NEW, ForkMixBoundaryDesktop.boundary(next = false))
    }

    @Test
    fun onceTheQueueNamesTheNewSongAPressIsOrdinary() {
        ForkMixBoundaryDesktop.handedOver("b")
        ForkMixBoundaryDesktop.named("b")
        assertEquals(Boundary.ORDINARY, ForkMixBoundaryDesktop.boundary(next = true))
        assertEquals(Boundary.ORDINARY, ForkMixBoundaryDesktop.boundary(next = false))
    }

    @Test
    fun anOlderNamingDoesNotCloseANewerHandOver() {
        ForkMixBoundaryDesktop.handedOver("b")
        ForkMixBoundaryDesktop.handedOver("c")
        ForkMixBoundaryDesktop.named("b")
        assertEquals(Boundary.CONTINUE_NEW, ForkMixBoundaryDesktop.boundary(next = true))
    }

    @Test
    fun noHandOverNoBoundary() {
        assertEquals(Boundary.ORDINARY, ForkMixBoundaryDesktop.boundary(next = true))
    }

    @Test
    fun nextGoesOnFromWhereTheNewSongIsHeardNow() {
        val sampled = 1_000_000_000L
        val playing = DesktopPlaybackState(isPlaying = true, positionMs = 30_000L, positionSampledAtNanos = sampled, durationMs = 200_000L)
        assertEquals(30_250L, ForkMixBoundaryDesktop.heardNowMs(playing, sampled + 250_000_000L))
        // paused: the reading itself
        assertEquals(30_000L, ForkMixBoundaryDesktop.heardNowMs(playing.copy(isPlaying = false), sampled + 250_000_000L))
        // never past the song's end
        assertEquals(200_000L, ForkMixBoundaryDesktop.heardNowMs(playing.copy(positionMs = 199_900L), sampled + 250_000_000L))
    }
}
