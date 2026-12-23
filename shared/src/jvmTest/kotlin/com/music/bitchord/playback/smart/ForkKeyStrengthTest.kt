package com.music.bitchord.playback.smart

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The native analyser's key confidence is r (fork_key_strength.h): it reaches Kotlin as it is, is saved with
 * [ForkKeyStrength.VERSION], and an analysis saved before (its keyConfidence the 0.001-0.035 score gap) is analysed
 * again rather than read as a correlation.
 */
class ForkKeyStrengthTest {

    private fun store(dir: File) = AnalysisStore { dir }

    @Test
    fun theAnalysersConfidenceReachesKotlinAsItIs() {
        // the fields analysis_jni.cpp writes for the key, as it writes them
        val root = Json.parseToJsonElement("""{"bpm":120,"key":"F♯ major","keyConfidence":0.857}""").jsonObject
        val f = TrackFeatures.parse(root)
        assertEquals("F♯ major", f.key)
        assertEquals(0.857, f.keyConfidence, 1e-12)
    }

    @Test
    fun rIsSavedAndComesBack() {
        val dir = Files.createTempDirectory("fork-key-r").toFile()
        try {
            store(dir).save("t1", TrackAnalysis(status = TrackAnalysis.STATUS_READY, bpm = 120.0, duration = 200.0, key = "C minor", keyConfidence = 0.875))
            val file = File(dir, "smart_analysis").listFiles()!!.single { it.name.endsWith(".json") }
            assert(file.readText().contains(""""forkKeyStrength":${ForkKeyStrength.VERSION}"""))
            assertEquals(0.875, store(dir).load("t1")!!.keyConfidence, 1e-9)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun anAnalysisSavedWithTheScoreGapIsAnalysedAgain() {
        val dir = Files.createTempDirectory("fork-key-r").toFile()
        try {
            store(dir).save("t2", TrackAnalysis(status = TrackAnalysis.STATUS_READY, bpm = 120.0, duration = 200.0, key = "C minor", keyConfidence = 0.02))
            val file = File(dir, "smart_analysis").listFiles()!!.single { it.name.endsWith(".json") }
            file.writeText(file.readText().replace(Regex(""","?"forkKeyStrength":\d+"""), ""))
            assertNull(store(dir).load("t2"))
            assert(!file.exists()) { "the stale analysis is dropped, so it is redone" }
        } finally {
            dir.deleteRecursively()
        }
    }
}
