package com.music.bitchord.ui.player

import com.music.bitchord.data.settings.MixDeck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fork: editor.md §14 rule 19, no Camelot pill when the key's confidence is under 0.5. */
class ForkKeyPillTest {

    private fun deck(key: String, confidence: Double) = MixDeck(
        title = "t", artist = "a", artworkUrl = null, bpm = 120.0, key = key, durationMs = 200_000L,
        waveStart = 0.0, waveEnd = 10.0, keyConfidence = confidence,
    )

    @Test
    fun aKeyAtOrOverHalfGetsItsPill() {
        assertEquals("2B", keyPillCode(deck("F♯ major", 0.857)))
        assertEquals("5A", keyPillCode(deck("C minor", 0.5)))
    }

    @Test
    fun aKeyUnderHalfGetsNone() {
        assertNull(keyPillCode(deck("F♯ major", 0.4999)))
        // the old native score gap (0.001-0.035) never reaches the floor
        assertNull(keyPillCode(deck("C minor", 0.035)))
        assertNull(keyPillCode(deck("C minor", Double.NaN)))
    }

    @Test
    fun noKeyNoPillWhateverTheConfidence() {
        assertNull(keyPillCode(deck("", 0.9)))
    }

    @Test
    fun theConfidenceSurvivesTheWaveAndDecodingCopies() {
        val d = deck("C minor", 0.875).withWave(FloatArray(2), FloatArray(2), FloatArray(2), 1.0, 2.0).withDecoding(true)
        assertEquals(0.875, d.keyConfidence, 1e-12)
        assertEquals("5A", keyPillCode(d))
    }
}
