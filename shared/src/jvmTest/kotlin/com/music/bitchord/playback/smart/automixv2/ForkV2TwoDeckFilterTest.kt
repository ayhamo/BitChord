package com.music.bitchord.playback.smart.automixv2

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Spotify's two-deck filters (hpInLpOut, lpInHpOut) as lpBoth / hpBoth: A's flat to the window's centre, then closing;
 * B's open by the centre (its editor on DJ club pairs 34 and 84, and their recordings, 2026-12-12). The one-deck lpIn /
 * lpOut stay over the whole window.
 */
class ForkV2TwoDeckFilterTest {

    private val D = 32.0

    private fun curves(effect: String) =
        ForkV2MixOverride.namedCurves(arrayOf("overlap", "none", effect, "none", "none"), D, 0.5)!!

    private fun at(pts: Array<DoubleArray>?, x: Double) = ForkV2Mix.overviewValue(pts, x * D, Double.NaN)

    @Test
    fun hpInLpOutOpensBByTheCentreAndClosesAFromIt() {
        val c = curves("hpInLpOut")
        assertEquals(1000.0, at(c.`in`["highpassHz"], 0.0), 1e-6)
        assertEquals(20.0, at(c.`in`["highpassHz"], 0.5), 1e-6)
        assertEquals(20000.0, at(c.out["lowpassHz"], 0.5), 1e-6)
        assertEquals(400.0, at(c.out["lowpassHz"], 1.0), 1e-6)
    }

    @Test
    fun lpInHpOutOpensBByTheCentreAndClosesAFromIt() {
        val c = curves("lpInHpOut")
        assertEquals(400.0, at(c.`in`["lowpassHz"], 0.0), 1e-6)
        assertEquals(20000.0, at(c.`in`["lowpassHz"], 0.5), 1e-6)
        assertEquals(20.0, at(c.out["highpassHz"], 0.5), 1e-6)
        assertEquals(1000.0, at(c.out["highpassHz"], 1.0), 1e-6)
    }

    @Test
    fun aSpotifyRecipeWithNoCurveOnBTakesTheHalfWindowShape() {
        // DJ club pair 84 (Like A G6 > Boom Boom Pow): A's cutoff drawn, B's on the preset. all-mixes.json, converted
        // before, carries B's high-pass over the whole window ([[0,1000],[64,20]]); a fresh import opens it by beat 32
        fun t(id: String, yt: String) = """{"uri":"spotify:track:$id","youtubeVideoId":"$yt","title":"$id","artists":["X"],"durationMs":250000}"""
        val mix = """{"index":1,"from":${t("a", "DWRJC8ap9B4")},"to":${t("b", "QFi_LUksNX4")},"fromStartMs":184890,"toStartMs":354,""" +
            """"durationMs":30720,"bars":16,"fromBpm":125.0,"toBpm":125.0,"style":{"basePresetId":9,"volume":7,"eq":4,"filter":12},""" +
            """"curves":{"filter":{"from":{"cutoff":[{"start":0.0,"end":0.5,"points":[[0.0,0.5],[1.0,0.5]]},""" +
            """{"start":0.5,"end":1.0,"points":[[0.0,0.5],[0.333333,0.5],[0.666667,0.282374],[1.0,0.282374]]}]}}}}"""
        val r = ForkV2MixFile.read(
            """{"format":"spotify-mix-export","version":3,"playlist":{"name":"T","tracks":[${t("a", "DWRJC8ap9B4")},${t("b", "QFi_LUksNX4")}]},"mixes":[$mix]}""",
        )
        val c = ForkV2MixOverride.presetCurves(r.mixes.single().override, D, D / 64)!!
        assertEquals(1000.0, at(c.`in`["highpassHz"], 0.0), 1e-3)
        assertEquals(20.0, at(c.`in`["highpassHz"], 0.5), 1e-3)
        assertEquals(20.0, at(c.`in`["highpassHz"], 1.0), 1e-3)
    }

    @Test
    fun theOneDeckLowPassesStayOverTheWholeWindow() {
        assertEquals(400.0, at(curves("lpOut").out["lowpassHz"], 1.0), 1e-6)
        assertEquals(true, at(curves("lpOut").out["lowpassHz"], 0.5) < 20000.0)
        assertEquals(true, at(curves("lpIn").`in`["lowpassHz"], 0.5) < 20000.0)
    }
}
