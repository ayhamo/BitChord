package com.music.bitchord.playback.smart.automixv2

import com.music.bitchord.playback.smart.automixv2.ForkMixQueueRules.Boundary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** playback.md "The queue during a mix" rules 6 and 7 (extension spec 31aab7f). */
class ForkMixQueueRulesTest {

    @Test
    fun repeatAllOverOneSongIsNeverMixedIntoItself() {
        assertTrue(ForkMixQueueRules.selfMix(currentIndex = 0, nextIndex = 0, currentId = "a", nextId = "a"))
    }

    @Test
    fun theSameSongTwiceInARowIsNeverMixedIntoItself() {
        assertTrue(ForkMixQueueRules.selfMix(currentIndex = 3, nextIndex = 4, currentId = "a", nextId = "a"))
    }

    @Test
    fun anotherSongIsMixed() {
        assertFalse(ForkMixQueueRules.selfMix(currentIndex = 3, nextIndex = 4, currentId = "a", nextId = "b"))
        // ids unknown: only the row decides
        assertFalse(ForkMixQueueRules.selfMix(currentIndex = 3, nextIndex = 4, currentId = null, nextId = null))
        assertFalse(ForkMixQueueRules.selfMix(currentIndex = 3, nextIndex = 4, currentId = "", nextId = ""))
    }

    @Test
    fun thePcComparesIds() {
        assertTrue(ForkMixQueueRules.sameSong("a", "a"))
        assertFalse(ForkMixQueueRules.sameSong("a", "b"))
        assertFalse(ForkMixQueueRules.sameSong("a", null))
        assertFalse(ForkMixQueueRules.sameSong(null, null))
    }

    @Test
    fun nextAtTheHandOverGoesOnInTheNewSong() {
        assertEquals(Boundary.CONTINUE_NEW, ForkMixQueueRules.atBoundary(next = true, mixRunning = true, handedOver = true, newSongNamed = false))
    }

    @Test
    fun previousAtTheHandOverPlaysTheNewSongFromItsStart() {
        assertEquals(Boundary.RESTART_NEW, ForkMixQueueRules.atBoundary(next = false, mixRunning = true, handedOver = true, newSongNamed = false))
    }

    @Test
    fun outsideTheBoundaryAPressIsOrdinary() {
        // before the hand-over the press is the outgoing song's
        assertEquals(Boundary.ORDINARY, ForkMixQueueRules.atBoundary(next = true, mixRunning = true, handedOver = false, newSongNamed = false))
        // once the new song is named it is the new song's own Next
        assertEquals(Boundary.ORDINARY, ForkMixQueueRules.atBoundary(next = true, mixRunning = true, handedOver = true, newSongNamed = true))
        // no mix
        assertEquals(Boundary.ORDINARY, ForkMixQueueRules.atBoundary(next = false, mixRunning = false, handedOver = true, newSongNamed = false))
    }

    /** Audit 2026-11-28 item 20: the first boundary press bails the mix; a second Next in the same 400 ms is ordinary. */
    @Test
    fun aSecondNextWhileTheFirstOnesBailRunsIsOrdinary() {
        val blending = ForkMixQueueRules.phoneMixRunning(idle = false, sleepFade = false, skipBlend = false, bailing = false)
        assertEquals(Boundary.CONTINUE_NEW, ForkMixQueueRules.atBoundary(true, blending, handedOver = true, newSongNamed = ForkMixQueueRules.phoneNamed(100L)))
        // the first press's bail: handed over still, same 400 ms
        val bailing = ForkMixQueueRules.phoneMixRunning(idle = false, sleepFade = false, skipBlend = false, bailing = true)
        assertEquals(Boundary.ORDINARY, ForkMixQueueRules.atBoundary(true, bailing, handedOver = true, newSongNamed = ForkMixQueueRules.phoneNamed(250L)))
        assertFalse(ForkMixQueueRules.phoneMixRunning(idle = true, sleepFade = false, skipBlend = false, bailing = false))
        assertFalse(ForkMixQueueRules.phoneMixRunning(idle = false, sleepFade = true, skipBlend = false, bailing = false))
        assertFalse(ForkMixQueueRules.phoneMixRunning(idle = false, sleepFade = false, skipBlend = true, bailing = false))
    }

    @Test
    fun thePhonesBoundaryIsTheMomentAfterItsHandOver() {
        assertFalse(ForkMixQueueRules.phoneNamed(0L))
        assertFalse(ForkMixQueueRules.phoneNamed(ForkMixQueueRules.PHONE_BOUNDARY_MS))
        assertTrue(ForkMixQueueRules.phoneNamed(ForkMixQueueRules.PHONE_BOUNDARY_MS + 1))
        assertTrue(ForkMixQueueRules.phoneNamed(-1L))
    }
}
