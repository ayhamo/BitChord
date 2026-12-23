package com.music.bitchord.ui.player

/**
 * Fork: a song's key as its Camelot code, for the Automix overview's teal key pill (spec/automix/editor.md §14
 * rule 8: "2B", with the key's name as the pill's tooltip).
 *
 * A display mapping only, the spec's 24-key table word for word: the analysis, its own Camelot fields
 * (`ForkV2BeatGrid.camelot`) and the planner don't change, so this deliberately doesn't reuse the planner's tables —
 * a change there would otherwise move what the overview shows, and the spec pins the two apart.
 *
 * Reads the analysers' spellings: "A♭ minor" (TrackAnalysis, upstream's analyser), "F# major", "Bb min", "F#m". A
 * key it can't read is null, and the overview then shows no pill (rule 8: no key, no pill).
 */
object ForkCamelot {

    /** editor.md §14 rule 8, the Major column: tonic → its number on the B ring. */
    private val MAJOR = mapOf(
        "B" to 1, "F#" to 2, "Gb" to 2, "C#" to 3, "Db" to 3, "G#" to 4, "Ab" to 4, "D#" to 5, "Eb" to 5,
        "A#" to 6, "Bb" to 6, "F" to 7, "C" to 8, "G" to 9, "D" to 10, "A" to 11, "E" to 12,
    )

    /** The Minor column: tonic → its number on the A ring. */
    private val MINOR = mapOf(
        "G#" to 1, "Ab" to 1, "D#" to 2, "Eb" to 2, "A#" to 3, "Bb" to 3, "F" to 4, "C" to 5, "G" to 6,
        "D" to 7, "A" to 8, "E" to 9, "B" to 10, "F#" to 11, "Gb" to 11, "C#" to 12, "Db" to 12,
    )

    /** "F# major" → "2B", "A♭ minor" → "1A"; null for a blank key or one it can't read. */
    fun code(key: String?): String? {
        if (key.isNullOrBlank()) return null
        val parts = key.trim().replace('♯', '#').replace('♭', 'b').split(Regex("\\s+"))
        val (tonicRaw, mode) = when (parts.size) {
            2 -> parts[0] to parts[1].lowercase()
            // "F#m" / "Am": the short minor; a bare tonic says nothing about its mode
            1 -> if (parts[0].length >= 2 && parts[0].endsWith("m")) parts[0].dropLast(1) to "minor" else return null
            else -> return null
        }
        val tonic = tonicRaw.lowercase().replaceFirstChar { it.uppercase() }
        val minor = when (mode) {
            "minor", "min", "m" -> true
            "major", "maj" -> false
            else -> return null
        }
        val n = (if (minor) MINOR else MAJOR)[tonic] ?: return null
        return "$n${if (minor) "A" else "B"}"
    }
}
