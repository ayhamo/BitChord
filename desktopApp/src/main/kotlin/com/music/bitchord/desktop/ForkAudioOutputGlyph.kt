package com.music.bitchord.desktop

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.sharedui.resources.Res as SharedRes
import com.music.bitchord.sharedui.resources.ic_output_buds
import com.music.bitchord.sharedui.resources.ic_output_speaker
import com.music.bitchord.ui.player.AudioOutputDevice
import com.music.bitchord.ui.player.AudioOutputKind
import com.music.bitchord.ui.player.BluetoothForm
import com.music.bitchord.ui.player.PlayerHost
import org.jetbrains.compose.resources.vectorResource

/**
 * Fork: the player bar's output button shows where the sound goes (Desktop Revived v1.10.1
 * `AudioOutputGlyph.kt` and `DesktopAudioOutputButton`): AirPlay for the computer's own output
 * (the "System default" row, which `DesktopPlayerHost` now reports as [AudioOutputKind.PHONE]),
 * buds, headphones, a speaker, a car, a TV for HDMI, or cast / watch while those are active, in
 * place of the fixed headphones it always drew. The choice is the phone pill's
 * (`PlayerControls.rememberOutputGlyph`), copied here so upstream's private one stays untouched.
 *
 * Sizes are BitChord mobile's optical sizes (the pill's `PILL_OUTPUT_*`): a glyph's visible bounds
 * are not its viewport (AirPlay fills its box, earbuds are wide), so each is scaled against the
 * size the caller gives AirPlay ([sizeForAirPlay]).
 */
internal enum class ForkAudioOutputGlyphKind(val pillSize: Dp) {
    AIRPLAY(19.5.dp),
    BUDS(29.dp),
    HEADPHONES(23.dp),
    SPEAKER(23.dp),
    CAR(23.dp),
    CAST(21.dp),
    WATCH(17.dp),
    TV(21.dp),
    ;

    /** This glyph's size when AirPlay is drawn at [airPlaySize]. */
    fun sizeForAirPlay(airPlaySize: Dp): Dp = pillSize * (airPlaySize.value / AIRPLAY_PILL)
}

private const val AIRPLAY_PILL = 19.5f

/** Revived's `audioOutputGlyphKind`: off-device first (cast, watch), then the active route. */
internal fun forkAudioOutputGlyphKind(
    active: AudioOutputDevice?,
    castConnected: Boolean,
    watchActive: Boolean,
): ForkAudioOutputGlyphKind = when {
    castConnected -> ForkAudioOutputGlyphKind.CAST
    watchActive -> ForkAudioOutputGlyphKind.WATCH
    else -> when (active?.kind) {
        null, AudioOutputKind.PHONE -> ForkAudioOutputGlyphKind.AIRPLAY
        AudioOutputKind.BLUETOOTH -> when (active.form) {
            BluetoothForm.BUDS -> ForkAudioOutputGlyphKind.BUDS
            BluetoothForm.SPEAKER -> ForkAudioOutputGlyphKind.SPEAKER
            BluetoothForm.CAR -> ForkAudioOutputGlyphKind.CAR
            BluetoothForm.HEADPHONES, BluetoothForm.UNKNOWN -> ForkAudioOutputGlyphKind.HEADPHONES
        }
        AudioOutputKind.WIRED, AudioOutputKind.USB -> ForkAudioOutputGlyphKind.HEADPHONES
        AudioOutputKind.HDMI -> ForkAudioOutputGlyphKind.TV
        AudioOutputKind.OTHER -> ForkAudioOutputGlyphKind.SPEAKER
    }
}

/** The active output's glyph kind, from [host]'s outputs, cast and watch state. */
@Composable
internal fun rememberForkAudioOutputGlyphKind(host: PlayerHost = DesktopPlayerHost): ForkAudioOutputGlyphKind {
    val cast by host.castState.collectAsState()
    val watch by host.watchOutput.collectAsState()
    val active = host.rememberAudioOutputs().firstOrNull { it.isActive }
    return forkAudioOutputGlyphKind(active, cast.connectedName != null, watch.active)
}

/** The vector for [kind]: Revived's SF-style set, and the phone's own buds / speaker drawings. */
@Composable
internal fun forkOutputGlyphIcon(kind: ForkAudioOutputGlyphKind): ImageVector = when (kind) {
    ForkAudioOutputGlyphKind.AIRPLAY -> DesktopIcons.Audio.AirPlay
    ForkAudioOutputGlyphKind.BUDS -> vectorResource(SharedRes.drawable.ic_output_buds)
    ForkAudioOutputGlyphKind.HEADPHONES -> DesktopIcons.Audio.Headphones
    ForkAudioOutputGlyphKind.SPEAKER -> vectorResource(SharedRes.drawable.ic_output_speaker)
    ForkAudioOutputGlyphKind.CAR -> DesktopIcons.Audio.Car
    ForkAudioOutputGlyphKind.CAST -> DesktopIcons.Audio.CastConnected
    ForkAudioOutputGlyphKind.WATCH -> DesktopIcons.Audio.Watch
    ForkAudioOutputGlyphKind.TV -> DesktopIcons.Audio.Tv
}

/** The player bar's output glyph, AirPlay at [airPlaySize] and the others sized to match it (never over [max]). */
@Composable
internal fun ForkAudioOutputGlyphIcon(tint: Color, airPlaySize: Dp = 19.dp, max: Dp = 32.dp) {
    val kind = rememberForkAudioOutputGlyphKind()
    Icon(
        forkOutputGlyphIcon(kind),
        DesktopStrings["audio_output", "Audio output"],
        tint = tint,
        modifier = Modifier.size(kind.sizeForAirPlay(airPlaySize).coerceAtMost(max)),
    )
}
