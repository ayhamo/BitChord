package com.music.bitchord.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prism #510's idea (commit 06064530): a loop that puts a speed back whenever the player isn't at it fights an output that
 * plays at 1x only (bit-perfect USB, a float AudioTrack that refuses its params). [ForkSpeedOutput] stops that, and the
 * speed comes back on a later song whose output plays it.
 */
class ForkSpeedOutputTest {

    /** A player whose output either plays the speed it is given or puts it back to 1x before the next tick. */
    private class FakeOutput(var playsSpeed: Boolean) {
        var speed = 1f
        var sets = 0
        fun set(s: Float) { sets++; speed = s }
        /** Media3's work loop between two ticks: the renderer's clock (the sink's speed) wins. */
        fun settle() { if (!playsSpeed) speed = 1f }
    }

    /** [ticks] idle ticks of [ForkSongSpeedRide.hold]'s kind: a song wants [want]; [guard] off is the code before. */
    private fun ride(p: FakeOutput, song: Any, want: Float, ticks: Int, startMs: Long, guard: Boolean): Long {
        var now = startMs
        repeat(ticks) {
            if (guard) {
                if (ForkSpeedOutput.shouldSet(p, song, p.speed, want, now)) p.set(want)
            } else if (ForkV2Ride.needsSpeed(p.speed, want)) {
                p.set(want)
            }
            p.settle()
            now += 250
        }
        return now
    }

    @Test
    fun `without the guard an output at 1x only is fought every tick`() {
        val p = FakeOutput(playsSpeed = false)
        ride(p, "a" to 0, 1.08f, ticks = 40, startMs = 0, guard = false)
        assertEquals(40, p.sets) // 10 s of song: four sets a second, each put back by the output
    }

    @Test
    fun `an output at 1x only is asked once a song, then left at 1x`() {
        val p = FakeOutput(playsSpeed = false)
        val song = "a" to 0
        ride(p, song, 1.08f, ticks = 40, startMs = 0, guard = true)
        assertEquals(1, p.sets)
        assertEquals(1f, p.speed)
        assertTrue(ForkSpeedOutput.refused(p, song))
    }

    @Test
    fun `an output that plays the speed keeps it, set once`() {
        val p = FakeOutput(playsSpeed = true)
        ride(p, "a" to 0, 1.08f, ticks = 40, startMs = 0, guard = true)
        assertEquals(1, p.sets)
        assertEquals(1.08f, p.speed)
        assertFalse(ForkSpeedOutput.refused(p, "a" to 0))
    }

    @Test
    fun `the speed comes back on a later song whose output plays it`() {
        val p = FakeOutput(playsSpeed = false)
        val end = ride(p, "a" to 0, 1.5f, ticks = 20, startMs = 0, guard = true)
        assertEquals(1f, p.speed)
        // the next song is routed to an output that plays a speed (the bit-perfect router picks per format)
        p.playsSpeed = true
        ride(p, "b" to 1, 1.5f, ticks = 20, startMs = end, guard = true)
        assertEquals(2, p.sets)
        assertEquals(1.5f, p.speed)
        assertFalse(ForkSpeedOutput.refused(p, "b" to 1))
    }

    @Test
    fun `a glide on an output at 1x only blends on at 1x without bouncing`() {
        // ForkV2Ride's glide: a new rate every beat (16 ticks of 30 ms), a set on any tick the player isn't at it
        val p = FakeOutput(playsSpeed = false)
        var now = 0L
        for (tick in 0 until 160) {
            val want = 1f + 0.005f * (1 + tick / 16)
            if (ForkV2Ride.needsSpeed(p.speed, want) && ForkSpeedOutput.shouldSet(p, "b" to 1, p.speed, want, now)) p.set(want)
            p.settle()
            now += 30
        }
        assertEquals(1, p.sets)
        assertEquals(1f, p.speed)
    }

    @Test
    fun `an old ask found at 1x is not taken for the output's refusal`() {
        // a song's mix-in glide ended on x1.02, the controller's ease put it back to x1; minutes later its mix-out glide
        // starts on x1.02 again and must play
        val p = FakeOutput(playsSpeed = true)
        val song = "b" to 1
        assertTrue(ForkSpeedOutput.shouldSet(p, song, 1f, 1.02f, nowMs = 0))
        assertTrue(ForkSpeedOutput.shouldSet(p, song, 1f, 1.02f, nowMs = 180_000))
        assertFalse(ForkSpeedOutput.refused(p, song))
    }
}
