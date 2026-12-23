package com.music.bitchord.fork

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.playback.QueueCoordinator.asQueueEntry
import com.music.bitchord.playback.toMediaItem
import kotlinx.coroutines.launch

/**
 * Fork, dev builds only: queues one song pair from adb, for recording a mix against Spotify's own playback.
 * `adb shell am broadcast -a com.dev.bitchord.TEST_PAIR -p com.dev.bitchord --es a <A id> --es b <B id> --el at <ms into A>`
 * replaces the queue with A then B and plays A from `at`. Nothing is registered in a prod build.
 */
@Composable
fun ForkMixTestPhone(controller: Player?) {
    if (BuildConfig.FLAVOR != "dev") return
    val context = LocalContext.current
    val current by rememberUpdatedState(controller)
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val a = intent.getStringExtra("a") ?: return
                val b = intent.getStringExtra("b") ?: return
                val at = intent.getLongExtra("at", 0L)
                scope.launch {
                    val p = current ?: run { Log.w(TAG, "no player"); return@launch }
                    val songs = listOf(a, b).map { YtMusicRepository.trackLinks(it).getOrNull() }
                    if (songs.any { it == null }) run { Log.w(TAG, "could not resolve $a / $b"); return@launch }
                    val items = songs.map {
                        it!!.copy(playbackSourceType = PlaybackSourceType.QUEUE).asQueueEntry(QueueTier.CONTEXT).toMediaItem()
                    }
                    com.music.bitchord.playback.QueueShuffle.disableForNextQueue()
                    p.setMediaItems(items, 0, at)
                    p.prepare()
                    p.play()
                    Log.i(TAG, "queued $a -> $b at $at ms")
                }
            }
        }
        val filter = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(receiver, filter)
        onDispose { context.unregisterReceiver(receiver) }
    }
}

private const val ACTION = "com.dev.bitchord.TEST_PAIR"
private const val TAG = "ForkMixTest"
