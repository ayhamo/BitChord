package com.music.bitchord.playback.smart

/**
 * Fork: the native analyser's key confidence is r, the winning key table's correlation with the song's pitch
 * profile (native/analyzer/fork_key_strength.h; the extension's analysis-cases.md "The key", step 8), no longer
 * the gap between its two best key scores over the best, x4, which ran 0.001-0.035 and failed every 0.5 floor.
 *
 * [AnalysisStore] saves [VERSION] with each analysis and analyses one saved without it again, once, so a saved
 * gap is never read as a correlation.
 */
object ForkKeyStrength {

    /** 1: r (2026-11-28). */
    const val VERSION = 1
}
