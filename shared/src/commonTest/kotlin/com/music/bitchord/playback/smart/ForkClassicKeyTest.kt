package com.music.bitchord.playback.smart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

/**
 * Fork: Classic (BitChord's own planner) plans without the native key, as it did before aca23841 made
 * key confidence r (0.74-0.88) instead of the x4 score gap (0.001-0.035) that never passed its 0.25
 * floor ([ForkAutomix.classicTrustsKey]; the owner's "keep Classic as before", 2026-11-28). Every pair
 * here plans exactly as with the confidence untrusted (0), whatever the keys.
 */
class ForkClassicKeyTest {

    private fun track(id: String, bpm: Double, key: String, vocal: Double, keyConfidence: Double, duration: Double = 200.0): TrackAnalysis {
        val beat = 60.0 / bpm
        val downbeats = generateSequence(0.5) { it + 4 * beat }.takeWhile { it < duration - 1 }.toList()
        val energy = (0 until (duration * 2).toInt()).map { EnergySample(it / 2.0, 1.0) }
        return TrackAnalysis(
            status = TrackAnalysis.STATUS_READY,
            trackId = id,
            duration = duration,
            bpm = bpm,
            beatInterval = beat,
            beatConfidence = 0.9,
            downbeats = downbeats,
            phraseBoundaries = downbeats.filterIndexed { index, _ -> index % 8 == 0 },
            firstBeat = 0.5,
            key = key,
            keyConfidence = keyConfidence,
            audibleStartTime = 0.5,
            contentEndTime = duration - 2,
            mixInTime = downbeats[4],
            energyCurve = energy,
            vocalProbability = vocal,
        )
    }

    private fun plan(current: TrackAnalysis, next: TrackAnalysis, advanced: Boolean, phraseBars: Int) = planTransition(
        analysis = current,
        nextAnalysis = next,
        currentTrack = TransitionTrackInfo(current.trackId, (current.duration * 1000).toLong()),
        nextTrack = TransitionTrackInfo(next.trackId, (next.duration * 1000).toLong()),
        currentTime = 10.0,
        duration = current.duration,
        mode = CrossfadeMode.SMART,
        advanced = advanced,
        phraseBars = phraseBars,
        forkStyle = AutomixStyle.BITCHORD,
    )

    @Test
    fun classicPlansAsWithAnUntrustedKey() {
        // tempo out of reach / matched / a little apart; keys the same, a fifth, a tritone; sung or not
        val tempos = listOf(120.0 to 94.0, 120.0 to 120.0, 120.0 to 123.0)
        val keys = listOf("C major" to "C major", "C major" to "G major", "C major" to "F♯ major", "A minor" to "E♭ major")
        for ((bpmA, bpmB) in tempos) for ((keyA, keyB) in keys) for (vocal in listOf(0.1, 0.9)) for (advanced in listOf(false, true)) for (bars in listOf(0, 8)) {
            val r = plan(track("a", bpmA, keyA, vocal, 0.85), track("b", bpmB, keyB, vocal, 0.78), advanced, bars)
            val untrusted = plan(track("a", bpmA, keyA, vocal, 0.0), track("b", bpmB, keyB, vocal, 0.0), advanced, bars)
            assertEquals(untrusted, r, "$bpmA>$bpmB $keyA>$keyB vocal $vocal advanced $advanced bars $bars")
        }
    }

    /** The key clash alone no longer makes an unmixable pair: tempo out of reach, unsung, keys a tritone apart. */
    @Test
    fun aKeyClashAloneIsNoLongerUnmixable() {
        val p = plan(track("a", 120.0, "C major", 0.1, 0.85), track("b", 94.0, "F♯ major", 0.1, 0.85), advanced = true, phraseBars = 0)
        assertFalse("unmixable-pair" in p.policyReasons, p.policyReasons.toString())
        assertNotEquals(TransitionStyle.EQUAL_POWER, p.transitionStyle)
    }
}
