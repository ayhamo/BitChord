package com.music.bitchord.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import com.music.bitchord.playback.smart.automixv2.ForkMixQueueRules

/**
 * Fork: playback.md "The queue during a mix" rule 6 on the phone ([ForkMixQueueRules.selfMix]): the queue's next
 * song is the playing one, by its row (repeat all over one song, upstream's `isSelfTransition`) or by its id (the
 * same song twice in a row, which upstream's row check lets through). No mix is planned into it.
 */
internal fun Player.forkNextIsSelf(): Boolean {
    val next = nextMediaItemIndex
    if (next == C.INDEX_UNSET || next !in 0 until mediaItemCount) return false
    return ForkMixQueueRules.selfMix(currentMediaItemIndex, next, currentMediaItem?.mediaId, getMediaItemAt(next).mediaId)
}
