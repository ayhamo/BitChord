package com.music.bitchord.playback

import androidx.media3.common.Player
import kotlin.math.roundToInt

/**
 * Fork: a session controller's `setVolume` moves the listener's volume, not the fade gain.
 *
 * The app keeps no volume of its own: the listener's volume is the device's (media stream, or the
 * Cast receiver's / USB DAC's through `PlaybackService`'s device-volume overrides), and
 * `ExoPlayer.volume` is only the crossfade's gain, which every transition ramps back to 1. A
 * controller that sent `COMMAND_SET_VOLUME` (a third-party Media3 remote) used to land on that gain:
 * nothing kept it, and the next crossfade jumped back to full (checked 2026-12-02 against the
 * browser extension's volume bug). The command is now turned into the device volume, on the same
 * scale the hardware keys use, so it sticks and stays after loudness levelling as theirs does.
 */
internal object ForkSessionVolume {
    /** [volume] (0..1) as a device volume step between [min] and [max]; null when there is no usable range. */
    fun deviceStep(min: Int, max: Int, volume: Float): Int? {
        if (max <= min || volume.isNaN()) return null
        return min + (volume.coerceIn(0f, 1f) * (max - min)).roundToInt()
    }

    fun forward(player: Player, volume: Float, flags: Int = 0) {
        val info = player.deviceInfo
        val step = deviceStep(info.minVolume, info.maxVolume, volume) ?: return
        player.setDeviceVolume(step, flags)
    }
}
