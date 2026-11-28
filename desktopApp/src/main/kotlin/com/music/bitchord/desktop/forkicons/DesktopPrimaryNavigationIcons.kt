/**
 * Fork: Revived v1.10.0's icon set (desktopApp/src/main/kotlin/com/music/bitchord/desktop/DesktopPrimaryNavigationIcons.kt), copied for the Revived look (Option D).
 */
package com.music.bitchord.desktop.forkicons

import androidx.compose.ui.graphics.vector.ImageVector
import com.music.bitchord.ui.icons.BitChordIcons

/**
 * One mapping for desktop's sidebar and compact navigation, using the exact vectors drawn by
 * BitChord mobile's bottom tabs. "New" is the desktop name for the mobile Explore destination.
 *
 * Keep legacy BitChordIcons.Search/Library for non-tab UI; these tab glyphs are intentionally
 * the filled/cupertino variants, not the older stroked icons.
 */
internal object DesktopPrimaryNavigationIcons {
    val Home: ImageVector get() = BitChordIcons.Home
    val New: ImageVector get() = BitChordIcons.TabExplore
    val Search: ImageVector get() = BitChordIcons.TabSearch
    val Radio: ImageVector get() = BitChordIcons.TabRadio
    val Library: ImageVector get() = BitChordIcons.TabLibrary
}
