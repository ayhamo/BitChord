package com.music.bitchord.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** forkSectionedMoods' lazy keys: unique whatever titles and cards the server repeats. */
class ForkExploreLookTest {

    @Test
    fun `repeated, blank or same-card sections still get unique keys`() {
        // Two "Genres" sections, a blank one, and the same card heading a row in each.
        val titles = listOf("Genres", "Genres", "", "")
        val rowsPerSection = 3
        val keys = titles.flatMapIndexed { section, title ->
            listOf(forkMoodSectionKey(section, title)) + List(rowsPerSection) { row -> forkMoodRowKey(section, row) }
        }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `a section heading and a row never share a key`() {
        assertEquals(false, forkMoodSectionKey(0, "") == forkMoodRowKey(0, 0))
    }
}
