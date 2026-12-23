package com.music.bitchord.playback.smart

import android.media.MediaDataSource
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Fork: the Automix overview's peaks ([ForkMixWavePeaks]) for a song analysed before they were kept.
 *
 * Such a song's overview still decodes its blend region when it opens (`TrackAnalyzer.mixWaveform`).
 * That decode then claims the song here, once per run, and the analyser's own thread decodes the
 * whole song once at background priority, behind any real analysis, and keeps its peaks: the next
 * open of an overview with it is a file read. Only songs an overview has shown are decoded, not the
 * whole library. A decode that stops short keeps nothing, as `TrackAnalyzer.structure` refuses one.
 * Nothing here throws.
 */
internal object ForkMixWaveBackfill {
    private const val TAG = "ForkMixWaves"

    /** As `TrackAnalyzer.MIN_DECODED_FRACTION`. */
    private const val MIN_DECODED_FRACTION = 0.95

    private val claimed = ConcurrentHashMap.newKeySet<String>()

    /** True once per run for [id]: the caller then queues [run]. */
    fun claim(id: String): Boolean = id.isNotBlank() && claimed.add(id)

    fun run(base: File, trackId: String, durationSeconds: Double, stopped: () -> Boolean, open: () -> MediaDataSource?) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            if (stopped() || !(durationSeconds > 0)) return
            val began = android.os.SystemClock.elapsedRealtime()
            val meter = ForkMixWavePeaks.Meter(durationSeconds)
            var reached = 0.0
            open()?.use { source ->
                AudioDecoder.streamRegion(source, 0.0, durationSeconds, stopped) { chunk, at, rate ->
                    meter.push(chunk, at, rate)
                    if (rate > 0) reached = maxOf(reached, at + chunk.size.toDouble() / rate)
                }
            } ?: return
            if (stopped() || reached < durationSeconds * MIN_DECODED_FRACTION) return
            ForkMixWavePeaks.save(base, trackId, meter.finish())
            Log.d(TAG, "Mix waveform peaks kept for $trackId (analysed before them) in ${android.os.SystemClock.elapsedRealtime() - began}ms")
        } catch (error: Throwable) {
            Log.w(TAG, "Mix waveform peaks for $trackId failed", error)
        }
    }
}
