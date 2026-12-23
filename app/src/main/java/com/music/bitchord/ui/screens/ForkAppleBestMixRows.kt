package com.music.bitchord.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.ForkSettingsBadge
import com.music.bitchord.playback.smart.automixv2.ForkAppleAnalysisStore
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.player.ForkBestMixAction

/**
 * Fork: the phone's rows for Apple Music's analysis (apple-analysis.md rule 1: "Use Apple Music's analysis",
 * under Automix, on by default) and Best Mix (best-mix.md rules 1 and 8: "Best Mix order", "Restore order" and
 * the one-line answer), in the Automix screen beside the mix files ([forkAutomixStyleRow]).
 */
@Composable
internal fun ForkAppleAnalysisRow() {
    val on by ForkAppleAnalysisStore.enabled.collectAsStateWithLifecycle()
    SettingsRow(
        icon = SfIcons.AutoAwesome,
        title = ForkAppleAnalysisStore.SETTING_TITLE,
        subtitle = ForkAppleAnalysisStore.SETTING_SUBTITLE,
        badge = ForkSettingsBadge.TEXT,
        trailing = { com.music.bitchord.ui.components.IosSwitch(checked = on, onCheckedChange = ForkAppleAnalysisStore::setEnabled) },
        onClick = { ForkAppleAnalysisStore.setEnabled(!on) },
    )
}

@Composable
internal fun ForkBestMixRow() {
    SettingsRow(
        icon = SfIcons.Tune,
        title = "Best Mix order",
        subtitle = ForkBestMixAction.status ?: "Reorder the up to 50 songs after the playing one for the best transitions",
        badge = ForkSettingsBadge.TEXT,
        enabled = ForkBestMixAction.canRun,
        onClick = { ForkBestMixAction.run() },
    )
    SettingsRow(
        icon = SfIcons.Tune,
        title = "Restore order",
        subtitle = "Put the songs Best Mix moved back in their old order",
        badge = ForkSettingsBadge.TEXT,
        enabled = ForkBestMixAction.canRestore,
        onClick = { ForkBestMixAction.restore() },
    )
}
