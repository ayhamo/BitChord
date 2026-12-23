package com.music.bitchord.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/*
 * Fork (restyle phase d): Revived 1.10.0's settings navigation (DesktopSettingsNavigation.kt and the
 * MAIN branch of DesktopSettingsScreen.kt, GPL-3.0). Revived has no side list of categories: Settings
 * opens on an overview, a large title over a pill search field and the categories as icon rows on
 * a few inset cards; a row opens that category as its own page (title with a back arrow), and
 * typing in the search field swaps the overview for every matching row across all categories.
 * Revived declares its categories in an enum; here the caller passes them, so the fork's extra
 * groups (Navidrome, Lyrics, Advanced, About …) are categories like any other.
 */

/**
 * One entry of the overview and the page it opens. [group] splits the overview into cards (Revived
 * draws three: accounts, audio, everything else). [ownsScroll] is true when [content] scrolls itself
 * (a LazyColumn, as our embedded settings list does); otherwise the page scrolls it.
 */
@Stable
internal class ForkSettingsCategory(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val content: @Composable () -> Unit,
    val subtitle: String? = null,
    val group: Int = 0,
    val ownsScroll: Boolean = true,
)

/**
 * Which category is open and each page's scroll. Hoist it where Settings' own list state lives
 * (keyed the same way), so the open category and its position survive a trip to a sub-page
 * (Equalizer, Lyrics sources …) that replaces the settings page and back.
 */
@Stable
internal class ForkRevivedSettingsState {
    var openCategory: String? by mutableStateOf(null)
    val overview = LazyListState()
    private val pages = mutableMapOf<String, LazyListState>()
    fun listFor(id: String): LazyListState = pages.getOrPut(id) { LazyListState() }
}

/**
 * Revived's settings layout over [categories]. While [query] is not blank the page shows
 * [searchResults] (every category's matching rows, drawn by the caller) under the search field.
 */
@Composable
internal fun ForkSettingsNavigation(
    categories: List<ForkSettingsCategory>,
    query: String,
    onQueryChange: (String) -> Unit,
    state: ForkRevivedSettingsState,
    searchResults: @Composable () -> Unit,
    title: String = DesktopStrings["settings", "Settings"],
) {
    val searching = query.isNotBlank()
    val open = categories.firstOrNull { it.id == state.openCategory }.takeIf { !searching }
    DesktopSettingsPageFrame {
        key(open?.id ?: if (searching) "\u0000search" else "\u0000overview") {
            ForkRevivedSettingsPageTransition(Modifier.weight(1f)) {
                Column(Modifier.fillMaxSize()) {
                    if (open != null) {
                        ForkRevivedSettingsPageTitle(open.title, onBack = { state.openCategory = null })
                        CompositionLocalProvider(
                            LocalForkRevivedPageTitle provides open.title,
                            LocalForkRevivedSettingsBack provides { state.openCategory = null },
                        ) {
                            Box(
                                Modifier.weight(1f).fillMaxWidth()
                                    .then(if (open.ownsScroll) Modifier else Modifier.verticalScroll(rememberScrollState())),
                            ) { open.content() }
                        }
                    } else {
                        ForkRevivedSettingsPageTitle(title, onBack = null)
                        DesktopSearchField(
                            query = query,
                            onQueryChange = onQueryChange,
                            onSearch = {},
                            placeholder = DesktopStrings["settings_search_hint", "Search settings"],
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            if (searching) searchResults()
                            else ForkRevivedSettingsOverview(categories, state)
                        }
                    }
                }
            }
        }
    }
}

/** Revived's `DesktopSettingsOverview`: the categories as icon rows, one card per [ForkSettingsCategory.group]. */
@Composable
private fun ForkRevivedSettingsOverview(categories: List<ForkSettingsCategory>, state: ForkRevivedSettingsState) {
    val groups = remember(categories) { categories.groupBy { it.group }.toSortedMap().values.toList() }
    LazyColumn(
        state = state.overview,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        groups.forEachIndexed { groupIndex, group ->
            item(key = "group$groupIndex") {
                ForkRevivedSettingsSection {
                    group.forEachIndexed { index, category ->
                        if (index > 0) ForkRevivedSettingsDivider(insetForIcon = true)
                        ForkRevivedSettingsNavRow(
                            category.title,
                            subtitle = category.subtitle,
                            icon = category.icon,
                            onClick = { state.openCategory = category.id },
                        )
                    }
                }
            }
        }
    }
}

/** Revived's `DesktopSettingsPageTransition`: a page fades in over 140 ms unless motion is reduced. */
@Composable
private fun ForkRevivedSettingsPageTransition(modifier: Modifier, content: @Composable () -> Unit) {
    val reduceMotion by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val opacity = remember { Animatable(if (reduceMotion) 1f else 0.86f) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) opacity.snapTo(1f) else opacity.animateTo(1f, tween(140))
    }
    Box(modifier.fillMaxWidth().graphicsLayer { alpha = opacity.value }) { content() }
}
