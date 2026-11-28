package com.music.bitchord.playback

import androidx.media3.exoplayer.ExoPlayer
import com.music.bitchord.data.TrackLog
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * Fork, ported from the idea of Prism 1.8.8.5's fix for #510 (Prism commit 06064530, `SpeedOutput.plays`): an output that
 * plays at 1x only must not be fought.
 *
 * Some of BitChord's outputs take a new speed and put it back to 1x by themselves, and the player then reports 1x
 * (Media3's `DefaultMediaClock` follows the renderer's clock, which is the audio sink's):
 * - the bit-perfect USB output: `BitPerfectAudioSink.setPlaybackParameters` does nothing and `getPlaybackParameters` is
 *   always 1x, and `BitPerfectRoutingSink` reports the active sink's;
 * - a float route whose AudioTrack refuses `setPlaybackParams` (a direct hi-res output): `DefaultAudioSink` then reads
 *   the track's real speed back, 1x.
 *
 * The listener's own speed is set once per change (PlaybackService's `playbackSpeed` collector), so it never fights. Two
 * fork loops did: [ForkSongSpeedRide.hold] (a song's playlist speed, every idle tick, 250 ms) and [ForkV2Ride]'s glide
 * (every fade tick, 30 ms) both set the speed again whenever the player wasn't at it, and on such an output that went back
 * and forth for as long as the song played, as Prism's `onPlaybackParametersChanged` did.
 *
 * Prism tells a 1x-only output by its encoding (float PCM skips Media3's Sonic there). Here float plays a speed through
 * AudioTrack's own params, so the encoding says nothing; what does is the output putting a speed we asked for back to
 * 1x. So per player and song (a new song is a new output track, the bit-perfect router picks its sink per format):
 * once a speed asked here is found back at 1x, nothing here asks again until the player is on another song, which gets
 * one try. A blend on such an output plays at 1x (no tempo match) instead of bouncing, and the picked speed comes back
 * on a later song whose output plays it ([restore]).
 *
 * Main thread only (the controller's tick).
 */
internal object ForkSpeedOutput {

    private class State(val song: Any?) {
        /** The last speed asked for on this song, NaN when none, and when (ms, a monotonic clock). */
        var asked = Float.NaN
        var askedAt = 0L
        /** This song's output put a speed back to 1x: it plays at 1x only. */
        var refused = false
    }

    private val states = WeakHashMap<Any, State>()

    /**
     * Whether to set [want] on [player] (playing [song], [current] its speed now). False when it is there already, or
     * when this song's output plays at 1x only: a speed asked for lately ([want] again, within [SNAP_MS] of [nowMs]) that
     * is back at 1x. Only lately: an older ask found at 1x was more likely put back by the controller (a blend's ease, a
     * retire), and a song's mix-out glide that starts on the rate its mix-in glide ended on must still play.
     */
    fun shouldSet(player: Any, song: Any?, current: Float, want: Float, nowMs: Long): Boolean {
        val s = states[player]?.takeIf { it.song == song } ?: State(song).also { states[player] = it }
        if (abs(current - want) <= EPS) return false
        if (s.refused) return false
        if (!s.asked.isNaN() && abs(s.asked - want) <= EPS && abs(current - 1f) <= EPS && nowMs - s.askedAt <= SNAP_MS) {
            s.refused = true
            runCatching { TrackLog.i("BitChord", "speed: this output plays at 1x only; x$want waits for the next song") }
            return false
        }
        s.asked = want
        s.askedAt = nowMs
        return true
    }

    /** Whether [player]'s output on [song] was found to play at 1x only. */
    fun refused(player: Any, song: Any?): Boolean = states[player]?.takeIf { it.song == song }?.refused == true

    /** [shouldSet], then sets it: the speed for the loops that ask again and again. */
    fun aim(player: ExoPlayer, speed: Float) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (shouldSet(player, songOf(player), player.playbackParameters.speed, speed, now)) player.setPlaybackSpeed(speed)
    }

    /**
     * Between mixes, with the listener's own [listener] speed not x1: a player found at 1x (an output put it back, or a
     * renderer re-enabled on Media3's clock, which had followed that output) gets the picked speed again, once per song.
     * At its speed already: nothing.
     */
    fun restore(player: ExoPlayer, listener: Float) {
        if (abs(listener - 1f) <= EPS || abs(player.playbackParameters.speed - 1f) > EPS) return
        aim(player, listener)
    }

    /** What a song is to this: the item and its place in the queue (a song repeated stays on its output, so stays one). */
    private fun songOf(player: ExoPlayer): Any? = player.currentMediaItem?.let { it.mediaId to player.currentMediaItemIndex }

    private const val EPS = 1e-4f

    /**
     * How soon after an ask a 1x reading counts as the output putting it back. Media3 reports the renderer's speed from
     * its work loop: every 10 ms or so while playing, every second while paused.
     */
    internal const val SNAP_MS = 2_000L
}
