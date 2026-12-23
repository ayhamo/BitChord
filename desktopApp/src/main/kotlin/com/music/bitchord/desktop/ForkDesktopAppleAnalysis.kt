package com.music.bitchord.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.smart.automixv2.ForkAppleAnalysisStore
import com.music.bitchord.ui.player.ForkBestMixAction

/**
 * Fork: the PC's wiring of Apple Music's analysis (spec/automix/apple-analysis.md) and Best Mix
 * (spec/automix/best-mix.md); the rules are shared (`ForkAppleAnalysis`, `ForkBestMix`, `ForkBestMixAction`).
 * - [install]: the store beside the analyses, Apple's catalog reads through [DesktopAppleMusicCanvas.forkAmpGet]
 *   (the canvas client's web player token, its 401 re-scrape included), Best Mix's analyses folder (the
 *   analyser's own namespace). Called from [ForkDesktopAutomixStyle]'s install with the evidence store.
 * - [attachQueue]: Best Mix's queue over `DesktopApp`'s `liveQueue` (the same rows moved, rule 7).
 * - [ForkAppleBestMixSetting]: "Use Apple Music's analysis" (rule 1, on by default) and the Best Mix chips, in
 *   Settings > Playback under the mix files.
 */
internal object ForkDesktopAppleAnalysis {

    fun install() {
        runCatching { ForkAppleAnalysisStore.install(DesktopAnalysisRuntime.analysisHome()) }
        ForkAppleAnalysisStore.ampGet = DesktopAppleMusicCanvas::forkAmpGet
        runCatching { ForkBestMixAction.analysisHome = DesktopAnalysisRuntime.analysisHome().resolve(DesktopTrackAnalyzer.STORE_NAMESPACE) }
    }

    /**
     * [queue]: the live queue's songs and the playing index; [replace]: the same songs in a new order with the
     * playing one at the same index (the caller saves it and tells the party sync, as "Play these mixes" does).
     */
    fun attachQueue(queue: () -> DesktopQueue, replace: (DesktopQueue) -> Unit) {
        ForkBestMixAction.queue = object : ForkBestMixAction.Queue {
            override fun refusal(): String? =
                if (DesktopListenTogether.state.value.controlsLocked) "the party's host holds the queue" else null

            // best-mix.md rule 1 (audit 2026-11-28): the engine mid-mix, as the queue chips wait for it
            override fun mixPlaying(): Boolean = ForkQueueChipsDesktop.blending?.invoke() == true

            override fun snapshot(): Pair<Song, List<Song>>? {
                val q = queue()
                val now = q.current ?: return null
                return now to q.upcoming
            }

            override fun reorder(currentId: String?, ids: List<String>): Int {
                val q = queue()
                if (currentId != null && q.current?.videoId != currentId) throw IllegalStateException("another song is playing now")
                val songs = ForkBestMixAction.reordered(q.songs, q.index, ids)
                if (songs != q.songs) replace(q.copy(songs = songs))
                return ids.size
            }
        }
    }
}

@Composable
internal fun ForkAppleBestMixSetting() {
    val apple by ForkAppleAnalysisStore.enabled.collectAsState()
    SettingsToggle(ForkAppleAnalysisStore.SETTING_TITLE, ForkAppleAnalysisStore.SETTING_SUBTITLE, apple, ForkAppleAnalysisStore::setEnabled)
    val title = "Best Mix"
    val subtitle = "Reorder the up to 50 songs after the playing one for the best transitions"
    if (settingsRowVisible(title, subtitle)) Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        ForkSettingsTitle(title, fontWeight = FontWeight.Medium, fork = true)
        Text(subtitle, color = DesktopSecondary, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                colors = desktopChipColors(),
                selected = false,
                enabled = ForkBestMixAction.canRun,
                onClick = { ForkBestMixAction.run() },
                label = { Text("Best Mix order") },
            )
            FilterChip(
                colors = desktopChipColors(),
                selected = false,
                enabled = ForkBestMixAction.canRestore,
                onClick = { ForkBestMixAction.restore() },
                label = { Text("Restore order") },
            )
        }
        ForkBestMixAction.status?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = DesktopSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}
