package com.music.bitchord.playback.smart.automixv2

import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The extension's spec/automix/apple-cases.json (b89f347, blob aca9d95a) against [ForkAppleAnalysis], as its
 * scripts/apple_analysis_tests.mjs runs them: every `offset` case (rule 4: the envelope built from the case's
 * pulses, offsetSec within 6 ms, the why word for word), every `map` case (rule 5: grid, tail grid, beat tracks,
 * key) and every `vocals` case (rule 5.5). Plus rule 3's envelope on a click track (no case file covers it).
 *
 * The spec is read where it is mounted, as [ForkV2SpecFixturesTest] reads it: RULEBOOK_SPEC, else /spec.
 * Missing, it fails locally and is skipped on CI.
 */
@Suppress("UNCHECKED_CAST")
class ForkAppleCasesTest {

    private fun cases(): Map<String, Any?> = ForkV2Json.parse(File(specDir(), "automix/apple-cases.json").readText()) as Map<String, Any?>

    private fun d(o: Any?) = (o as Number).toDouble()

    private fun beatList(b: Map<String, Any?>): DoubleArray {
        val start = d(b["startMs"]); val step = d(b["stepMs"]); val n = d(b["count"]).toInt()
        return DoubleArray(n) { start + it * step }
    }

    private fun barList(beats: DoubleArray, b: Map<String, Any?>): DoubleArray {
        val every = d(b["every"]).toInt(); val from = d(b["fromBeat"]).toInt(); val plus = d(b["plusMs"])
        return beats.indices.filter { it >= from && (it - from) % every == 0 }.map { beats[it] + plus }.toDoubleArray()
    }

    private fun envelope(beatsMs: DoubleArray, pulses: List<Any?>, durationSec: Double): ForkAppleAnalysis.Envelope {
        val values = FloatArray(ForkAppleAnalysis.jsRound(durationSec / 0.01).toInt())
        for (o in pulses) {
            val p = o as Map<String, Any?>
            for (ms in beatsMs) {
                val t = ms / 1000
                if (t < d(p["from"]) || t >= d(p["to"])) continue
                val i = ForkAppleAnalysis.jsRound((t + d(p["lagMs"]) / 1000) / 0.01).toInt()
                val v = d(p["value"]).toFloat()
                if (i >= 0 && i < values.size && v > values[i]) values[i] = v
            }
        }
        return ForkAppleAnalysis.Envelope(0.0, 0.01, values)
    }

    @Test
    fun offsetCases() {
        val list = cases()["offset"] as List<Any?>
        assertEquals(7, list.size)
        val diffs = ArrayList<String>()
        for (o in list) {
            val c = o as Map<String, Any?>
            val name = c["name"]
            val beats = beatList(c["beats"] as Map<String, Any?>)
            val attrs = ForkAppleAnalysis.Attrs(beatsMs = beats)
            val r = ForkAppleAnalysis.checkOffset(attrs, envelope(beats, c["pulses"] as List<Any?>, d(c["durationSec"])), d(c["durationSec"]), d(c["appleDurationSec"]))
            val e = c["expect"] as Map<String, Any?>
            if (r.ok != e["ok"]) diffs += "$name: ok ${r.ok}, expected ${e["ok"]} (${r.why})"
            (e["why"] as String?)?.let { if (r.why != it) diffs += "$name: why \"${r.why}\", expected \"$it\"" }
            (e["whyStartsWith"] as String?)?.let { if (!r.why.startsWith(it)) diffs += "$name: why \"${r.why}\"" }
            if ("offsetSec" in e) {
                val want = d(e["offsetSec"])
                val got = r.offsetSec
                if (got == null || abs(got - want) > 0.006) diffs += "$name: offset $got, expected $want"
            }
        }
        assertTrue(diffs.isEmpty(), diffs.joinToString("\n"))
    }

    @Test
    fun mapCases() {
        val list = cases()["map"] as List<Any?>
        assertEquals(4, list.size)
        val diffs = ArrayList<String>()
        for (o in list) {
            val c = o as Map<String, Any?>
            val beats = beatList(c["beats"] as Map<String, Any?>)
            val key = c["key"] as Map<String, Any?>
            val attrs = ForkAppleAnalysis.Attrs(
                beatsMs = beats, barsMs = barList(beats, c["bars"] as Map<String, Any?>),
                keyTonic = key["tonic"] as String?, keyMode = key["mode"] as String?,
            )
            val a = ForkAppleAnalysis.toAnalysis(attrs, d(c["offsetSec"]), d(c["durationSec"]))
            if (a == null) { diffs += "${c["name"]}: no analysis"; continue }
            val got = mapOf<String, Any?>(
                "bpm" to a.grid.bpm, "beatIntervalSec" to a.grid.beatIntervalSec, "firstDownbeatSec" to a.grid.firstDownbeatSec,
                "gridConfidence" to a.grid.gridConfidence, "tailGridBpm" to a.tailGrid?.bpm,
                "headBeatsFirst" to a.headBeats?.beats?.firstOrNull(), "headBeatsDownbeatsFirst" to a.headBeats?.downbeats?.firstOrNull(),
                "headBeatsConfidence" to a.headBeats?.confidence, "tailBeats" to (a.tailBeats != null),
                "keyName" to a.key?.keyName, "camelot" to a.key?.let { "${it.camelotNum}${it.camelotLetter}" }, "keyConfidence" to a.key?.keyConfidence,
            )
            for ((k, v) in c["expect"] as Map<String, Any?>) {
                val g = got[k]
                val ok = if (v is Number && g is Number) abs(g.toDouble() - v.toDouble()) <= 1e-6 * maxOf(1.0, abs(v.toDouble())) + 1e-9 else g == v
                if (!ok) diffs += "${c["name"]}: $k $g, expected $v"
            }
        }
        assertTrue(diffs.isEmpty(), diffs.joinToString("\n"))
    }

    @Test
    fun vocalCases() {
        val list = cases()["vocals"] as List<Any?>
        assertEquals(1, list.size)
        for (o in list) {
            val c = o as Map<String, Any?>
            val spans = (c["spans"] as List<Any?>).map {
                val s = it as Map<String, Any?>
                ForkAppleAnalysis.VocalSpan(d(s["startInMilliseconds"]), d(s["endInMilliseconds"]), s["strength"] as String)
            }
            val win = c["window"] as Map<String, Any?>
            val w = ForkAppleAnalysis.vocalsOf(ForkAppleAnalysis.Attrs(vocalActivity = spans), d(c["offsetSec"]), listOf(ForkAppleAnalysis.Window(d(win["startSec"]), d(win["lengthSec"])))).single()
            val e = c["expect"] as Map<String, Any?>
            assertEquals(d(e["fps"]), w.fps)
            assertEquals(d(e["length"]).toInt(), w.curve.size)
            for (p in e["at"] as List<Any?>) {
                val (t, v) = (p as List<Any?>).map(::d)
                val got = w.curve[ForkAppleAnalysis.jsRound((t - d(win["startSec"])) * w.fps).toInt()].toDouble()
                assertEquals(v, got, 1e-6, "${c["name"]} at $t s")
            }
        }
    }

    /** Rule 3 on a click every 0.5 s: the envelope peaks at the clicks (its 11 ms lead aside), and checkOffset finds them. */
    @Test
    fun envelopeOfAClickTrackLinesUpWithItsBeats() {
        val rate = 11_025.0
        val seconds = 40.0
        val mono = FloatArray((rate * seconds).toInt())
        val beatsMs = DoubleArray(78) { 250.0 + it * 500 }
        for (ms in beatsMs) {
            val at = (ms / 1000 * rate).toInt()
            for (k in 0 until 200) if (at + k < mono.size) mono[at + k] = (if (k % 2 == 0) 0.8f else -0.8f) * (1 - k / 200f)
        }
        val env = ForkAppleAnalysis.onsetEnvelope(mono, rate)
        assertEquals(0.01, env.step, 1e-3)
        val r = ForkAppleAnalysis.checkOffset(ForkAppleAnalysis.Attrs(beatsMs = beatsMs), env, seconds, seconds)
        assertTrue(r.ok, r.why)
        // the click's onset sits within a frame (10 ms) plus the 11 ms lead of Apple's times
        assertTrue(abs(r.offsetSec!!) <= 0.05, "offset ${r.offsetSec}")
        assertTrue(floor(r.peakScore) >= 1.0, "peak ${r.peakScore}")
    }

    /** Rule 9's live pair as the extension read it (2026-11-28): Vaina Loca F# major, SI NO ES CONTIGO C minor. */
    @Test
    fun theLivePairsKeys() {
        val a = ForkAppleAnalysis.keyOf("F#", "major")!!
        assertEquals("F# major", a.keyName)
        assertEquals(2, a.camelotNum)
        assertEquals('B', a.camelotLetter)
        val b = ForkAppleAnalysis.keyOf("C", "minor")!!
        assertEquals("C minor", b.keyName)
        assertEquals(5, b.camelotNum)
        assertEquals('A', b.camelotLetter)
        assertEquals(0.8, b.keyConfidence)
        // the spellings fold onto the analysis's own names, which ForkV2BeatGrid.camelot reads
        val probe = ForkV2Analysis()
        assertTrue(ForkV2BeatGrid.camelot(ForkAppleAnalysis.keyOf("Gb", "major")!!.keyName, probe))
        assertEquals(2, probe.camelotNum)
    }

    /** The extension's spec/: RULEBOOK_SPEC, else /spec. Missing fails locally and is skipped on CI. */
    private fun specDir(): File {
        val dir = File(System.getenv("RULEBOOK_SPEC")?.takeIf { it.isNotBlank() } ?: "/spec")
        if (!File(dir, "automix/apple-cases.json").isFile) {
            org.junit.Assume.assumeTrue("the rulebook spec is not mounted on CI; skipped there", System.getenv("CI") != "true")
            fail("the extension's spec is not at $dir (set RULEBOOK_SPEC, or mount it at /spec): no automix/apple-cases.json there")
        }
        return dir
    }
}
