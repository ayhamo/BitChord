package com.music.bitchord.playback.smart.automixv2

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The extension's spec/automix/best-mix-cases.json (af82020, blob 82cda328) against [ForkBestMix], as its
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
        assertEquals(12, list.size) // 12 since the extension's ff58096 (a 12% tempo gap)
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
        assertEquals(6, list.size)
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

    /** Rule 8 (audit 2026-11-28): "N songs sorted" counts the songs with a summary, not every song read. */
    @Test
    fun theCountIsTheSongsWithASummary() {
        val s = ForkBestMix.Summary(ForkBestMix.Edge(bpm = 120.0), ForkBestMix.Edge(bpm = 120.0))
        val songs = listOf("a", "b", "c", "d", "e").mapIndexed { i, k -> ForkBestMix.Song(k, if (i == 1 || i == 3) null else s, false) }
        val r = ForkBestMix.sortQueue(songs, null)
        assertEquals(3, r.sorted)
        assertTrue(ForkBestMix.message(r).startsWith("Best Mix: 3 songs sorted"))
    }

    /**
     * Songs without data stay where they are (2026-11-28, the PC: Drowning, Y Que Fue?, I Like To Move It, none with
     * data, came back reordered as "3 songs sorted, 0 pairs checked"): a summary with no field is no summary.
     */
    @Test
    fun songsWithoutDataStayWhereTheyAre() {
        val empty = ForkBestMix.Summary(ForkBestMix.Edge(), ForkBestMix.Edge(), "apple")
        val before = ForkBestMix.Song("cinderella", ForkBestMix.Summary(ForkBestMix.Edge(bpm = 128.0), ForkBestMix.Edge(bpm = 128.0)), false)
        val none = listOf("drowning", "y-que-fue", "move-it").map { ForkBestMix.Song(it, empty, false) }
        val r = ForkBestMix.sortQueue(none, before)
        assertEquals(ForkBestMix.NOT_ENOUGH, r.refused)
        assertEquals(null, r.order)
        // one song without data among sorted ones keeps its place, and isn't counted
        fun s(bpm: Double) = ForkBestMix.Summary(ForkBestMix.Edge(bpm = bpm), ForkBestMix.Edge(bpm = bpm))
        val mixed = listOf(
            ForkBestMix.Song("a", s(150.0), false), ForkBestMix.Song("b", empty, false),
            ForkBestMix.Song("c", s(100.0), false), ForkBestMix.Song("d", s(128.0), false), ForkBestMix.Song("e", s(101.0), false),
        )
        val m = ForkBestMix.sortQueue(mixed, before)
        assertEquals(1, m.order!!.indexOf(1))
        assertEquals(4, m.sorted)
    }

    /**
     * Rules 2, 3, 6 and 8 (the owner's "sort them, per spec", 2026-11-28): a summary from Apple alone counts toward N
     * and is sorted with ours, as the extension sorts it, but a pair with it is never planned (rule 6, line 88).
     */
    @Test
    fun appleOnlySummariesAreSortedButNeverPlanned() {
        fun s(bpm: Double, source: String) = ForkBestMix.Summary(ForkBestMix.Edge(bpm = bpm), ForkBestMix.Edge(bpm = bpm), source)
        val before = ForkBestMix.Song("now", s(100.0, "ours"), true)
        // queue order: fast (Apple only), slow (ours), mid (Apple only), unknown (none); by tempo: slow, mid, fast
        val songs = listOf(
            ForkBestMix.Song("fast", s(128.0, "apple"), false),
            ForkBestMix.Song("slow", s(101.0, "ours"), true),
            ForkBestMix.Song("mid", s(104.0, "apple"), false),
            ForkBestMix.Song("unknown", null, false),
        )
        val asked = ArrayList<String>()
        val r = ForkBestMix.sortQueue(songs, before) { a, b -> asked += "$a>$b"; 0.0 }
        assertEquals(listOf("slow", "mid", "fast", "unknown"), r.order!!.map { songs[it].key })
        assertEquals(3, r.sorted, "Apple's summaries count toward N")
        assertEquals(listOf("now>slow"), asked, "only the pair where both have a saved analysis is planned")
        assertEquals(1, r.planned)
        // three songs with Apple's summaries alone are enough to sort
        val apple = listOf("a" to 128.0, "b" to 100.0, "c" to 104.0).map { (k, bpm) -> ForkBestMix.Song(k, s(bpm, "apple"), false) }
        val ra = ForkBestMix.sortQueue(apple, before) { _, _ -> fail("an Apple-only pair was planned") }
        assertEquals(null, ra.refused)
        assertEquals(listOf("b", "c", "a"), ra.order!!.map { apple[it].key })
        assertEquals(3, ra.sorted)
        assertEquals(0, ra.planned)
    }

    /** Rule 4 (audit 2026-11-28): a pair of the same video is never sent to the planner. */
    @Test
    fun aCopyOfItselfIsNeverPlanned() {
        val s = ForkBestMix.Summary(ForkBestMix.Edge(bpm = 120.0), ForkBestMix.Edge(bpm = 120.0))
        val songs = listOf("x", "y", "x", "z").map { ForkBestMix.Song(it, s, true) }
        val asked = ArrayList<String>()
        ForkBestMix.sortQueue(songs, ForkBestMix.Song("x", s, true)) { a, b -> asked += "$a>$b"; 0.0 }
        assertTrue(asked.none { it == "x>x" }, asked.toString())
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
