package com.music.bitchord.desktop

import com.music.bitchord.playback.smart.automixv2.ForkV2Analysis
import com.music.bitchord.playback.smart.automixv2.ForkV2Automix
import com.music.bitchord.playback.smart.automixv2.ForkV2Json
import com.music.bitchord.playback.smart.automixv2.ForkV2MixOverride
import com.music.bitchord.playback.smart.automixv2.ForkV2Transition
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The PC playing 2026-12-11's mixes (the extension's 9834354, 8270292, bfa8ca2; editor.md §3, §4, §6): an offline render
 * of a Sync mix with a bass swap through [ForkDesktopV2]'s shelves, as the engine runs it block by block.
 * - The bass band: a preset's bass out takes 85 Hz down by about Spotify's 45 dB (the shelf alone, Auto's swap, by 17).
 * - Sync: A held at x1, B at A's tempo, then back to its own at 0.5% a second ([ForkV2Automix.easeBack]).
 * - Where A ends: A's fader closed within 10 ms at the window's end.
 */
class ForkDesktopV2BassBandTest {

    private fun song(id: String, bpm: Double, dur: Double) = ForkV2Analysis().apply {
        fileKey = id
        durationSec = dur
        this.bpm = bpm
        beatIntervalSec = 60 / bpm
        firstDownbeatSec = 0.5
        gridConfidence = 0.9
        tailGrid = ForkV2Analysis.LocalGrid().also {
            it.bpm = bpm
            it.beatIntervalSec = 60 / bpm
            it.firstDownbeatSec = 0.5
            it.gridConfidence = 0.9
        }
        energy = 0.5
        introEndSec = 8.0
    }

    private fun sync(eq: String, volume: String = "\"crossfade\""): ForkV2Transition {
        val ov = ForkV2MixOverride.fromJson(ForkV2Json.parse(
            """{"preset":"custom","lanes":{"volume":$volume,"eq":"$eq","effect":"none"},"bars":8,"beatMatch":"sync"}""",
        ))
        return ForkV2Automix.planBlend(8, "a", "b", song("a", 120.0, 200.0), song("b", 127.2, 180.0), 200.0, 60.0, ov)
    }

    private val sr = 48_000
    private val channels = 2
    private val block = 1024

    /**
     * Renders A (a [hz] sine) through the outgoing shelf for the whole blend, as the engine's mix blocks do; the dB of A's
     * level over [from]..[to] (shares of the blend) against its level over the first tenth, where its bass is flat.
     */
    private fun outgoingDrop(t: ForkV2Transition, hz: Double, from: Double, to: Double): Double {
        val tp = ForkV2Automix.toTransitionPlan(t, t.plan.mixOutTrackTime)
        ForkDesktopV2.flush()
        ForkDesktopV2.arm(tp)
        val frames = (t.outputSeconds * sr).toInt()
        val buf = FloatArray(block * channels)
        val silent = FloatArray(block * channels)
        var ref = 0.0
        var refN = 0
        var got = 0.0
        var gotN = 0
        var at = 0
        while (at < frames) {
            val n = minOf(block, frames - at)
            for (i in 0 until n) {
                val v = (0.5 * sin(2 * PI * hz * (at + i) / sr)).toFloat()
                buf[2 * i] = v
                buf[2 * i + 1] = v
            }
            java.util.Arrays.fill(silent, 0f)
            ForkDesktopV2.shelve(tp, at.toFloat() / frames, buf, n * channels, silent, n * channels, channels, sr)
            val share = at.toDouble() / frames
            for (i in 0 until n) {
                val s = buf[2 * i].toDouble()
                if (share in 0.02..0.1) { ref += s * s; refN++ }
                if (share in from..to) { got += s * s; gotN++ }
            }
            at += n
        }
        return 20 * log10(sqrt(got / gotN) / sqrt(ref / refN))
    }

    @Test
    fun aPresetsBassSwapTakesTheBandOutAndAutosTheShelf() {
        val t = sync("centerBassSwap")
        val f = t.frameAt(t.mix.t0 + t.mix.D * 0.9, ForkV2Transition.Frame())
        assertTrue(f.outBassBand && f.inBassBand, "the preset's bass is the band")
        assertEquals(ForkV2MixOverride.BASS_KILL_DB, f.outLowDb.toDouble(), 1e-6)
        // A's 85 Hz over the window's last part (its bass out since the centre): Spotify's measured -45 dB (within 5)
        val band = outgoingDrop(t, 85.0, 0.7, 0.95)
        assertEquals(-45.0, band, 5.0, "85 Hz with the band out: $band dB")
        // a 3 kHz tone through the same: within 0.6 dB of flat (the band leaves the mids and highs)
        val mids = outgoingDrop(t, 3000.0, 0.7, 0.95)
        assertTrue(abs(mids) < 0.6, "3 kHz with the band out: $mids dB")
        // Auto's own blend: the shelf alone, -18 dB at most, about -17 at 85 Hz
        val auto = ForkV2Automix.planBlend(8, "a", "b", song("a", 120.0, 200.0), song("b", 120.0, 180.0), 200.0, 60.0, null)
        val fa = auto.frameAt(auto.mix.t0 + auto.mix.D * 0.9, ForkV2Transition.Frame())
        assertTrue(!fa.outBassBand && !fa.inBassBand, "Auto's swap is the shelf alone")
        if (fa.outLowDb <= -17f) {
            val shelf = outgoingDrop(auto, 85.0, 0.7, 0.95)
            assertEquals(-17.0, shelf, 2.0, "85 Hz on the shelf alone: $shelf dB")
        }
    }

    @Test
    fun syncHoldsAAndGlidesBBackAtHalfAPercentASecond() {
        val t = sync("centerBassSwap")
        assertEquals(1.0, t.plan.outRate, 1e-9)
        assertEquals(120 / 127.2, t.plan.rate, 1e-9)
        assertEquals(0.005, t.plan.glideBackPerSec, 1e-12)
        val tp = ForkV2Automix.toTransitionPlan(t, t.plan.mixOutTrackTime)
        val ease = assertNotNull(ForkV2Automix.easeBack(tp))
        // the engine's ease: steps of 0.125% every 0.25 s, so B is back at x1 in |r - 1| / 0.005 s
        assertEquals(0.25, ease.second, 0.0)
        assertEquals(ceil(abs(120 / 127.2 - 1) / 0.00125 - 1e-9).toInt(), ease.first)
        assertEquals(abs(120 / 127.2 - 1) / 0.005, ease.first * ease.second, 0.25)
    }

    @Test
    fun aIsClosedWithinTenMsAtTheWindowsEnd() {
        // A's drawn fader held full to the window's end (Spotify's Love Me Like You Do -> Closer)
        val t = sync("none", """{"unit":"beat","out":[[0,1],[32,1]],"in":[[0,0],[16,1]]}""")
        val tp = ForkV2Automix.toTransitionPlan(t, t.plan.mixOutTrackTime)
        val g = FloatArray(2)
        fun outAt(secBeforeEnd: Double): Float {
            assertTrue(ForkDesktopV2.gains(tp, (1 - secBeforeEnd / t.outputSeconds).toFloat(), g))
            return g[0]
        }
        assertEquals(1f, outAt(0.02), 1e-4f)
        assertTrue(outAt(0.005) in 0.3f..0.7f, "halfway down 5 ms before the end: ${outAt(0.005)}")
        assertEquals(0f, outAt(0.0), 1e-6f)
    }
}
