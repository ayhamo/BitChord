package com.music.bitchord.desktop

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.music.bitchord.desktop.forkicons.DesktopIcons

/*
 * Fork (restyle phase d): our Settings in Revived 1.10.0's layout. The rows are not moved or
 * rewritten: every section of DesktopSettingsScreen (DesktopApp.kt) is still drawn by
 * DesktopSettingsScreen itself, which the caller passes in as [sections] and which then shows only
 * the sections it is given. So a category's page is the same LazyColumn of the same SettingsGroup
 * items as before, filtered, and every row keeps its state, callbacks, search filter, "Fork" mark,
 * ForkDisabledWhen greying and dialogs (the source editor is still DesktopSettingsScreen's own).
 * [LocalForkRevivedSettings] makes SettingsGroup and the row primitives draw in Revived's look.
 *
 * Revived's pages and their order, with ours placed where they belong: Account & integrations
 * (Spotify, Last.fm, ListenBrainz, Discord), Listen Together, Navidrome first; then audio (sources,
 * quality, output); then the rest, About last as in Revived.
 */

/** The categories, in overview order, as the sections of DesktopSettingsScreen they show. */
private class ForkRevivedSettingsPage(
    val id: String,
    val title: () -> String,
    val icon: () -> androidx.compose.ui.graphics.vector.ImageVector,
    val group: Int,
    /** The sections shown; empty = only About and the licences footer. */
    val sections: Set<DesktopSettingsSection>,
    val subtitle: String? = null,
)

private val ForkRevivedSettingsPages = listOf(
    ForkRevivedSettingsPage(
        "account", { DesktopStrings["account_integrations", "Account & integrations"] }, { DesktopIcons.Settings.Account },
        group = 0, sections = setOf(DesktopSettingsSection.ACCOUNT),
        subtitle = "YouTube Music, Spotify, Discord, Last.fm and ListenBrainz",
    ),
    ForkRevivedSettingsPage(
        "listen_together", { DesktopStrings["listen_together", "Listen Together"] }, { DesktopIcons.Status.Groups },
        group = 0, sections = setOf(DesktopSettingsSection.LISTEN_TOGETHER),
        subtitle = "Share a code and play the same music, in time",
    ),
    ForkRevivedSettingsPage(
        "navidrome", { "Navidrome" }, { DesktopIcons.Navigation.Library },
        group = 0, sections = setOf(DesktopSettingsSection.NAVIDROME),
        subtitle = "Your own music server",
    ),
    ForkRevivedSettingsPage(
        "sources", { DesktopStrings["d_music_sources", "Music sources"] }, { DesktopIcons.Settings.Extension },
        group = 1, sections = setOf(DesktopSettingsSection.SOURCES),
        subtitle = "Where audio comes from and the order used",
    ),
    ForkRevivedSettingsPage(
        "audio_quality", { DesktopStrings["audio_quality", "Audio quality"] }, { DesktopIcons.Settings.Wifi },
        group = 1, sections = setOf(DesktopSettingsSection.AUDIO_QUALITY, DesktopSettingsSection.OUTPUT_PRECISION),
    ),
    ForkRevivedSettingsPage(
        "audio_output", { DesktopStrings["audio_output", "Audio output"] }, { DesktopIcons.Audio.Speaker },
        group = 1, sections = setOf(DesktopSettingsSection.AUDIO_OUTPUT),
    ),
    ForkRevivedSettingsPage(
        "downloads", { DesktopStrings["download_channel_name", "Downloads"] }, { DesktopIcons.Actions.Download },
        group = 2, sections = setOf(DesktopSettingsSection.DOWNLOADS),
    ),
    ForkRevivedSettingsPage(
        "playback", { DesktopStrings["playback", "Playback"] }, { DesktopIcons.Player.PlayCircle },
        group = 2, sections = setOf(DesktopSettingsSection.PLAYBACK, DesktopSettingsSection.DESKTOP_PLAYBACK),
        subtitle = "Crossfade, Automix, equalizer, autoplay and speed",
    ),
    ForkRevivedSettingsPage(
        "content_preferences", { DesktopStrings["content_preferences", "Content preferences"] }, { DesktopIcons.Player.MusicVideo },
        group = 2, sections = setOf(DesktopSettingsSection.CONTENT_PREFERENCES),
    ),
    ForkRevivedSettingsPage(
        "appearance", { DesktopStrings["appearance", "Appearance"] }, { DesktopIcons.Settings.Appearance },
        group = 2, sections = setOf(DesktopSettingsSection.APPEARANCE),
        subtitle = "Theme, window, player and canvas",
    ),
    ForkRevivedSettingsPage(
        "lyrics", { DesktopStrings["open_lyrics", "Lyrics"] }, { DesktopIcons.Player.Lyrics },
        group = 2, sections = setOf(DesktopSettingsSection.LYRICS),
    ),
    ForkRevivedSettingsPage(
        "local_music", { DesktopStrings["local_music", "Local music"] }, { DesktopIcons.Status.LibraryMusic },
        group = 2, sections = setOf(DesktopSettingsSection.LOCAL_MUSIC),
    ),
    ForkRevivedSettingsPage(
        "storage", { DesktopStrings["storage", "Storage"] }, { DesktopIcons.Settings.Storage },
        group = 2, sections = setOf(DesktopSettingsSection.STORAGE),
        subtitle = "Cache, and backup of your data",
    ),
    ForkRevivedSettingsPage(
        "miscellaneous", { DesktopStrings["miscellaneous", "Miscellaneous"] }, { DesktopIcons.Settings.Miscellaneous },
        group = 2, sections = setOf(DesktopSettingsSection.MISCELLANEOUS),
    ),
    ForkRevivedSettingsPage(
        "language", { DesktopStrings["language", "Language"] }, { DesktopIcons.Settings.Language },
        group = 2, sections = setOf(DesktopSettingsSection.LANGUAGE),
    ),
    ForkRevivedSettingsPage(
        "advanced", { DesktopStrings["advanced_options", "Advanced options"] }, { DesktopIcons.Settings.Tune },
        group = 2, sections = setOf(DesktopSettingsSection.ADVANCED),
    ),
    ForkRevivedSettingsPage(
        "about", { DesktopStrings["d_about_bitchord", "About BitChord"] }, { DesktopIcons.Status.Info },
        group = 2, sections = emptySet(),
    ),
)

/**
 * Settings in Revived's layout. [sections] draws our existing settings list limited to the given
 * sections (null = all of them plus About, for search results; empty = About only) into the given
 * list state. [listState] is Settings' existing list state, used for the search results.
 */
@Composable
internal fun ForkSettingsScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    listState: LazyListState,
    state: ForkRevivedSettingsState,
    sections: @Composable (only: Set<DesktopSettingsSection>?, listState: LazyListState) -> Unit,
) {
    // Every section must belong to a category, or a row would be reachable only by search.
    val unplaced = remember {
        DesktopSettingsSection.entries.toSet() - ForkRevivedSettingsPages.flatMap { it.sections }.toSet()
    }
    val categories = ForkRevivedSettingsPages.map { page ->
        ForkSettingsCategory(
            id = page.id,
            title = page.title(),
            icon = page.icon(),
            subtitle = page.subtitle,
            group = page.group,
            content = { sections(page.sections, state.listFor(page.id)) },
        )
    } + if (unplaced.isEmpty()) emptyList() else listOf(
        // A section added upstream after this mapping was written still shows, until it gets a home.
        ForkSettingsCategory(
            id = "more",
            title = DesktopStrings["more", "More"],
            icon = DesktopIcons.Settings.General,
            group = 2,
            content = { sections(unplaced, state.listFor("more")) },
        ),
    )
    CompositionLocalProvider(LocalForkRevivedSettings provides true) {
        ForkSettingsNavigation(
            categories = categories,
            query = query,
            onQueryChange = onQueryChange,
            state = state,
            searchResults = { sections(null, listState) },
        )
    }
}
