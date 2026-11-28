package com.music.bitchord.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.smart.AnalysisStore
import com.music.bitchord.playback.smart.TrackAnalysis
import com.music.bitchord.playback.smart.automixv2.ForkAppleAnalysisStore
import com.music.bitchord.playback.smart.automixv2.ForkBestMix
import com.music.bitchord.playback.smart.automixv2.ForkV2Analysis
import com.music.bitchord.playback.smart.automixv2.ForkV2Automix
import com.music.bitchord.playback.smart.automixv2.ForkV2Planner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Fork: Best Mix's action on both apps (the extension's spec/automix/best-mix.md, b89f347; its
 * `crossfade.js` bestMix / restoreOrder, b89f347). The sort itself is [ForkBestMix] (pure).
 *
 * - Rule 1: "Best Mix order" never runs on its own; "Restore order" puts the songs it moved back in
 *   their old order, songs added since after them, until the queue is replaced (none of them left).
 * - Rule 2: the playing song stays and starts the path; the up to 50 songs after it are sorted, not
 *   the Autoplay suggestions ([QueueTier.AUTOPLAY] entries are left where they are, after the queue).
 * - Rule 3: a song's summary from its saved analysis (each app's analyses folder through
 *   [AnalysisStore], read as Automix v2 reads it: evidence and Apple's overlay merged in), else from
 *   Apple's analysis alone ([ForkAppleAnalysisStore.lookup], no audio, no offset check; only while
 *   "Use Apple Music's analysis" is on), else none.
 * - Rule 6: neighbours with saved analyses planned by BitChord's port of the extension's planner
 *   (Automix v2, Auto, default settings, playhead 30 s, earliest 34.5 s, as the PC's Spotify bench).
 * - Rule 7: the queue's entries are moved, never fetched again, by each app's [Queue]; analyses are
 *   not waited for. Rule 8: the one-line [status].
 */
object ForkBestMixAction {

    /** Each app's queue (the phone's MediaController, the PC's `DesktopQueue`); called on the main thread. */
    interface Queue {
        /** Why the queue can't be changed now (a party's host holds it, no player); null: it can. */
        fun refusal(): String?

        /** The playing song and everything after it in queue order (Autoplay suggestions included; they are filtered here). */
        fun snapshot(): Pair<Song, List<Song>>?

        /**
         * Puts the songs after the playing one ([currentId]) in [ids]' order: each named entry moved to the front of the
         * upcoming part in turn, the rest after them as they were; the playing song keeps playing. The number moved.
         * Throws when another song is playing now.
         */
        fun reorder(currentId: String?, ids: List<String>): Int
    }

    @Volatile
    var queue: Queue? = null

    /** The folder each app keeps its analyses in (the same one Automix v2's evidence uses); set at install. */
    @Volatile
    var analysisHome: File? = null

    /** A saved analysis by id; defaults to [AnalysisStore] over [analysisHome]. */
    @Volatile
    var savedAnalysis: ((String) -> TrackAnalysis?)? = null

    private val store by lazy { AnalysisStore { analysisHome ?: File(".") } }

    var status by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var undo by mutableStateOf<Pair<String?, List<String>>?>(null)

    val canRun: Boolean get() = queue != null && !busy
    val canRestore: Boolean get() = queue != null && undo != null && !busy

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main) }

    fun run() {
        if (!canRun) return
        busy = true
        status = "Best Mix: sorting…"
        scope.launch {
            status = try {
                sort()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                "Best Mix: ${e.message ?: "failed"}"
            } finally {
                busy = false
            }
        }
    }

    fun restore() {
        if (!canRestore) return
        busy = true
        scope.launch {
            status = try {
                val q = queue ?: throw IllegalStateException("this app has no queue")
                q.refusal()?.let { throw IllegalStateException(it) }
                val u = undo ?: throw IllegalStateException("nothing to restore")
                val now = q.snapshot()?.second.orEmpty().map { it.videoId }.toSet()
                undo = null
                if (u.second.none { it in now }) "Best Mix: nothing to restore (the queue was replaced)"
                else {
                    q.reorder(null, u.second)
                    "Best Mix: the queue is back in its old order"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                "Best Mix: ${e.message ?: "failed"}"
            } finally {
                busy = false
            }
        }
    }

    private suspend fun sort(): String {
        val q = queue ?: return "Best Mix: this app has no queue"
        q.refusal()?.let { return "Best Mix: $it" }
        val (current, after) = q.snapshot() ?: return "Best Mix: nothing is playing"
        val upcoming = after.filter { it.queueTier != QueueTier.AUTOPLAY }
        val ids = upcoming.map { it.videoId }
        val songs = upcoming.take(ForkBestMix.MAX_SONGS)
        val result = withContext(Dispatchers.IO) {
            val analyses = HashMap<String, ForkV2Analysis>()
            val summaries = HashMap<String, ForkBestMix.Summary>()
            val all = (listOf(current) + songs).distinctBy { it.videoId }
            coroutineScope {
                // a few at a time: the Apple lookups go to the network
                all.chunked(6).forEach { chunk ->
                    chunk.map { s -> async { s to summaryOf(s) } }.awaitAll().forEach { (s, r) ->
                        r?.first?.let { analyses[s.videoId] = it }
                        r?.second?.let { summaries[s.videoId] = it }
                    }
                }
            }
            fun song(id: String) = ForkBestMix.Song(id, summaries[id], analyses.containsKey(id))
            val planPair = { from: String, to: String ->
                val a = analyses.getValue(from)
                val b = analyses.getValue(to)
                ForkBestMix.planned(
                    runCatching {
                        ForkV2Planner.planAuto(ForkV2Automix.settings(0), from, to, a, b, a.durationSec, PLAYHEAD_SEC, PLAYHEAD_SEC + ForkV2Automix.LATCH_LEAD_SEC, null, null)
                    }.getOrNull(),
                )
            }
            ForkBestMix.sortQueue(ids.map(::song), song(current.videoId), planPair)
        }
        result.refused?.let { return "Best Mix: $it" }
        val order = result.order!!.map { ids[it] }
        if (order == ids) return ForkBestMix.ALREADY_BEST
        // the queue may have moved on while the songs were read and planned
        if (q.snapshot()?.first?.videoId != current.videoId) return "Best Mix: the song changed meanwhile; press Best Mix order again"
        q.reorder(current.videoId, order)
        undo = current.videoId to ids
        return ForkBestMix.message(result)
    }

    /** Rule 3 for one song: (its analysis as v2 reads it, when saved; its summary), or null. */
    private fun summaryOf(s: Song): Pair<ForkV2Analysis?, ForkBestMix.Summary?>? {
        val id = s.videoId
        val t = runCatching { (savedAnalysis ?: store::load)(id) }.getOrNull()?.takeIf { it.isUsable && it.duration > 0 }
        if (t != null) {
            val a = ForkV2Automix.analysisOf(t, id, t.duration)
            if (a.durationSec > 0) return a to ForkBestMix.fromOurs(a)
        }
        if (!ForkAppleAnalysisStore.enabled.value) return null
        ForkAppleAnalysisStore.noteSong(s)
        val f = ForkAppleAnalysisStore.lookup(id) ?: return null
        if (!(f.durationSec > 0)) return null
        return null to ForkBestMix.fromApple(f.attrs, f.durationSec)
    }

    /** Rule 6: the planner's playhead (spotify-benchmark.md rule 5); earliest is it plus the app's own 4.5 s lead. */
    private const val PLAYHEAD_SEC = 30.0

    /** Rule 7's reorder on a plain list (both apps' queues use it): [current] at [index] stays, [ids] first after it. */
    fun reordered(songs: List<Song>, index: Int, ids: List<String>): List<Song> {
        val head = songs.take(index + 1)
        val pool = songs.drop(index + 1).toMutableList()
        val moved = ArrayList<Song>()
        for (id in ids) {
            val k = pool.indexOfFirst { it.videoId == id && it.queueTier != QueueTier.AUTOPLAY }
            if (k >= 0) moved.add(pool.removeAt(k))
        }
        return head + moved + pool
    }
}
