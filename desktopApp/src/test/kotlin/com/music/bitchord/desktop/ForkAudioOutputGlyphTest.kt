package com.music.bitchord.desktop

import androidx.compose.ui.unit.dp
import com.music.bitchord.ui.player.AudioOutputDevice
import com.music.bitchord.ui.player.AudioOutputKind
import com.music.bitchord.ui.player.BluetoothForm
import kotlin.test.Test
import kotlin.test.assertEquals

/** Desktop Revived v1.10.1's AudioOutputGlyphTest, for ForkAudioOutputGlyph. */
class ForkAudioOutputGlyphTest {
    private fun glyph(kind: AudioOutputKind, form: BluetoothForm = BluetoothForm.UNKNOWN) =
        forkAudioOutputGlyphKind(AudioOutputDevice(1, "Device", kind, true, form), false, false)

    @Test fun localOutputAndAllDeviceForms() {
        assertEquals(ForkAudioOutputGlyphKind.AIRPLAY, forkAudioOutputGlyphKind(null, false, false))
        assertEquals(ForkAudioOutputGlyphKind.AIRPLAY, glyph(AudioOutputKind.PHONE))
        assertEquals(ForkAudioOutputGlyphKind.BUDS, glyph(AudioOutputKind.BLUETOOTH, BluetoothForm.BUDS))
        assertEquals(ForkAudioOutputGlyphKind.HEADPHONES, glyph(AudioOutputKind.BLUETOOTH, BluetoothForm.HEADPHONES))
        assertEquals(ForkAudioOutputGlyphKind.HEADPHONES, glyph(AudioOutputKind.BLUETOOTH))
        assertEquals(ForkAudioOutputGlyphKind.SPEAKER, glyph(AudioOutputKind.BLUETOOTH, BluetoothForm.SPEAKER))
        assertEquals(ForkAudioOutputGlyphKind.CAR, glyph(AudioOutputKind.BLUETOOTH, BluetoothForm.CAR))
        assertEquals(ForkAudioOutputGlyphKind.HEADPHONES, glyph(AudioOutputKind.WIRED))
        assertEquals(ForkAudioOutputGlyphKind.HEADPHONES, glyph(AudioOutputKind.USB))
        assertEquals(ForkAudioOutputGlyphKind.TV, glyph(AudioOutputKind.HDMI))
        assertEquals(ForkAudioOutputGlyphKind.SPEAKER, glyph(AudioOutputKind.OTHER))
    }

    @Test fun remoteOutputWinsOverLocalRoute() {
        val buds = AudioOutputDevice(1, "Buds", AudioOutputKind.BLUETOOTH, true, BluetoothForm.BUDS)
        assertEquals(ForkAudioOutputGlyphKind.CAST, forkAudioOutputGlyphKind(buds, true, true))
        assertEquals(ForkAudioOutputGlyphKind.WATCH, forkAudioOutputGlyphKind(buds, false, true))
    }

    @Test fun opticalSizingMatchesUpstream() {
        assertEquals(19.5.dp, ForkAudioOutputGlyphKind.AIRPLAY.pillSize)
        assertEquals(29.dp, ForkAudioOutputGlyphKind.BUDS.pillSize)
        assertEquals(21.dp, ForkAudioOutputGlyphKind.CAST.pillSize)
        assertEquals(17.dp, ForkAudioOutputGlyphKind.WATCH.pillSize)
        assertEquals(19f, ForkAudioOutputGlyphKind.AIRPLAY.sizeForAirPlay(19.dp).value, 0.001f)
    }
}
