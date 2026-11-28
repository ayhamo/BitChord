package com.music.bitchord.desktop

import com.music.bitchord.playback.smart.automixv2.ForkMixQueueRules

/**
 * Fork: playback.md "The queue during a mix" rule 7 on the PC ([ForkMixQueueRules.atBoundary]).
 *
 * The engine's hand-over is its midpoint switch ([DesktopPlaybackEngine]'s `switchDisplay`, or a loop mix's or a skip's
 * hand-over), reported on the audio thread through `onCrossfaded`; the window names the new song a moment later, when
 * the coroutine it launches moves the queue. A Next pressed in between read the queue still on the old song, so it
 * "went on" to the new song: a cut back to its start. A Previous went back to the old song. Now, between [handedOver]
 * and [named], Next ends the mix and the new song goes on from where the mix had brought it, and Previous ends it and
 * plays the new song from its start; neither moves the queue again.
 */
internal object ForkMixBoundaryDesktop {

    /** The song the engine handed over to and the window hasn't named yet, else null. */
    @Volatile
    private var pendingTo: String? = null

    /** From `onCrossfaded`, before its coroutine is launched (audio thread). */
    fun handedOver(songId: String) {
        pendingTo = songId
    }

    /** From that coroutine, once the queue and the selection name [songId]. */
    fun named(songId: String) {
        if (pendingTo == songId) pendingTo = null
    }

    /** What a press does now; [ForkMixQueueRules.Boundary.ORDINARY] outside the window. */
    fun boundary(next: Boolean): ForkMixQueueRules.Boundary {
        val pending = pendingTo
        return ForkMixQueueRules.atBoundary(next, mixRunning = pending != null, handedOver = pending != null, newSongNamed = pending == null)
    }

    /**
     * Next ([next]) or Previous in the window: carried out on [engine] and true; false outside it, for the window's
     * own Next or Previous. A seek is how the engine ends a mix past its switch and lands in the new song
     * (`performSeek` promotes the incoming deck), so Next seeks to where the new song is heard now.
     */
    fun press(next: Boolean, engine: DesktopPlaybackEngine): Boolean {
        val action = boundary(next)
        if (action == ForkMixQueueRules.Boundary.ORDINARY) return false
        val state = engine.state.value
        val target = if (action == ForkMixQueueRules.Boundary.RESTART_NEW) 0L else heardNowMs(state, System.nanoTime())
        DesktopTrackLog.log("${if (next) "Next" else "Previous"} at the mix's hand-over: acts on the new song at ${target}ms ($action)")
        engine.seekTo(target)
        return true
    }

    /** The position heard now: the last reading, moved on by the time since it while playing. */
    internal fun heardNowMs(state: DesktopPlaybackState, nowNanos: Long): Long {
        val moved = if (state.isPlaying && state.positionSampledAtNanos > 0L) ((nowNanos - state.positionSampledAtNanos) / 1_000_000L).coerceAtLeast(0L) else 0L
        val at = state.positionMs + moved
        return if (state.durationMs > 0L) at.coerceAtMost(state.durationMs) else at
    }

    /** Tests only. */
    internal fun reset() {
        pendingTo = null
    }
}
