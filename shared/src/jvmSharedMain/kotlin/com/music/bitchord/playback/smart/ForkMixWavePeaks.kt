package com.music.bitchord.playback.smart

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Fork: the phone's Automix overview waveforms from the analysis's own decode.
 *
 * The overview (`CrossfadeController.prefetchMixWaves` → `TrackAnalyzer.mixWaveform`) used to decode
 * the two regions a blend covers again when it opened, one after the other: measured 2026-11-29 on
 * the emulator, Vaina Loca → SI NO ES CONTIGO took 3.7 s for the outgoing region (154 s into the
 * file; a WebM seek walks the clusters) and 1.1 s for the incoming one, about 4.8 s before both
 * waveforms showed. The analysis had already decoded every sample of both songs, at the stream's
 * own rate (`TrackAnalyzer.structure` → `AudioDecoder.streamRegion`), and thrown them away.
 *
 * So [Meter] rides that decode chunk by chunk (no PCM is held: the analysis runs at the heap's
 * ceiling) with `MixWaveform.build`'s filters, and [save] keeps the raw peaks per song (about 30 KB
 * for four minutes, eight bits a column on a square-root scale, the PC's `ForkMixWaves` layout).
 * [region] cuts a blend's stretch out and normalises it on its own, as `MixWaveform.build` normalises
 * the region it decoded, so the picture reads the same. A song analysed before this has no peaks and
 * keeps the region decode.
 */
object ForkMixWavePeaks {
    /** The phone's `MIX_WAVE_BINS_PER_SECOND`. */
    const val BINS_PER_SECOND = 40.0

    const val DIR_NAME = "automix_mixwaves"

    /** `MixWaveform.LOW_HZ` / `HIGH_HZ`. */
    private const val LOW_HZ = 200.0
    private const val HIGH_HZ = 2_500.0

    /** `MixWaveform.build`'s per-band ceilings: the highs sit lowest, so the bass reads. */
    const val LOW_CEILING = 1f
    const val MID_CEILING = 0.82f
    const val HIGH_CEILING = 0.5f

    /** Twenty minutes at 40 a second with room over. */
    private const val MAX_BINS = 100_000
    private const val MAX_FILES = 2_000
    private const val MEMORY_ENTRIES = 6
    private const val MAGIC = 0x42434d57 // "BCMW", as the PC's
    private const val VERSION = 1

    /** Raw (unnormalised) peaks per band, [binsPerSecond] columns a second from the song's start. */
    class Peaks(val binsPerSecond: Double, val low: FloatArray, val mid: FloatArray, val high: FloatArray) {
        val bins: Int get() = low.size
    }

    /** A blend's stretch, normalised for drawing: `MixWaveform.Bands`' three arrays. */
    class Region(val low: FloatArray, val mid: FloatArray, val high: FloatArray)

    /**
     * Measures the bands from decoded chunks as they arrive: mono at `rate`, the first sample at
     * `atSeconds` (`AudioDecoder.streamRegion`'s callback). `MixWaveform.build`'s filters, state
     * carried across chunks. Never throws: a failure only leaves the song without peaks.
     */
    class Meter(expectedSeconds: Double = 0.0, private val binsPerSecond: Double = BINS_PER_SECOND) {
        private var low = FloatArray(initialBins(expectedSeconds))
        private var mid = FloatArray(low.size)
        private var high = FloatArray(low.size)
        private var used = 0
        private var rate = 0
        private var lowA = 0f
        private var highA = 0f
        private var l1 = 0f
        private var l2 = 0f
        private var h1 = 0f
        private var h2 = 0f
        private var failed = false

        private fun initialBins(seconds: Double) =
            if (seconds > 0) ceil(seconds * binsPerSecond).toInt().coerceIn(1, MAX_BINS) + 1 else 1_024

        fun push(samples: FloatArray, atSeconds: Double, sampleRate: Int) {
            if (failed || sampleRate <= 0 || samples.isEmpty()) return
            try {
                if (sampleRate != rate) {
                    rate = sampleRate
                    lowA = (1.0 - exp(-2.0 * PI * LOW_HZ / sampleRate)).toFloat()
                    highA = (1.0 - exp(-2.0 * PI * HIGH_HZ / sampleRate)).toFloat()
                }
                val firstBin = atSeconds * binsPerSecond
                val binStep = binsPerSecond / sampleRate
                val lastBin = (firstBin + samples.size * binStep).toInt()
                if (lastBin >= MAX_BINS) return
                if (lastBin >= low.size) grow(lastBin + 1)
                for (index in samples.indices) {
                    val x = samples[index]
                    l1 += lowA * (x - l1)
                    l2 += lowA * (l1 - l2)
                    h1 += highA * (x - h1)
                    h2 += highA * (h1 - h2)
                    val position = firstBin + index * binStep
                    if (position < 0.0) continue
                    val bin = position.toInt()
                    val lo = abs(l2)
                    val mi = abs(h2 - l2)
                    val hi = abs(x - h2)
                    if (lo > low[bin]) low[bin] = lo
                    if (mi > mid[bin]) mid[bin] = mi
                    if (hi > high[bin]) high[bin] = hi
                    if (bin >= used) used = bin + 1
                }
            } catch (_: Throwable) {
                failed = true
            }
        }

        private fun grow(atLeast: Int) {
            val size = max(atLeast, low.size + low.size / 2).coerceAtMost(MAX_BINS)
            low = low.copyOf(size)
            mid = mid.copyOf(size)
            high = high.copyOf(size)
        }

        /** What was measured, or null when nothing was (or it failed). */
        fun finish(): Peaks? {
            if (failed || used == 0) return null
            return Peaks(binsPerSecond, low.copyOf(used), mid.copyOf(used), high.copyOf(used))
        }
    }

    /**
     * [fromSeconds]..[toSeconds] of [peaks] as [bins] columns, each band normalised over the region
     * alone (`MixWaveform.normalize`). A column is the loudest stored column it overlaps. Past the
     * song's end is silence, as a decode that ran out of file leaves it. Null when the region starts
     * past the end or is empty.
     */
    fun region(peaks: Peaks, fromSeconds: Double, toSeconds: Double, bins: Int): Region? {
        if (bins <= 0 || toSeconds <= fromSeconds) return null
        val from = max(0.0, fromSeconds)
        if (from * peaks.binsPerSecond >= peaks.bins) return null
        val width = (toSeconds - from) / bins
        val low = FloatArray(bins)
        val mid = FloatArray(bins)
        val high = FloatArray(bins)
        for (index in 0 until bins) {
            val first = floor((from + index * width) * peaks.binsPerSecond).toInt()
            val last = max(first + 1, ceil((from + (index + 1) * width) * peaks.binsPerSecond).toInt())
            for (column in first until minOf(last, peaks.bins)) {
                if (peaks.low[column] > low[index]) low[index] = peaks.low[column]
                if (peaks.mid[column] > mid[index]) mid[index] = peaks.mid[column]
                if (peaks.high[column] > high[index]) high[index] = peaks.high[column]
            }
        }
        normalize(low, LOW_CEILING)
        normalize(mid, MID_CEILING)
        normalize(high, HIGH_CEILING)
        return Region(low, mid, high)
    }

    /** [region] of [id]'s kept peaks under [base], or null when it has none. Reads a file: off the main thread. */
    fun region(base: File, id: String, fromSeconds: Double, toSeconds: Double, bins: Int): Region? =
        runCatching { load(base, id)?.let { region(it, fromSeconds, toSeconds, bins) } }.getOrNull()

    /** `MixWaveform.normalize`: loud passages reach [ceiling], judged by the 97th percentile. */
    fun normalize(band: FloatArray, ceiling: Float) {
        val sorted = band.filter { it > 0f }.sorted()
        if (sorted.isEmpty()) return
        val reference = sorted[(sorted.size * 0.97).toInt().coerceAtMost(sorted.size - 1)]
        if (reference <= 1e-6f) return
        for (index in band.indices) band[index] = (band[index] / reference * ceiling).coerceAtMost(ceiling * 1.08f)
    }

    /** The last few songs' peaks: the overview only ever wants the playing pair. */
    private val memory = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Peaks>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Peaks>) = size > MEMORY_ENTRIES
        },
    )

    /** Keeps [peaks] as [id]'s under [base]. Never throws: the analysis it runs inside goes on. */
    fun save(base: File, id: String, peaks: Peaks?) {
        if (peaks == null || id.isBlank()) return
        try {
            val folder = File(base, DIR_NAME).also { it.mkdirs() }
            val file = fileFor(folder, id)
            val temporary = File(folder, file.name + ".tmp")
            temporary.writeBytes(encode(peaks))
            if (!temporary.renameTo(file)) {
                file.delete()
                temporary.renameTo(file)
            }
            temporary.delete()
            memory[id] = peaks
            prune(folder)
        } catch (_: Throwable) {
            // OutOfMemoryError included.
        }
    }

    /** [id]'s peaks from memory or under [base]; a file that does not read is deleted. */
    fun load(base: File, id: String): Peaks? {
        if (id.isBlank()) return null
        memory[id]?.let { return it }
        val file = fileFor(File(base, DIR_NAME), id)
        if (!file.isFile) return null
        val peaks = runCatching { decode(file.readBytes()) }.getOrNull()
        if (peaks == null) {
            file.delete()
            return null
        }
        memory[id] = peaks
        return peaks
    }

    /** Drops what is held in memory (tests). */
    internal fun forget() = memory.clear()

    private fun prune(folder: File) {
        val files = folder.listFiles() ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
    }

    private fun fileFor(folder: File, id: String) = File(folder, "${id.hashCode().toUInt()}_${id.length}.wave")

    /** Eight bits a column per band, on a square-root scale of that band's loudest column. */
    fun encode(peaks: Peaks): ByteArray {
        val bytes = ByteArrayOutputStream(16 + peaks.bins * 3)
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeDouble(peaks.binsPerSecond)
            out.writeInt(peaks.bins)
            for (band in arrayOf(peaks.low, peaks.mid, peaks.high)) {
                val top = band.maxOrNull()?.takeIf { it > 0f } ?: 0f
                out.writeFloat(top)
                for (value in band) {
                    out.writeByte(if (top <= 0f) 0 else (sqrt((value / top).coerceIn(0f, 1f)) * 255f).roundToInt())
                }
            }
        }
        return bytes.toByteArray()
    }

    /** What [encode] wrote, or null for anything else (another layout, a truncated file). */
    fun decode(data: ByteArray): Peaks? = runCatching {
        DataInputStream(data.inputStream()).use { input ->
            if (input.readInt() != MAGIC || input.readInt() != VERSION) return@runCatching null
            val binsPerSecond = input.readDouble()
            val bins = input.readInt()
            if (binsPerSecond <= 0.0 || bins <= 0 || bins > MAX_BINS) return@runCatching null
            val bands = Array(3) {
                val top = input.readFloat()
                FloatArray(bins) { _ ->
                    val q = input.readUnsignedByte() / 255f
                    q * q * top
                }
            }
            Peaks(binsPerSecond, bands[0], bands[1], bands[2])
        }
    }.getOrNull()
}
