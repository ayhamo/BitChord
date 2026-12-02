package com.music.bitchord.playback.smart.automixv2

import com.music.bitchord.playback.smart.automixv2.ForkV2PlannerTest.Companion.flat
import com.music.bitchord.playback.smart.automixv2.ForkV2PlannerTest.Companion.song
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Automix v2 as the extension's ff58096 and 569ba50 (versions.md "Tempo", "Beatmatch or do nothing", "Tempo too far
 * apart", "Loop mix"): the glide up to 12% (the loop mix 8%), music videos looping on their own downbeats, and an
 * effect before the hand-over. Morph's EffectBeforeHandoverTest (a51d75e), case for case.
 */
class ForkV2EffectBeforeHandoverTest {
    @BeforeTest
    fun noHistory() = ForkV2Moves.clear()

    @AfterTest
    fun forget() = ForkV2Moves.clear()

    private fun v2() = ForkV2Planner.Settings().also { it.version = 3 }

    private fun plan(a: ForkV2Analysis, b: ForkV2Analysis) = ForkV2PlannerTest.plan(v2(), a, b, 60.0)

    private fun echoHeard() = ForkV2Moves.heard(ForkV2Planner.Plan().also { it.style = "blend"; it.shape = "echo" })

    /** The vocal mask over [from, to) at 10 fps, sung (0.9) over [sungFrom, sungTo). */
    private fun mask(from: Double, to: Double, sungFrom: Double, sungTo: Double) = ForkV2Analysis.VocalWindow().also { w ->
        w.startSec = from
        w.fps = 10.0
        w.curve = FloatArray(Math.round((to - from) * 10).toInt()) { i -> val t = from + i / 10.0; if (t >= sungFrom && t < sungTo) 0.9f else 0f }
    }

    /** Model downbeats every bar (120 BPM: 2 s) over [from, to]. */
    private fun downbeats(from: Double, to: Double) = ForkV2Analysis.BeatSide().also { b ->
        b.bpm = 120.0
        b.downbeats = DoubleArray(Math.floor((to - from) / 2).toInt() + 1) { from + 2 * it }
    }

    @Test
    fun tenPercentApartGlides() {
        // 8% until 2026-12-01: then no beat match; now the glide, each song at x1.0 at its loud end
        val p = plan(song("a", 120.0, 200.0, 0.9), song("b", 132.0, 180.0, 0.9))
        assertEquals("blend", p.style, p.reason)
        assertNotNull(p.glide)
        assertEquals(1.0, p.outRate, 1e-9)
        // 13% apart: still no beat match
        val far = plan(song("a", 120.0, 200.0, 0.9), song("b", 136.0, 180.0, 0.9))
        assertFalse(far.style == "blend" && far.glide != null)
        assertTrue(far.reason!!.startsWith("tempos 13% apart (v2 stretches at most 12%)"), far.reason)
    }

    @Test
    fun slowerByElevenPercentGlidesToo() {
        // Classic's -10% no longer applies to v2: the glide slows a song only at its quiet end
        val p = plan(song("a", 133.0, 200.0, 0.9), song("b", 120.0, 180.0, 0.9))
        assertEquals("blend", p.style, p.reason)
        assertNotNull(p.glide)
    }

    @Test
    fun nextSongWithNoGridTakesTheTempoLadder() {
        // was a straight hand-over; now a filter mix (no beat match) as for tempos too far apart
        val p = plan(song("a", 120.0, 200.0, 0.9), song("b", 120.0, 180.0, 0.1))
        assertFalse(p.handoff, p.reason)
        assertEquals("filter", p.style)
        assertEquals("next song has no beat grid: a filter mix (no beat match)", p.reason)
    }

    @Test
    fun subBassClashEchoesOutBeforeTheHandover() {
        val a = song("a", 120.0, 200.0, 0.9)
        val b = song("b", 120.0, 180.0, 0.9)
        a.subBassRatio = 0.2
        b.subBassRatio = 1.2
        val p = plan(a, b)
        assertEquals("echo", p.shape, p.reason)
        // (the last bar whose 8 beats of echo still fit before the song's end)
        assertEquals("different sub-bass styles (1.00 apart): an echo out (2 bars earlier, off a sung beat)", p.reason)
        // an echo out the last two times: the hand-over, saying why
        echoHeard()
        echoHeard()
        val h = plan(a, b)
        assertTrue(h.handoff)
        assertTrue(h.reason!!.startsWith("different sub-bass styles (1.00 apart), and no echo out fits"), h.reason)
    }

    @Test
    fun echoOutReachesBack24SecondsAsTheLastTry() {
        // sung over its last 20 s: no unsung catch beat within 12 s of the end; one 21 s back
        val a = song("a", 120.0, 200.0, 0.9)
        val b = song("b", 120.0, 180.0, 0.9)
        a.vocals.add(mask(100.0, 200.0, 180.0, 200.0))
        val g = ForkV2Planner.gridOf(a)!!
        val tg = ForkV2Planner.gridOf(b)
        val none = ForkV2Planner.Sung()
        assertNull(ForkV2Planner.echoOut(a, b, g, tg, 60.0, "x", none))
        val e = assertNotNull(ForkV2Planner.echoOut(a, b, g, tg, 60.0, "x", none, 0, ForkV2Planner.V2_LAST_REACH_SEC))
        assertEquals(178.5, e.mixOutTrackTime, 1e-9)
        assertEquals("x (10 bars earlier, off a sung beat)", e.reason)
    }

    @Test
    fun aShorterFilterMixWhenBothWouldSingAndNoEchoFits() {
        // 25% apart; the playing song sung to its end (no echo out, 12 or 24 s back), the next from 4.5 s:
        // the 8-bar filter mix has both singing over 30% of it, a shorter or earlier one doesn't
        val a = song("a", 120.0, 200.0, 0.9)
        val b = song("b", 150.0, 180.0, 0.9)
        a.vocals.add(mask(100.0, 200.0, 100.0, 200.0))
        b.vocals.add(mask(0.0, 60.0, 4.5, 60.0))
        val p = plan(a, b)
        assertEquals("filter", p.style, p.reason)
        assertTrue(p.bars < ForkV2Planner.FILTER_MAX_BARS, p.reason)
        assertTrue(p.clash <= ForkV2Planner.V2_CLASH_MAX)
        assertTrue(p.reason!!.startsWith("tempos 25% apart (v2 stretches at most 12%): a filter mix (no beat match) ("), p.reason)
        assertTrue(p.reason!!.endsWith(" bars, off a sung line)") || p.reason!!.contains(" earlier, off a sung line)"), p.reason)
    }

    @Test
    fun musicVideoLoopsOnItsOwnDownbeatsAndMask() {
        val sung = ForkV2Planner.Sung()
        sung.out = arrayOf(doubleArrayOf(100.0, 199.0)) // the song's lyrics: sung to its end (not timed on the video's audio)
        sung.`in` = arrayOf()
        val video = song("a", 120.0, 200.0, 0.9)
        video.musicVideo = true
        // no model downbeats: no constant grid to loop on
        val none = assertNotNull(ForkV2Planner.planLoopMix(video, flat(200.0), song("b", 120.0, 180.0, 0.9), flat(180.0), 100.0, sung))
        assertEquals("no instrumental bars near the end of the playing song (a music video: on its own downbeats only)", none.none)
        // its own downbeats (off the constant grid by 0.25 s) and its own mask (sung until 185 s): the loop sits on
        // those downbeats after the voice, the song's lyrics left out
        video.tailBeats = downbeats(150.25, 198.25)
        video.vocals.add(mask(140.0, 200.0, 140.0, 185.0))
        val lp = assertNotNull(ForkV2Planner.planLoopMix(video, flat(200.0), song("b", 120.0, 180.0, 0.9), flat(180.0), 100.0, sung))
        assertNull(lp.none, lp.none)
        assertEquals("mask", lp.out!!.checkedBy)
        assertEquals(0.0, abs((lp.out!!.loopStart - 150.25) % 2), 1e-9) // a model downbeat, not the grid's (0.5 + 2n)
        assertTrue(lp.out!!.loopStart >= 185)
        // the same song as a song: its lyrics count, and it has no clean bars at its end
        val sungOut = ForkV2Planner.planLoopMix(song("a", 120.0, 200.0, 0.9), flat(200.0), song("b", 120.0, 180.0, 0.9), flat(180.0), 100.0, sung)
        assertEquals("no instrumental bars near the end of the playing song", sungOut?.none)
    }

    @Test
    fun v2LoopMixKeepsEightPercent() {
        val sung = ForkV2Planner.Sung()
        sung.out = arrayOf()
        sung.`in` = arrayOf()
        val lp = assertNotNull(ForkV2Planner.planLoopMix(3, song("a", 120.0, 200.0, 0.9), flat(200.0), song("b", 132.0, 180.0, 0.9), flat(180.0), 100.0, sung))
        assertEquals("tempos 10% apart (a v2 loop mix stretches at most 8%)", lp.none)
        assertEquals(0.12, ForkV2Planner.V2_MAX_STRETCH, 0.0)
        assertEquals(0.08, ForkV2Planner.V2_LOOP_MAX_STRETCH, 0.0)
    }
}
