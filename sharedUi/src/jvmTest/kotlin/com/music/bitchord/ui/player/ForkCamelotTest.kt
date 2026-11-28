package com.music.bitchord.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fork: the overview's key pill (spec/automix/editor.md §14 rule 8): the spec's 24-key Camelot table, every row. */
class ForkCamelotTest {

    /** The table as the spec gives it: each row's major and minor key, with both spellings where it gives two. */
    private val table = listOf(
        listOf("B") to "1B", listOf("G#", "Ab") to "1A",
        listOf("F#", "Gb") to "2B", listOf("D#", "Eb") to "2A",
        listOf("C#", "Db") to "3B", listOf("A#", "Bb") to "3A",
        listOf("G#", "Ab") to "4B", listOf("F") to "4A",
        listOf("D#", "Eb") to "5B", listOf("C") to "5A",
        listOf("A#", "Bb") to "6B", listOf("G") to "6A",
        listOf("F") to "7B", listOf("D") to "7A",
        listOf("C") to "8B", listOf("A") to "8A",
        listOf("G") to "9B", listOf("E") to "9A",
        listOf("D") to "10B", listOf("B") to "10A",
        listOf("A") to "11B", listOf("F#", "Gb") to "11A",
        listOf("E") to "12B", listOf("C#", "Db") to "12A",
    )

    @Test
    fun everyKeyOfTheSpecsTableHasItsCode() {
        assertEquals(24, table.size)
        assertEquals(24, table.map { it.second }.toSet().size)
        for ((tonics, code) in table) {
            val mode = if (code.endsWith("B")) "major" else "minor"
            for (t in tonics) assertEquals("$t $mode", code, ForkCamelot.code("$t $mode"))
        }
    }

    @Test
    fun theAnalysersSpellingsRead() {
        assertEquals("1A", ForkCamelot.code("A♭ minor")) // TrackAnalysis's
        assertEquals("2B", ForkCamelot.code("F♯ major"))
        assertEquals("4A", ForkCamelot.code("  f   Minor "))
        assertEquals("3A", ForkCamelot.code("Bb min"))
        assertEquals("8B", ForkCamelot.code("C maj"))
        assertEquals("11A", ForkCamelot.code("F#m"))
        assertEquals("8A", ForkCamelot.code("Am"))
    }

    @Test
    fun noKeyOrAnUnreadableOneHasNoPill() {
        assertNull(ForkCamelot.code(null))
        assertNull(ForkCamelot.code(""))
        assertNull(ForkCamelot.code("   "))
        assertNull(ForkCamelot.code("C")) // no mode
        assertNull(ForkCamelot.code("H major"))
        assertNull(ForkCamelot.code("C dorian"))
        assertNull(ForkCamelot.code("Cb major")) // not in the table
    }
}
