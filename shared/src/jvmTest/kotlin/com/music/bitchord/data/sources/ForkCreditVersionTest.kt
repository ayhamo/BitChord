package com.music.bitchord.data.sources

import com.music.bitchord.data.model.Song
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Audit 2026-11-28 item 15: the credit-version exemption was decided per side with that side's own
 * credit, so the very same "(Suzy Version)" title was refused when only one side credits Suzy.
 */
class ForkCreditVersionTest {

    private fun row(title: String, artist: String) =
        Song(videoId = "r1", title = title, artist = artist, thumbnailUrl = null, durationText = "3:25")

    @Test
    fun theSameAsideMatchesWhicheverSideCreditsItsNames() {
        // only the row credits Suzy
        assertNotNull(TrackMatcher.score(row("Dream On Me (Suzy Version)", "Lumen & Suzy"), TrackMatcher.Target("Dream On Me (Suzy Version)", "Lumen", 205)))
        // the mirror: only YouTube's side credits Suzy
        assertNotNull(TrackMatcher.score(row("Dream On Me (Suzy Version)", "Lumen"), TrackMatcher.Target("Dream On Me (Suzy Version)", "Lumen & Suzy", 205)))
        // both credit her, as before
        assertNotNull(TrackMatcher.score(row("Dream On Me (Suzy Version)", "Lumen & Suzy"), TrackMatcher.Target("Dream On Me (Suzy Version)", "Lumen & Suzy", 205)))
    }

    @Test
    fun otherAsidesKeepTheirRules() {
        // a sibling release is still another release (the spec's case: YouTube's "(Official - Suzy)")
        assertNull(TrackMatcher.score(row("Dream On Me (Baekhyun Version)", "Lumen & Baekhyun"), TrackMatcher.Target("Dream On Me (Official - Suzy)", "Lumen", 205)))
        assertNotNull(TrackMatcher.score(row("Dream On Me (Suzy Version)", "Lumen & Suzy"), TrackMatcher.Target("Dream On Me (Official - Suzy)", "Lumen", 205)))
        // a YouTube side naming no one takes no credit version
        assertNull(TrackMatcher.score(row("Dream On Me (Suzy Version)", "Lumen & Suzy"), TrackMatcher.Target("Dream On Me", "Lumen", 205)))
        // the Mi Chico credit still passes for YouTube's "(Official - …)" title
        assertNotNull(TrackMatcher.score(row("Mi Chico (Jason Derulo x Melody Version)", "DJ Goja, Jason Derulo & Melody"), TrackMatcher.Target("Mi Chico (Official - Jason Derulo x Melody)", "DJ Goja", 205)))
    }

    @Test
    fun theSameAsideStaysAVersionAgainstThePlainSong() {
        // both carry it, so neither drops it: still not the plain song
        assertNull(TrackMatcher.score(row("Dream On Me", "Lumen & Suzy"), TrackMatcher.Target("Dream On Me (Suzy Version)", "Lumen", 205)))
    }
}
