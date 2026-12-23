package com.music.bitchord.data.canvas

import kotlin.test.Test
import kotlin.test.assertEquals

/** canvas.md §3 rule 12: the extension's `appleTitle` cases (scripts/canvas_cases_tests.mjs `appleTitle`). */
class ForkAppleTitleTest {
    @Test fun `an Audio tag leaves the title`() = assertEquals("Which One", appleTitle("Which One (Audio)"))

    @Test fun `tags of several words, square brackets, any case`() =
        assertEquals("Song", appleTitle("Song [OFFICIAL Music Video] (Lyric Video) (Visualizer)"))

    @Test fun `other brackets stay`() =
        assertEquals("Song (Remix) (feat. B) (Live Audio)", appleTitle("Song (Remix) (feat. B) (Live Audio)"))

    @Test fun `a title of tags only is searched as it is`() =
        assertEquals("(Official Audio)", appleTitle("(Official Audio)"))

    @Test fun `M slash V and 4K are tags`() = assertEquals("Song", appleTitle("Song (M/V) [4K]"))

    @Test fun `a plain title is unchanged`() = assertEquals("Song", appleTitle("Song"))
}
