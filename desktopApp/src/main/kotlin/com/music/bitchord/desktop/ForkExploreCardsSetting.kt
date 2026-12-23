package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.music.bitchord.ui.screens.ForkExploreCards
import java.util.prefs.Preferences

/**
 * Fork: "Use old Explore cards", from BitChord Desktop Revived v1.10.1 (`DesktopAppearanceSettings
 * .useOldExploreCards`, shown in its Appearance settings): the v1.7 gradient cards with a tilted
 * sleeve in place of the duotone stripe cards, on the Explore page and the Search landing. The
 * drawing lives in sharedUi (`ForkExploreLook.kt`) and only applies under the PC look, so the
 * phone's Explore never changes. Saved in the fork switches' Preferences node; off until changed.
 */
internal object ForkExploreCardsSetting {
    internal const val KEY_OLD_CARDS = "use_old_explore_cards"

    const val TITLE = "Use old Explore cards"
    const val SUBTITLE = "Bring back the v1.7 gradient cards with angled cover art in Moods & moments and Genres"

    private val prefs = Preferences.userRoot().node("com/music/bitchord/navidrome_fork")

    /** Called at start, before Explore is drawn. */
    fun install() {
        ForkExploreCards.old.value = prefs.getBoolean(KEY_OLD_CARDS, false)
    }

    fun set(value: Boolean) {
        ForkExploreCards.old.value = value
        prefs.putBoolean(KEY_OLD_CARDS, value)
        runCatching { prefs.flush() }
    }
}

/** Appearance: the switch, where Revived puts it (after the window and sidebar rows). */
@Composable
internal fun ForkOldExploreCardsRow() {
    val old by ForkExploreCards.old.collectAsState()
    SettingsToggle(ForkExploreCardsSetting.TITLE, ForkExploreCardsSetting.SUBTITLE, old, ForkExploreCardsSetting::set)
}
