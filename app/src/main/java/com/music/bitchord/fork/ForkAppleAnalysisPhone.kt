package com.music.bitchord.fork

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.media3.common.Player
import com.music.bitchord.data.canvas.AppleMusicCanvas
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.queueTier
import com.music.bitchord.playback.smart.automixv2.ForkAppleAnalysisStore
import com.music.bitchord.playback.toSong
import com.music.bitchord.ui.player.ForkBestMixAction

/**
 * Fork: the phone's wiring of Apple Music's analysis (spec/automix/apple-analysis.md) and Best Mix
 * (spec/automix/best-mix.md). The rules are shared (`ForkAppleAnalysis`, `ForkBestMix`); here:
 * - [install]: the store beside the analyses (`files/automix_apple`), Apple's catalog reads through
 *   [AppleMusicCanvas.forkAmpGet] (the canvas client's web player token), and Best Mix's analyses folder.
 *   Called from `ForkSettings.init` next to Automix v2's evidence store.
 * - [ForkBestMixQueuePhone]: Best Mix's queue through the screen's MediaController (hosted beside
 *   [ForkMixQueuePhone] in `MainActivity`): entries are moved with `moveMediaItem`, never replaced,
 *   so each keeps everything the queue knew about it (rule 7).
 */
object ForkAppleAnalysisPhone {
    fun install(context: Context) {
        ForkAppleAnalysisStore.install(context.filesDir)
        ForkAppleAnalysisStore.ampGet = AppleMusicCanvas::forkAmpGet
        ForkBestMixAction.analysisHome = context.filesDir
    }
}

@Composable
fun ForkBestMixQueuePhone(controller: Player?) {
    val current by rememberUpdatedState(controller)
    DisposableEffect(Unit) {
        val q = object : ForkBestMixAction.Queue {
            override fun refusal(): String? = when {
                ListenTogether.state.value.controlsLocked -> "the party's host holds the queue"
                current == null -> "the player isn't ready"
                current?.shuffleModeEnabled == true -> "turn Shuffle off first"
                else -> null
            }

            // best-mix.md rule 1 (audit 2026-11-28): the crossfade controller armed or blending, as the queue chips wait for it
            override fun mixPlaying(): Boolean = ForkQueueChipsPhone.transitioning?.invoke() == true

            override fun snapshot(): Pair<Song, List<Song>>? {
                val c = current ?: return null
                if (c.mediaItemCount == 0) return null
                val at = c.currentMediaItemIndex
                val now = c.getMediaItemAt(at).toSong()
                return now to (at + 1 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            }

            override fun reorder(currentId: String?, ids: List<String>): Int {
                // on the service's player, the mix check and the moves together (ForkQueueChipsPhone.reorderUpcoming)
                ForkQueueChipsPhone.reorderUpcoming(currentId, ids)?.let { return it }
                val c = current ?: throw IllegalStateException("the player isn't ready")
                if (currentId != null && c.currentMediaItem?.mediaId != currentId) throw IllegalStateException("another song is playing now")
                val start = c.currentMediaItemIndex + 1
                var moved = 0
                for (id in ids) {
                    val target = start + moved
                    val from = (target until c.mediaItemCount).firstOrNull {
                        val item = c.getMediaItemAt(it)
                        item.mediaId == id && item.queueTier != QueueTier.AUTOPLAY
                    } ?: continue
                    if (from != target) c.moveMediaItem(from, target)
                    moved++
                }
                return moved
            }
        }
        ForkBestMixAction.queue = q
        onDispose { if (ForkBestMixAction.queue === q) ForkBestMixAction.queue = null }
    }
}
