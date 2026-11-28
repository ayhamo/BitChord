package com.music.bitchord.data.sources

/**
 * Fork (rulebook protocol.md §7 "Credit versions", 2026-11-28; the spec marks it "ours, not in
 * BitChord a2d886e6"): a bracketed "(<credited artists> Version)" names who sings the release, it is
 * not another take. Apple files YouTube's "Mi Chico (Official - Jason Derulo x Melody)" by DJ Goja
 * (`3Eb2LTRoHVQ`) as "Mi Chico (Jason Derulo x Melody Version)" by "DJ Goja, Jason Derulo & Melody";
 * [TrackMatcher]'s bracket pass filed "version" as a version mark, so the very same recording was
 * refused for not being the plain song.
 *
 * Only the narrow shape counts: "version" is the aside's last word, and every word before it is a
 * word of the row's own artist credit, with `x`, `and` (`&` is normalised to it) and `vs` allowed
 * between names. Any other word keeps the aside a version, so "… Version Sped Up", "… Dance Tutorial
 * Version" and "Taylor's Version" (a re-recording; "taylors" is not the credit's "taylor") stay
 * refused. With no credit known (an album name, a query) it never applies.
 */
object ForkCreditVersion {

    private val WORD_SPLIT = Regex("""[\s.·~〜]+""")
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]""")
    private val JOINERS = setOf("x", "×", "and", "vs")

    /** Whether the bracketed [aside] (already normalised by the matcher) is a credit of [artist]. */
    fun isCredit(aside: String, artist: String): Boolean {
        if (artist.isBlank()) return false
        val words = wordsOf(aside)
        if (words.size < 2 || words.last() != "version") return false
        val names = words.dropLast(1)
        val credited = wordsOf(TrackMatcher.normalize(artist)).toSet()
        // a joiner only between names: "(x Version)" or "(Melody and Version)" is not a credit
        if (names.first() in JOINERS || names.last() in JOINERS) return false
        return names.all { it in credited || it in JOINERS }
    }

    private fun wordsOf(text: String) =
        TrackMatcher.foldLatin(text).split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() }
}
