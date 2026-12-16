package com.music.bitchord.fork

import androidx.compose.runtime.Composable
import androidx.media3.common.Player
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.QueueSource
import kotlinx.coroutines.CoroutineScope

/**
 * Fork: the fork's player-controller bindings, called once from `BitChordApp` in place of five
 * separate calls there.
 *
 * Why one call: `BitChordApp` sits at the JVM's 64 KB limit on one method's bytecode, and upstream
 * says so itself (v1.11 moved `LastfmSignInHost` and others out of it for that reason). Each
 * composable call inside it costs bytecode of its own (its group, its arguments, a lambda class),
 * and after the v1.11 merge the fork's five binding calls tipped it over: `:app` failed with
 * "Method too large: BitChordApp". They are side-effect bindings with no UI and no order between
 * them, so one call, placed where `play` exists, does the same.
 */
@Composable
fun ForkControllerBindings(
    controller: Player?,
    scope: CoroutineScope,
    play: (List<Song>, Int) -> Unit,
    playFrom: (List<Song>, Int, QueueSource) -> Unit,
) {
    ForkMostReplayedPhone.Attach(controller) // the player menu's "Jump to the most replayed part" seeks through this controller
    ForkQueuesBinding(controller, scope, playFrom) // saved queues
    ForkMixQueuePhone(controller, play) // a mix file's "Play these mixes" queues through this controller
    ForkBestMixQueuePhone(controller) // Best Mix order moves this controller's entries (best-mix.md rule 7)
    ForkMixTestPhone(controller) // dev builds queue a pair from adb, for mix recordings
}
