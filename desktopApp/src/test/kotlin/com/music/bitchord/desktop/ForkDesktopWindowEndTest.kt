package com.music.bitchord.desktop

import com.music.bitchord.playback.smart.automixv2.ForkV2Analysis
import com.music.bitchord.playback.smart.automixv2.ForkV2Automix
import com.music.bitchord.playback.smart.automixv2.ForkV2Moves
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The PC and two 2026-12-15 rulings (the extension's 8f31687 and a96f566):
 * - versions.md "Auto's tools" rule 4: Auto's echo tail on its own fader reaches the PC's decks as send lanes and an echo
 *   time ([ForkDesktopV2] plays any plan's sends).
 * - editor.md §6 "The mix is over at the window's end" [all]: the engine's mix ("Mixing", the beat pulse, the overview's
 *   mix: `DesktopAudioEngine.isSmartMixInProgress`, `fadeRemaining > 0`) lasts the blend's output seconds, the window,
 *   with no tail of the engine's own counted ([ForkDesktopV2.sends] false): the effect returns ring on after it, unshown.
 */
class ForkDesktopWindowEndTest {
    @BeforeTest
    fun start() = ForkV2Moves.clear()

    @AfterTest
    fun end() = ForkV2Moves.clear()

    /** A song Auto's tools can read: 120 BPM, steady at -10 dB with a beat, unsung; keys not trusted (no lane move). */
    private fun song(id: String, intro: Double) = ForkV2Analysis().apply {
        fileKey = id
        durationSec = 200.0
        bpm = 120.0
        beatIntervalSec = 0.5
        firstDownbeatSec = 0.4
        gridConfidence = 1.0
        tailGridKnown = false
        energy = 1.0
        energyCurve = DoubleArray(25) { 1.0 }
        introEndSec = intro
        outroStartSec = 180.0
        keyName = "C major"
        keyConfidence = 0.5
        loudnessCurve = ForkV2Analysis.Curve().also { c -> c.start = 0.0; c.step = 0.1; c.values = DoubleArray(2000) { -10.0 } }
        bassCurve = ForkV2Analysis.Curve().also { c -> c.start = 0.0; c.step = 0.25; c.values = DoubleArray(800) { 0.6 } }
        vocals = mutableListOf(ForkV2Analysis.VocalWindow().also { w -> w.startSec = 0.0; w.fps = 20.0; w.curve = FloatArray(4000) { 0.02f } })
    }

    @Test
    fun autosTailPlaysOnThePcAndTheMixEndsAtItsWindow() {
        val t = ForkV2Automix.planBlend(0, "a", "b", song("a", 0.0), song("b", 20.0), 200.0, 20.0, null)
        val tools = assertNotNull(t.plan.tools, t.plan.toString())
        assertEquals("echo1OutEnd", tools.fx)
        assertTrue(t.effects, "the PC's decks run the returns for Auto's tail")
        assertNotNull(t.fxTime)
        val plan = ForkV2Automix.toTransitionPlan(t, 20.0)
        assertFalse(ForkDesktopV2.sends(plan), "no engine tail counted into the mix")
        assertTrue(abs(ForkDesktopV2.seconds(plan) - t.mix.D) < 1e-9, "the mix lasts its window: ${ForkDesktopV2.seconds(plan)} s, window ${t.mix.D} s")
    }
}
