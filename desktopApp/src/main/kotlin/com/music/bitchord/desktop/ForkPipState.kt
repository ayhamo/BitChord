package com.music.bitchord.desktop

import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.Song

/**
 * What the picture-in-picture window shows (fork; ported from BitChord Desktop Revived v1.10.1
 * `DesktopPipState.kt`). Borrowed state only: the window owns no resolver, repository or player,
 * so closing it can never stop or change playback.
 */
internal data class ForkPipState(
    val song: Song?,
    val playing: Boolean,
    val loading: Boolean,
    val buffering: Boolean,
    val durationMs: Long,
    val previous: Boolean,
    val next: Boolean,
    val controlsLocked: Boolean,
    /** The track [lyrics] were found for; see [currentLyrics]. */
    val lyricsTrack: String?,
    val lyrics: List<LyricLine>?,
    val lyricsLoading: Boolean,
    val lyricsError: String?,
)

/**
 * The window's spacing and type, grown continuously with its size (Revived's `DesktopPipLayout`):
 * nothing jumps between breakpoints while the window is dragged larger, and at the 340 x 210
 * minimum the transport, seek bar and title still fit.
 */
internal data class ForkPipLayout(
    val padding: Float,
    val gap: Float,
    val titleSp: Float,
    val lyricSp: Float,
    val transport: Float,
    val sideBySide: Boolean,
) {
    companion object {
        fun at(width: Float, height: Float): ForkPipLayout {
            val room = ((minOf(width, height) - 180f) / 420f).coerceIn(0f, 1f)
            return ForkPipLayout(
                10 + room * 14, 4 + room * 8, 13 + room * 9,
                14 + room * 15, 34 + room * 14, width >= 640 && height >= 300 && width >= height * 1.2f,
            )
        }
    }
}

internal data class ForkPipLyricSelection(val index: Int, val instrumental: Boolean)

/**
 * The line to show at [adjustedPositionMs] (Revived's `desktopPipLyricSelection`). A gap shorter
 * than 750 ms between two sung lines is a breath, not an instrumental: showing "Instrumental" for it
 * flashed between every verse. A line with a known end counts as over 250 ms after it.
 */
internal fun forkPipLyricSelection(lines: List<LyricLine>, adjustedPositionMs: Long): ForkPipLyricSelection {
    var index = lines.indexOfLast { it.timeMs <= adjustedPositionMs }
    var line = lines.getOrNull(index)
    val next = lines.getOrNull(index + 1)
    if (line?.isGap == true && next != null && next.timeMs - line.timeMs < 750 && index > 0) {
        index -= 1
        line = lines[index]
        return ForkPipLyricSelection(index, false)
    }
    return ForkPipLyricSelection(
        index,
        line == null || line.isGap ||
            (line.hasKnownEnd && adjustedPositionMs >= line.endMs + 250 &&
                (next == null || next.timeMs - line.endMs >= 750)),
    )
}

/**
 * The lyrics only when they belong to the song shown: between a skip and the lookup for the new
 * song a composition could otherwise draw the old song's words under the new title.
 */
internal fun ForkPipState.currentLyrics(): List<LyricLine>? = lyrics.takeIf { lyricsTrack == song?.videoId }
