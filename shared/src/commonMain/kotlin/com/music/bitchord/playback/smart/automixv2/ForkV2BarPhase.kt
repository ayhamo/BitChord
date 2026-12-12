package com.music.bitchord.playback.smart.automixv2

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Fork: the bar, the extension's analysis-cases.md "The bar" [all] (dedb2a2d; automix.js `withBarPhase`, extension
 * commit c8dff6a). A grid's bars used to start at the beat model's first downbeat, so one stray downbeat (a pickup
 * in the intro, a fill) shifted every bar of the song. Now each of the model's downbeats in the grid's window (head:
 * [ForkV2Analysis.headBeats], tail: [ForkV2Analysis.tailBeats]) votes for its place in the bar, k mod 4 from the
 * first downbeat, when it is within a quarter beat of that grid beat; the most votes win, a tie keeps the first
 * downbeat's place, and `firstDownbeatSec` moves 0-3 beats later on the same grid.
 *
 * Applying it again changes nothing, so it runs on every analysis as it is loaded ([ForkV2FromTrackAnalysis.map]
 * for the apps' own analyses, [ForkV2Analysis.fromJson] for saved v2 JSON): one saved before it is phased too.
 *
 * Before the vote, [refitWeakGrid] (the extension's 5e103a5 `refitWeakGrid`, analysis-cases.md "A weak grid at the other
 * end's tempo"), so a saved analysis is refitted too. Both are on load (the extension's 7688d93: both sides of the
 * analysis cases go through `withBarPhase`); the phone and the PC save [com.music.bitchord.playback.smart.TrackAnalysis]
 * before either, so the same analysis gives the same grids on every load.
 */
object ForkV2BarPhase {

    /**
     * Whether a song's analysis (by [ForkV2Analysis.fileKey]) is Apple-made (apple-analysis.md rule 5): its grids are
     * Apple's and [refitWeakGrid] leaves them. Set by each app with the Apple store; null: none is.
     */
    @kotlin.concurrent.Volatile
    var appleMade: ((String) -> Boolean)? = null

    /** [a] with a weak grid refitted and each grid's bars on its model downbeats' place, in place; [a] back. */
    fun apply(a: ForkV2Analysis): ForkV2Analysis {
        val id = a.fileKey
        if (id.isNullOrBlank() || appleMade?.invoke(id) != true) refitWeakGrid(a)
        a.firstDownbeatSec = voted(a.beatIntervalSec, a.firstDownbeatSec, a.headBeats?.downbeats)
        a.tailGrid?.let { it.firstDownbeatSec = voted(it.beatIntervalSec, it.firstDownbeatSec, a.tailBeats?.downbeats) }
        return a
    }

    /** The grid's first downbeat moved to the place most of [downs] fall on ([fd] itself on a tie or with no votes). */
    internal fun voted(beatSec: Double, fd: Double, downs: DoubleArray?): Double {
        if (!(beatSec > 0) || fd.isNaN() || downs == null || downs.isEmpty()) return fd
        val votes = IntArray(4)
        for (d in downs) {
            // Math.round as the extension's (halves up)
            val k = kotlin.math.floor((d - fd) / beatSec + 0.5).roundToLong()
            if (abs(fd + k * beatSec - d) <= beatSec / 4) votes[((k % 4).toInt() + 4) % 4]++
        }
        var best = 0
        for (p in 1 until 4) if (votes[p] > votes[best]) best = p
        return fd + best * beatSec
    }

    // A weak grid at the strong one's tempo (analysis-cases.md "A weak grid at the other end's tempo" [all]): a window
    // whose own beats gave a grid under REFIT_WEAK, while the song's other window gave one at REFIT_WEAK or more, is
    // fitted again on its own model beats at the other grid's beat length (within 1 %, 201 steps, the steadiest by phase
    // coherence). Kept when the share of its grid beats with a model beat within REFIT_TOL is REFIT_WEAK or more and
    // higher than its own grid's share; that share is its new confidence. A window whose model beats hold stray extra
    // beats (a fill, a hi-hat) had its median gap pulled off the beat (No Wahala's end: 0.5025 s against the 0.5714 s
    // beat, 0.54). The models' analyses only; a second pass changes nothing (the grid is no longer weak).
    internal const val REFIT_WEAK = 0.6
    internal const val REFIT_TOL = 0.07
    internal const val REFIT_SPAN = 0.01
    internal const val REFIT_STEPS = 200

    /** The weak one of [a]'s two grids refitted at the strong one's beat length, in place (Apple-made ones: see [apply]). */
    fun refitWeakGrid(a: ForkV2Analysis) {
        val headBeats = a.headBeats ?: return
        val tailBeats = a.tailBeats ?: return
        val tg = a.tailGrid ?: return
        val head = if (a.gridConfidence.isNaN()) 0.0 else a.gridConfidence
        val tail = if (tg.gridConfidence.isNaN()) 0.0 else tg.gridConfidence
        if (head < REFIT_WEAK && tail >= REFIT_WEAK) {
            val g = refitGrid(headBeats, a.beatIntervalSec, a.firstDownbeatSec, tg.beatIntervalSec) ?: return
            a.bpm = g[0]
            a.beatIntervalSec = g[1]
            a.firstDownbeatSec = g[2]
            a.gridConfidence = g[3]
        } else if (tail < REFIT_WEAK && head >= REFIT_WEAK) {
            val g = refitGrid(tailBeats, tg.beatIntervalSec, tg.firstDownbeatSec, a.beatIntervalSec) ?: return
            // (a fresh grid object: ForkV2Analysis.copy shares tailGrid, and the native grid may be shared too)
            a.tailGrid = ForkV2Analysis.LocalGrid().apply {
                bpm = g[0]
                beatIntervalSec = g[1]
                firstDownbeatSec = g[2]
                gridConfidence = g[3]
            }
        }
    }

    /** {bpm, beatIntervalSec, firstDownbeatSec, gridConfidence} of the refit, or null when it isn't kept. */
    internal fun refitGrid(track: ForkV2Analysis.BeatSide, ownBeat: Double, ownFirst: Double, otherBeat: Double): DoubleArray? {
        val beats = track.beats
        if (beats.size < 8 || !(ownBeat > 0) || ownFirst.isNaN() || !(otherBeat > 0)) return null
        var bestR = -1.0
        var bestIv = 0.0
        var bestPhase = 0.0
        for (k in 0..REFIT_STEPS) {
            val iv = otherBeat * (1 - REFIT_SPAN + (2 * REFIT_SPAN * k) / REFIT_STEPS)
            var c = 0.0
            var s = 0.0
            for (t in beats) {
                val ph = (2 * PI * t) / iv
                c += cos(ph)
                s += sin(ph)
            }
            val r = hypot(c, s) / beats.size
            if (r > bestR) { // the first on a tie
                bestR = r
                bestIv = iv
                bestPhase = atan2(s, c)
            }
        }
        val d0 = if (track.downbeats.isNotEmpty()) track.downbeats[0] else beats[0]
        val off = ((((bestPhase / (2 * PI)) % 1) + 1) % 1) * bestIv
        val fd0 = off + floor((d0 - off) / bestIv + 0.5) * bestIv // Math.round, halves up
        // (stray beats pull the coherent phase: moved by the median offset of the beats it hits)
        val fd = fd0 + gridHits(beats, fd0, bestIv)[1]
        val share = gridHits(beats, fd, bestIv)[0]
        if (share < REFIT_WEAK || share <= gridHits(beats, ownFirst, ownBeat)[0]) return null
        return doubleArrayOf(60 / bestIv, bestIv, fd, share)
    }

    /**
     * {the share of grid beats (from the window's first beat - REFIT_TOL to its last + REFIT_TOL) with a model beat
     * within REFIT_TOL, the median offset of those nearest model beats (the upper middle one)}.
     */
    internal fun gridHits(beats: DoubleArray, fd: Double, beatSec: Double): DoubleArray {
        val lo = beats[0] - REFIT_TOL
        val hi = beats[beats.size - 1] + REFIT_TOL
        val offs = ArrayList<Double>()
        var j = 0
        var n = 0
        var k = ceil((lo - fd) / beatSec).toLong()
        while (true) {
            val t = fd + k * beatSec
            if (t > hi) break
            n++
            while (j < beats.size && beats[j] < t - REFIT_TOL) j++
            var best = Double.NaN
            var i = j
            while (i < beats.size && beats[i] <= t + REFIT_TOL) {
                if (best.isNaN() || abs(beats[i] - t) < abs(best)) best = beats[i] - t
                i++
            }
            if (!best.isNaN()) offs.add(best)
            k++
        }
        offs.sort()
        return doubleArrayOf(if (n > 0) offs.size.toDouble() / n else 0.0, if (offs.isEmpty()) 0.0 else offs[offs.size shr 1])
    }
}
