package com.music.bitchord.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import bitchord.desktopapp.generated.resources.Res
import bitchord.desktopapp.generated.resources.app_icon
import bitchord.desktopapp.generated.resources.app_icon_light
import bitchord.desktopapp.generated.resources.logo
import java.util.prefs.Preferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * Fork: Revived v1.10.1's app icon picker (`DesktopAppIcon.kt`, `DesktopAppIconPicker.kt`):
 * the window's and the tray's icon, chosen in Settings > Appearance and applied at once.
 *
 * Revived offers its two new icons, Dark (the default) and Light. Ours keeps a third, [CLASSIC],
 * the `logo.svg` the PC has always shown, as the default: an existing install keeps the icon it
 * had until the owner picks another. The picture of the `.exe` itself, and of shortcuts pinned
 * to it, comes from `packaging/icons/AppIcon.ico` and does not follow this (Revived says the same
 * under its picker).
 *
 * Each icon has a raster for the window ([resource]; Compose's window icon is a painter) and an
 * SVG for the tray ([svgPath]), which [DesktopStatusNotifier] renders to the tray's own sizes.
 * Saved in the fork switches' node, as [ForkWidePlayerSettings] is.
 */
internal enum class ForkAppIcon(val resource: DrawableResource, val svgPath: String, val label: String) {
    CLASSIC(Res.drawable.logo, "drawable/logo.svg", "Classic"),
    DARK(Res.drawable.app_icon, "drawable/app_icon_dark.svg", "Dark"),
    LIGHT(Res.drawable.app_icon_light, "drawable/app_icon_light_source.svg", "Light"),
}

internal object ForkAppIconSettings {

    internal const val KEY = "app_icon"

    const val TITLE = "App icon"
    const val SUBTITLE = "The window's and the tray's icon. Shortcuts to BitChord.exe keep the icon they were made with."

    private val prefs: Preferences by lazy { Preferences.userRoot().node("com/music/bitchord/navidrome_fork") }

    private val _selected = MutableStateFlow(runCatching { read(prefs) }.getOrDefault(ForkAppIcon.CLASSIC))
    val selected: StateFlow<ForkAppIcon> = _selected.asStateFlow()

    fun select(icon: ForkAppIcon) {
        if (_selected.value == icon) return
        _selected.value = icon
        runCatching {
            prefs.put(KEY, icon.name)
            prefs.flush()
        }
    }

    /** A missing or unknown value (an icon a later build removed) is [ForkAppIcon.CLASSIC]. */
    internal fun read(preferences: Preferences): ForkAppIcon =
        ForkAppIcon.entries.firstOrNull { it.name == preferences.get(KEY, null) } ?: ForkAppIcon.CLASSIC

    /** The window icon, for `Window(icon = painterResource(...))`. */
    @Composable
    fun windowIcon(): DrawableResource {
        val icon by selected.collectAsState()
        return icon.resource
    }
}

/** Appearance > App icon: Revived's row of icon tiles, the chosen one outlined in the accent. */
@Composable
internal fun ForkAppIconRow() {
    val words = ForkAppIcon.entries.joinToString(" ") { it.label } + " window tray launcher"
    if (!settingsRowVisible(ForkAppIconSettings.TITLE, "${ForkAppIconSettings.SUBTITLE} $words")) return
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        ForkSettingsTitle(ForkAppIconSettings.TITLE, fork = true)
        Text(ForkAppIconSettings.SUBTITLE, color = DesktopSecondary, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        ForkAppIconPicker()
    }
}

/** Revived's `DesktopAppIconPicker`, over our palette tokens. */
@Composable
internal fun ForkAppIconPicker() {
    val selected by ForkAppIconSettings.selected.collectAsState()
    val palette = ForkTheme.palette
    Row(
        Modifier.fillMaxWidth().selectableGroup().padding(top = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ForkAppIcon.entries.forEach { icon ->
            val chosen = selected == icon
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier
                    .testTag("app-icon-${icon.name.lowercase()}")
                    .clip(shape)
                    .background(if (chosen) palette.subtleFill else palette.surface)
                    .border(1.dp, if (chosen) DesktopAccent else palette.divider, shape)
                    .selectable(chosen, role = Role.RadioButton) { ForkAppIconSettings.select(icon) }
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Image(painterResource(icon.resource), null, Modifier.size(64.dp))
                Text(icon.label, color = palette.foreground, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
