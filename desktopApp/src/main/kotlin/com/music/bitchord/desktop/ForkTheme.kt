package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The desktop's colour tokens, ported from BitChord Desktop Revived 1.10.0's `DesktopTheme.kt`
 * (fork, restyle phase a). Dark only: Revived's light palette and System/Light/Dark mode are out of
 * scope here, since our window is drawn over real DWM Mica and every page assumes white ink.
 *
 * Our colour names (`DesktopBackground`, `DesktopCardFill` …, in DesktopApp.kt and DesktopSurfaces.kt)
 * were constants; they are now getters over [palette], which sits in snapshot state, so a change of
 * "Pitch black" recolours every read without touching the call sites. The default palette carries
 * the values those constants had, except where Revived's tokens differ (the narrow layout's
 * floating bars are opaque `0xFF222224` in Revived; ours were `0xB324242A`).
 *
 * `DesktopAccent` is not a token here: it stays [ForkAccent]'s choice. Revived's rose [DesktopThemePalette.navAccent]
 * is the sidebar's selected indicator only.
 */
internal object ForkTheme {
    private const val KEY_PITCH_BLACK = "fork_pitch_black"
    private const val KEY_SIDEBAR_COLLAPSED = "fork_sidebar_collapsed"

    private val persistence = DesktopPersistence()

    private val _pitchBlack = MutableStateFlow(persistence.boolean(KEY_PITCH_BLACK, false))

    /** Appearance > Pitch black: true black behind the pages (Revived's PITCH_BLACK_PALETTE). */
    val pitchBlack: StateFlow<Boolean> = _pitchBlack

    /** What every token getter resolves to. */
    var palette: DesktopThemePalette by mutableStateOf(paletteFor(_pitchBlack.value))
        private set

    fun setPitchBlack(enabled: Boolean) {
        persistence.saveBoolean(KEY_PITCH_BLACK, enabled)
        _pitchBlack.value = enabled
        palette = paletteFor(enabled)
    }

    private val _sidebarCollapsed = MutableStateFlow(persistence.boolean(KEY_SIDEBAR_COLLAPSED, false))

    /** The sidebar drawn as Revived's 72 dp icon rail rather than 220 dp with labels. */
    val sidebarCollapsed: StateFlow<Boolean> = _sidebarCollapsed

    fun setSidebarCollapsed(collapsed: Boolean) {
        persistence.saveBoolean(KEY_SIDEBAR_COLLAPSED, collapsed)
        _sidebarCollapsed.value = collapsed
    }

    fun toggleSidebar() = setSidebarCollapsed(!_sidebarCollapsed.value)

    private fun paletteFor(pitchBlack: Boolean) = if (pitchBlack) PITCH_BLACK_PALETTE else DARK_PALETTE
}

/** Semantic desktop tokens, as Revived's; artwork overlays may deliberately keep white-on-black. */
internal data class DesktopThemePalette(
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val glass: Color,
    val glassStrong: Color,
    val barGlass: Color,
    val barEdge: Color,
    val accent: Color,
    val onAccent: Color,
    val foreground: Color,
    val secondary: Color,
    val divider: Color,
    val destructive: Color,
    val cardFill: Color,
    val cardInsetFill: Color,
    val cardEdge: Color,
    val rowHover: Color,
    val scrim: Color,
    val searchSurface: Color,
    val topPlayerSurface: Color,
    val floatingPlayerSurface: Color,
    val subtleFill: Color,
    val stripedRow: Color,
    val navAccent: Color,
    val navSelectedSurface: Color,
    val sidebarSurface: Color,
    val chromeSurface: Color,
    val lyricsSurface: Color,
    val replaySurface: Color,
)

internal val DARK_PALETTE = DesktopThemePalette(
    background = Color(0xFF202020),
    surface = Color(0xFF0D0D0F),
    surfaceRaised = Color(0xFF1C1C1E),
    glass = Color(0x661C1C1E),
    glassStrong = Color(0xCC0D0D0F),
    barGlass = Color(0xFF222224),
    barEdge = Color(0x1AFFFFFF),
    accent = Color.White,
    onAccent = Color.Black,
    foreground = Color.White,
    secondary = Color(0xFF8E8E93),
    divider = Color(0xFF2C2C2E),
    destructive = Color(0xFFFF453A),
    cardFill = Color(0xFA1A1A1D),
    cardInsetFill = Color(0x14FFFFFF),
    cardEdge = Color(0x1FFFFFFF),
    rowHover = Color(0x1AFFFFFF),
    scrim = Color(0x8C000000),
    searchSurface = Color(0xFF27272B),
    topPlayerSurface = Color(0xFF323236),
    floatingPlayerSurface = Color(0xFF202124),
    subtleFill = Color(0x14FFFFFF),
    stripedRow = Color(0x0AFFFFFF),
    navAccent = Color(0xFFFA586A),
    navSelectedSurface = Color(0xFF2D2D2D),
    sidebarSurface = Color(0xFF0D0D0F),
    chromeSurface = Color(0xFF0D0D0F),
    lyricsSurface = Color(0xFF202020),
    replaySurface = Color(0xFF202020),
)

/** Opt-in true black across both main content and navigation, without swapping their colors. */
internal val PITCH_BLACK_PALETTE = DARK_PALETTE.copy(
    background = Color.Black,
    surface = Color.Black,
    sidebarSurface = Color.Black,
    chromeSurface = Color.Black,
)

/** Revived's ink token; ours had only literal `Color.White` reads. */
internal val DesktopForeground: Color get() = ForkTheme.palette.foreground

/** Appearance, after Accent colour. */
@Composable
internal fun ForkPitchBlackRow() {
    val pitchBlack by ForkTheme.pitchBlack.collectAsState()
    SettingsToggle(
        DesktopStrings["fork_pitch_black", "Pitch black"],
        DesktopStrings["fork_pitch_black_subtitle", "True black behind the pages, for OLED screens"],
        pitchBlack,
        ForkTheme::setPitchBlack,
    )
}

/** Appearance: Revived's icon-rail sidebar, also toggled by the chevron and logo in the sidebar. */
@Composable
internal fun ForkSidebarCollapsedRow() {
    val collapsed by ForkTheme.sidebarCollapsed.collectAsState()
    SettingsToggle(
        DesktopStrings["fork_sidebar_collapsed", "Compact sidebar"],
        DesktopStrings["fork_sidebar_collapsed_subtitle", "Shows the sidebar as a narrow column of icons"],
        collapsed,
        ForkTheme::setSidebarCollapsed,
    )
}
