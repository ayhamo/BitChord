package com.music.bitchord.data

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForkAppleBackoffTest {
    private var now = 1_000_000L
    private val min = 60_000L

    init {
        ForkAppleBackoff.reset()
        ForkAppleBackoff.clock = { now }
    }

    @AfterTest
    fun restore() {
        ForkAppleBackoff.reset()
        ForkAppleBackoff.clock = System::currentTimeMillis
    }

    @Test
    fun `a 429 pauses every Apple request for 5 min, doubling to an hour, and a good answer resets it`() {
        val amp = "amp-api.music.apple.com"
        assertTrue(ForkAppleBackoff.open())
        ForkAppleBackoff.report(amp, 429)
        assertFalse(ForkAppleBackoff.open())
        assertEquals(now + 5 * min, ForkAppleBackoff.pausedUntil())
        // answers to requests already out don't lengthen it
        ForkAppleBackoff.report("itunes.apple.com", 429)
        assertEquals(now + 5 * min, ForkAppleBackoff.pausedUntil())
        val pauses = mutableListOf<Long>()
        repeat(6) {
            now = ForkAppleBackoff.pausedUntil()
            assertTrue(ForkAppleBackoff.open())
            ForkAppleBackoff.report(amp, 429)
            pauses += (ForkAppleBackoff.pausedUntil() - now) / min
        }
        assertEquals(listOf(10L, 20L, 40L, 60L, 60L, 60L), pauses)
        now = ForkAppleBackoff.pausedUntil()
        ForkAppleBackoff.report(amp, 200)
        ForkAppleBackoff.report(amp, 429)
        assertEquals(now + 5 * min, ForkAppleBackoff.pausedUntil())
    }

    @Test
    fun `only Apple's API hosts count, and a 403 only from iTunes Search`() {
        ForkAppleBackoff.report("is1-ssl.mzstatic.com", 429)
        ForkAppleBackoff.report("api.spotify.com", 429)
        ForkAppleBackoff.report("music.apple.com", 403)
        ForkAppleBackoff.report("amp-api.music.apple.com", 404)
        assertTrue(ForkAppleBackoff.open())
        assertEquals(0L, ForkAppleBackoff.pausedUntil())
        ForkAppleBackoff.report("itunes.apple.com", 403)
        assertFalse(ForkAppleBackoff.open())
        assertFalse(ForkAppleBackoff.isApple("mzstatic.com"))
        assertTrue(ForkAppleBackoff.isApple("ITUNES.apple.com"))
    }
}
