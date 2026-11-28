package com.music.bitchord.playback.smart.automixv2

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The extension's spec/automix/best-mix-cases.json (b89f347, blob afdb963a) against [ForkBestMix], as its
 * scripts/best_mix_tests.mjs runs them: every `predict` case (rule 4, within 1e-6), every `harmony` pair (the
 * table), every `optimize` case (rule 5) and every `sort` case (rules 2, 5 and 6: the order, the refusal, and the
 * number of plans, counted both as the result says and as calls to the planner).
 *
 * The spec is read where it is mounted, as [ForkV2SpecFixturesTest] reads it: RULEBOOK_SPEC, else /spec.
 * Missing, it fails locally and is skipped on CI.
 */
@Suppress("UNCHECKED_CAST")
class ForkBestMixCasesTest {

    private fun cases(): Map<String, Any?> = ForkV2Json.parse(File(specDir(), "automix/best-mix-cases.json").readText()) as Map<String, Any?>

    private fun d(o: Any?) = (o as Number).toDouble()

    private fun key(o: Any?): ForkBestMix.Camelot? = (o as? Map<String, Any?>)?.let { ForkBestMix.Camelot(d(it["num"]).toInt(), (it["letter"] as String)[0]) }

    private fun edge(o: Any?): ForkBestMix.Edge {
        val m = o as? Map<String, Any?> ?: emptyMap()
        fun n(k: String) = (m[k] as? Number)?.toDouble()
        return ForkBestMix.Edge(n("bpm"), key(m["key"]), n("subBass"), n("loudness"), n("energy"), n("vocal"))
    }

    private fun summary(o: Any?): ForkBestMix.Summary? = (o as? Map<String, Any?>)?.let { ForkBestMix.Summary(edge(it["head"]), edge(it["tail"])) }

    @Test
    fun predictCases() {
        val list = cases()["predict"] as List<Any?>
        assertEquals(11, list.size)
        val diffs = ArrayList<String>()
        for (o in list) {
            val c = o as Map<String, Any?>
            val got = ForkBestMix.predict(edge(c["tail"]), edge(c["head"]))
            if (abs(got - d(c["cost"])) > 1e-6) diffs += "${c["name"]}: $got, expected ${c["cost"]}"
        }
        assertTrue(diffs.isEmpty(), diffs.joinToString("\n"))
    }

    @Test
    fun harmonyCases() {
        val list = cases()["harmony"] as List<Any?>
        assertEquals(12, list.size)
        val diffs = ArrayList<String>()
        for (o in list) {
            val (x, y, h) = o as List<Any?>
            val got = ForkBestMix.harmony(key(x)!!, key(y)!!)
            if (got != d(h)) diffs += "harmony ${key(x)} ${key(y)}: $got, expected $h"
        }
        assertTrue(diffs.isEmpty(), diffs.joinToString("\n"))
    }

    @Test
    fun optimizeCases() {
        val list = cases()["optimize"] as List<Any?>
        assertEquals(2, list.size)
        for (o in list) {
            val c = o as Map<String, Any?>
            val start = (c["start"] as List<Any?>).map(::d).toDoubleArray()
            val pair = (c["pair"] as List<Any?>).map { row -> (row as List<Any?>).map { if (it == null) Double.POSITIVE_INFINITY else d(it) }.toDoubleArray() }.toTypedArray()
            val got = ForkBestMix.optimize(start, pair).toList()
            assertEquals((c["order"] as List<Any?>).map { d(it).toInt() }, got, c["name"] as String)
        }
    }

    @Test
    fun sortCases() {
        val list = cases()["sort"] as List<Any?>
        assertEquals(4, list.size)
        val diffs = ArrayList<String>()
        for (o in list) {
            val c = o as Map<String, Any?>
            val name = c["name"] as String
            val plans = c["plans"] as Map<String, Any?>?
            val songs = (c["songs"] as List<Any?>).map {
                val s = it as Map<String, Any?>
                val sum = summary(s["summary"])
                ForkBestMix.Song(s["key"] as String, sum, plans != null && sum != null)
            }
            val before = (c["before"] as Map<String, Any?>?)?.let {
                val sum = summary(it["summary"])
                ForkBestMix.Song(it["key"] as String, sum, plans != null && sum != null)
            }
            var calls = 0
            val planPair: ((String, String) -> Double)? = plans?.let { p ->
                { a: String, b: String ->
                    calls++
                    (p["$a>$b"] as? Number)?.toDouble() ?: throw IllegalStateException("not plannable")
                }
            }
            val r = ForkBestMix.sortQueue(songs, before, planPair)
            val refused = c["refused"] as String?
            if (refused != null) {
                if (r.refused != refused) diffs += "$name: refused ${r.refused}"
                continue
            }
            val got = r.order?.map { songs[it].key }
            if (got != c["order"]) diffs += "$name: $got, expected ${c["order"]}"
            if ("planned" in c) {
                val want = d(c["planned"]).toInt()
                if (r.planned != want || calls != want) diffs += "$name: ${r.planned} plans (${calls} calls), expected $want"
            }
        }
        assertTrue(diffs.isEmpty(), diffs.joinToString("\n"))
    }

    /** Rule 6 [PC]'s flags, which BitChord's planner port shares. */
    @Test
    fun aPlanAsItsCost() {
        fun plan(f: ForkV2Planner.Plan.() -> Unit) = ForkV2Planner.Plan().apply(f)
        assertEquals(40.0, ForkBestMix.planned(null))
        assertEquals(20.0, ForkBestMix.planned(plan { style = "blend"; fallback = true }))
        assertEquals(20.0, ForkBestMix.planned(plan { style = "blend"; handoff = true }))
        assertEquals(8.0, ForkBestMix.planned(plan { style = "blend"; bridge = true }))
        assertEquals(12.0, ForkBestMix.planned(plan { style = "crossfade" }))
        assertEquals(0.0, ForkBestMix.planned(plan { style = "filter" }))
        assertEquals(4.0, ForkBestMix.planned(plan { style = "blend"; warnings = listOf("shortened") }))
    }

    /** The extension's spec/: RULEBOOK_SPEC, else /spec. Missing fails locally and is skipped on CI. */
    private fun specDir(): File {
        val dir = File(System.getenv("RULEBOOK_SPEC")?.takeIf { it.isNotBlank() } ?: "/spec")
        if (!File(dir, "automix/best-mix-cases.json").isFile) {
            org.junit.Assume.assumeTrue("the rulebook spec is not mounted on CI; skipped there", System.getenv("CI") != "true")
            fail("the extension's spec is not at $dir (set RULEBOOK_SPEC, or mount it at /spec): no automix/best-mix-cases.json there")
        }
        return dir
    }
}
