package com.music.bitchord.playback.smart

import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForkMixWavePeaksTest {
    private val rate = 48_000
    private val dir = Files.createTempDirectory("mixwaves").toFile()

    @AfterTest
    fun cleanUp() {
        ForkMixWavePeaks.forget()
        dir.deleteRecursively()
    }

    private fun tone(hz: Double, seconds: Double, level: Float = 0.5f) =
        FloatArray((seconds * rate).toInt()) { (sin(2 * PI * hz * it / rate) * level).toFloat() }

    private fun measure(samples: FloatArray, chunk: Int): ForkMixWavePeaks.Peaks {
        val meter = ForkMixWavePeaks.Meter(samples.size.toDouble() / rate)
        var at = 0
        while (at < samples.size) {
            val end = minOf(samples.size, at + chunk)
            meter.push(samples.copyOfRange(at, end), at.toDouble() / rate, rate)
            at = end
        }
        return assertNotNull(meter.finish())
    }

    @Test
    fun `decoder-sized chunks measure exactly what one pass does`() {
        val song = tone(60.0, 3.0) + tone(5_000.0, 3.0)
        val whole = measure(song, song.size)
        val chunked = measure(song, 1_920) // 20 ms of Opus at 48 kHz
        assertEquals(240, whole.bins)
        assertContentEquals(whole.low, chunked.low)
        assertContentEquals(whole.mid, chunked.mid)
        assertContentEquals(whole.high, chunked.high)
    }

    @Test
    fun `a bass tone lands in the lows and a hi-hat tone in the highs`() {
        val bass = measure(tone(50.0, 2.0), 4_096)
        assertTrue(bass.low[40] > 0.4f, "low ${bass.low[40]}")
        assertTrue(bass.high[40] < bass.low[40] * 0.1f, "high ${bass.high[40]}")
        val hat = measure(tone(9_000.0, 2.0), 4_096)
        assertTrue(hat.high[40] > 0.35f, "high ${hat.high[40]}")
        assertTrue(hat.low[40] < 0.01f, "low ${hat.low[40]}")
        assertNull(ForkMixWavePeaks.Meter().finish())
    }

    @Test
    fun `a chunk is placed by its own time, and the arrays grow past the expected length`() {
        val meter = ForkMixWavePeaks.Meter(expectedSeconds = 1.0)
        meter.push(tone(50.0, 0.5), 10.0, rate)
        val peaks = assertNotNull(meter.finish())
        assertEquals(420, peaks.bins)
        assertEquals(0f, peaks.low[399])
        assertTrue(peaks.low[410] > 0.3f)
    }

    @Test
    fun `a region is the asked columns, normalised on its own`() {
        val peaks = measure(tone(50.0, 4.0, level = 0.8f) + tone(50.0, 4.0, level = 0.1f), 4_096)
        val quiet = assertNotNull(ForkMixWavePeaks.region(peaks, 5.0, 7.0, 80))
        assertEquals(80, quiet.low.size)
        // Only the quiet half is in it, so it is scaled up to the ceiling as a decoded region would be.
        assertTrue(quiet.low.all { abs(it - ForkMixWavePeaks.LOW_CEILING) < 0.08f }, quiet.low.joinToString())
        // More columns than stored (MixWaveform's 64-column floor): none left empty.
        val short = assertNotNull(ForkMixWavePeaks.region(peaks, 5.0, 6.0, 64))
        assertTrue(short.low.all { it > 0.5f }, short.low.joinToString())
        // Past the end is silence; starting past it is nothing.
        val tail = assertNotNull(ForkMixWavePeaks.region(peaks, 7.0, 9.0, 80))
        assertEquals(0f, tail.low[79])
        assertNull(ForkMixWavePeaks.region(peaks, 8.5, 9.0, 20))
        assertNull(ForkMixWavePeaks.region(peaks, 2.0, 2.0, 20))
    }

    @Test
    fun `kept peaks come back from disk close to what was measured`() {
        val peaks = measure(tone(50.0, 2.0) + tone(9_000.0, 2.0), 4_096)
        ForkMixWavePeaks.save(dir, "song", peaks)
        ForkMixWavePeaks.forget()
        val back = assertNotNull(ForkMixWavePeaks.load(dir, "song"))
        assertEquals(peaks.bins, back.bins)
        val top = peaks.low.max()
        for (i in 0 until peaks.bins) assertTrue(abs(back.low[i] - peaks.low[i]) <= top * 0.01f, "column $i")
        assertNotNull(ForkMixWavePeaks.region(dir, "song", 1.0, 3.0, 80))
        assertNull(ForkMixWavePeaks.region(dir, "other", 1.0, 3.0, 80))
    }

    @Test
    fun `a damaged file reads as none and is deleted`() {
        val folder = java.io.File(dir, ForkMixWavePeaks.DIR_NAME).also { it.mkdirs() }
        ForkMixWavePeaks.save(dir, "song", measure(tone(50.0, 1.0), 4_096))
        ForkMixWavePeaks.forget()
        val file = assertNotNull(folder.listFiles()?.single())
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(ForkMixWavePeaks.load(dir, "song"))
        assertTrue(!file.exists())
    }
}
