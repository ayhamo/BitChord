package com.music.bitchord.playback.smart.automixv2

/**
 * Fork: playback.md "The queue during a mix" rules 6 and 7 (extension spec 31aab7f, taken from upstream v1.10.1
 * f838cd4a and b826aa5a/498b8447), for both apps.
 *
 * - Rule 6, [selfMix]: a song is never mixed into itself. Upstream's own check (`isSelfTransition`) covers only
 *   repeat all over a one-song queue (the next row is the playing one); the rule also names the same song twice
 *   in a row, two rows with one id.
 * - Rule 7, [atBoundary]: a Next or Previous pressed after the mix's own hand-over and before the player names the
 *   new song acts on the new song and never presses again. Next ends the mix and the new song goes on from where
 *   the mix had brought it; Previous ends the mix and the new song plays from its start. A second Next had skipped
 *   the new song too.
 */
object ForkMixQueueRules {

    /**
     * Rule 6: the song the queue plays next is the playing song, by its row ([currentIndex] == [nextIndex], repeat all
     * over one song) or by its id (the same song twice in a row). No mix is planned; the song plays to its end and
     * starts again as the player starts it.
     */
    fun selfMix(currentIndex: Int, nextIndex: Int, currentId: String?, nextId: String?): Boolean =
        currentIndex == nextIndex || sameSong(currentId, nextId)

    /** Rule 6 where there are no rows to compare (the PC's engine): the next song has the playing song's id. */
    fun sameSong(currentId: String?, nextId: String?): Boolean = !currentId.isNullOrEmpty() && currentId == nextId

    /** What a Next or Previous does (rule 7). */
    enum class Boundary {
        /** Not at the boundary: the player's ordinary Next or Previous. */
        ORDINARY,

        /** Next at the boundary: the mix ends and the new song goes on from where the mix had brought it. */
        CONTINUE_NEW,

        /** Previous at the boundary: the mix ends and the new song plays from its start. */
        RESTART_NEW,
    }

    /**
     * Rule 7. [mixRunning]: a mix is under way (a blend or a loop mix, not a sleep fade); [handedOver]: the mix's own
     * hand-over to the new song has happened (the phone's handoff, the PC's midpoint switch); [newSongNamed]: the
     * press came once the player named the new song (the PC's queue has moved to it; on the phone, [phoneNamed]).
     */
    fun atBoundary(next: Boolean, mixRunning: Boolean, handedOver: Boolean, newSongNamed: Boolean): Boundary = when {
        !mixRunning || !handedOver || newSongNamed -> Boundary.ORDINARY
        next -> Boundary.CONTINUE_NEW
        else -> Boundary.RESTART_NEW
    }

    /**
     * The phone's hand-over and its naming of the new song are one main-thread step (the session moves to the new
     * deck behind upstream's `StableSessionPlayer`), so the press the rule means is one made while the old song was
     * still shown and carried out just after: a command reaching the new deck within [PHONE_BOUNDARY_MS] of the
     * hand-over. A later one is the new song's own Next or Previous.
     */
    const val PHONE_BOUNDARY_MS = 400L

    /** [atBoundary]'s `newSongNamed` on the phone, [sinceHandoverMs] after the hand-over. */
    fun phoneNamed(sinceHandoverMs: Long): Boolean = sinceHandoverMs !in 0..PHONE_BOUNDARY_MS

    /**
     * [atBoundary]'s `mixRunning` on the phone: a blend or loop mix, not idle, not a sleep fade, not a skip's own
     * blend (that is the listener's Next already), and not [bailing]. A boundary press itself ends the mix with a
     * bail that leaves the phone's controller BAILING with its hand-over still true (audit 2026-11-28 item 20): a
     * second Next within the same 400 ms, with the new song on screen by then, was swallowed as a boundary press
     * too. A mix that is being called off is no longer one a press could have meant to reach.
     */
    fun phoneMixRunning(idle: Boolean, sleepFade: Boolean, skipBlend: Boolean, bailing: Boolean): Boolean =
        !idle && !sleepFade && !skipBlend && !bailing
}
