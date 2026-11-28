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
 * word of the row's own artist credit, with `x`, `and` (`&` is normalised to it), `vs`, `the`, `with`
 * and `feat` allowed between names. Any other word keeps the aside a version, so "… Version Sped Up",
 * "… Dance Tutorial Version" and "Taylor's Version" (a re-recording; "taylors" is not the credit's
 * "taylor") stay refused. With no credit known (an album name, a query) it never applies.
 *
 * Audit of 2026-11-28 (protocol.md §7, blob 447961dc; the extension's f0c69a6, `CREDIT_GLUE`):
 * - The names compare with accents folded on both sides (YouTube's "Melody" is the credit's "Mélody").
 * - `the`, `with` and `feat` / `ft` / `featuring` may join names, as `x`, `and` and `vs` do.
 * - No name may be one of the matcher's version or noise words ([TrackMatcher.forkTakeOrNoise]):
 *   "(Karaoke Kings Version)" by "Stevie Lane, Karaoke Kings" is a karaoke take even though "karaoke"
 *   is a word of that credit; before, it passed for the plain song.
 *
 * Sibling releases (protocol.md §7, blob e2a28992; the extension's b6f38c3; the owner's word 2026-11-28):
 * when a row is scored against a YouTube song (`TrackMatcher.score` passes [named], YouTube's title and
 * credit), each name must also be one YouTube's side names: against "Dream On Me (Official - Suzy)" by
 * Lumen, "(Suzy Version)" is the song and "(Baekhyun Version)" another release, and a YouTube side that
 * names no one ("Dream On Me") takes no credit version. Queries and other parses pass none and are unchanged.
 *
 * The same aside on both titles (audit 2026-11-28, item 15): the exemption is decided per side with that
 * side's own credit, so YouTube's "Dream On Me (Suzy Version)" by "Lumen" kept "version" while the row
 * "Dream On Me (Suzy Version)" by "Lumen & Suzy" dropped it, and `score` refused the very same title for
 * `{version} != {}` (the mirror case too). When `score` passes [other] (the other side's title) and that
 * title carries the same "… Version" words, neither side drops them: the two titles agree on the aside,
 * whoever it credits, so both keep "version" and compare equal. Before 80abad4c both did exactly that.
 */
object ForkCreditVersion {

    private val WORD_SPLIT = Regex("""[\s.·~〜]+""")
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]""")
    private val JOINERS = setOf("x", "×", "and", "vs", "the", "with", "feat", "ft", "featuring")

    /**
     * Whether the bracketed [aside] (already normalised by the matcher) is a credit of [artist]; with [named]
     * (the YouTube side's title and credit), only when that side names each of its names too; with [other]
     * (the other side's title), never when that title carries the same aside.
     */
    fun isCredit(aside: String, artist: String, named: String? = null, other: String? = null): Boolean {
        if (artist.isBlank()) return false
        val words = wordsOf(aside)
        if (words.size < 2 || words.last() != "version") return false
        if (other != null && carries(wordsOf(TrackMatcher.normalize(other)), words)) return false
        val names = words.dropLast(1)
        val credited = wordsOf(TrackMatcher.normalize(artist)).toSet()
        // a joiner only between names: "(x Version)" or "(Melody and Version)" is not a credit; one that is
        // itself a word of the credit ("The" of "The Chainsmokers") may lead or end it
        fun loose(w: String) = w in JOINERS && w !in credited
        if (loose(names.first()) || loose(names.last())) return false
        val rest = names.filter { it !in JOINERS }
        if (rest.isEmpty()) return false
        if (!(names.all { it in credited || it in JOINERS } && rest.none(TrackMatcher::forkTakeOrNoise))) return false
        if (named == null) return true
        val other = wordsOf(TrackMatcher.normalize(named)).toSet()
        return rest.all { it in other }
    }

    /** Whether [words] appear in [title] in a row. */
    private fun carries(title: List<String>, words: List<String>) =
        title.windowed(words.size).any { it == words }

    private fun wordsOf(text: String) =
        TrackMatcher.foldLatin(text).split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() }
}
