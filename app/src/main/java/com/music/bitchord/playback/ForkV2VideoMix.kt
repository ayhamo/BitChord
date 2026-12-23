package com.music.bitchord.playback

import com.music.bitchord.fork.ForkSettings
import com.music.bitchord.playback.smart.AutomixStyle

/**
 * Fork: Automix v2 mixes music videos (the extension's spec/automix/versions.md "A music video loops too", since
 * 2026-12-01; imported and custom mixes play as placed, ruled 2026-11-26). Upstream's controller never plans, analyses
 * or cues a pair with a video row on either side; under v2 that left a saved mix into a song whose only copy in the
 * listener's region is an uploaded video playing as a gap: A ran out, about 6 s of silence, then B (club pair 9, Sorry
 * -> One Dance, `ki0Ocze98U8`, recorded 2026-12-12). The video's own audio is analysed, its loops sit on its own
 * downbeats and its vocal mask stands in for synced lyrics, all as for a song.
 *
 * Safe for the picture: a music video's picture is a separate silent player held to the session's audio clock
 * ([com.music.bitchord.ui.player.MusicVideoEngine]); the blend's two audio players are untouched by it. Upstream's own
 * planner (the BitChord style) keeps its rule.
 */
internal object ForkV2VideoMix {
    fun on(): Boolean = ForkSettings.automixStyle.value == AutomixStyle.V2
}
