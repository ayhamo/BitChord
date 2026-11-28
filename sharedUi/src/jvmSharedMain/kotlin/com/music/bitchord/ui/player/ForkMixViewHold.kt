package com.music.bitchord.ui.player

import com.music.bitchord.data.settings.MixTransitionView

/**
 * Fork: when the Automix overview lets a finished mix go for the next pair's plan (both apps; the
 * hook is in upstream's `MixViewOverlay`).
 *
 * Upstream keeps a blend's last frame on screen until the popup is dismissed, and never moves on to
 * the preview of the pair after it ("rather than the popup jumping to the plan for the pair after
 * it"). Under Automix v2 the popup is also the transition editor, and the editor only draws the pair
 * the planner names now (`editorModel`: `ForkMixPicks.Planned.isShownAs` on the decks' titles, and
 * `ForkV2EditorFeed` holds only the latest plan). Once the mix had played, the planner named the next
 * pair (B -> C) while the popup still drew A -> B, so the editor had no plan for what it drew: it showed
 * "Planning the mix…" with every control greyed out until the popup was closed (seen on the phone
 * 2026-11-28 after Vaina Loca -> SI NO ES CONTIGO, over 35 s). spec/automix/playback.md "The queue
 * during a mix" rule 2 names that state as the bug: the overview must show the plan as it is now.
 *
 * So under Automix v2 the held frame gives way as soon as a preview of another pair arrives (the
 * hosts publish one only between blends, while the popup is up: the phone's
 * `CrossfadeController.publishMixPreview`, the PC's `ForkMixPreview.planned`), which is the plan the
 * editor can draw and edit. The same pair planned again (the outgoing song played again, rule 2) keeps
 * the frame: the editor already matches it. Under BitChord's own style nothing changes: the editor
 * isn't drawn there, and upstream's hold stays.
 */
internal object ForkMixViewHold {

    /**
     * Whether the overlay, holding [held] (a finished blend's last frame), shows [preview] instead.
     * [active]: Automix v2's picks apply (`ForkMixPicks.active`).
     */
    fun movesOn(active: Boolean, held: MixTransitionView?, preview: MixTransitionView?): Boolean {
        if (!active || held == null || preview == null) return false
        return held.outgoing.title != preview.outgoing.title || held.incoming.title != preview.incoming.title
    }
}
