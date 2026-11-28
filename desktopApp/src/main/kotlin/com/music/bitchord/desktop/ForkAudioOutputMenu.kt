package com.music.bitchord.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.icons.BitChordIcons

/**
 * Audio output as Revived 1.10.0 draws it (`DesktopAudioOutputMenu`): a glass menu on the window's
 * portal, hung off the press on the player bar's output button, rather than a dialog card in the
 * middle of the window (fork, restyle phase b).
 *
 * Called first thing in [DesktopAudioOutputDialog]; returns false, drawing nothing, on a page of
 * Settings (where it stays a page) or without a portal, and the dialog draws as before. Same
 * choices and same behaviour: a pick takes effect at once and closes it. Revived's cast row, volume
 * row and pipeline link are not ported (our bar has its own volume and pipeline entry points).
 */
@Composable
internal fun forkAudioOutputMenu(onDismiss: () -> Unit): Boolean {
    if (LocalDesktopPanelIsPage.current || LocalForkMenuPortal.current == null) return false
    val selected by DesktopAudioDevices.selected.collectAsState()
    val changes by DesktopAudioDevices.changes.collectAsState()
    val devices = remember(changes) { DesktopAudioDevices.available() }
    return forkMenuOnPortal(onDismiss = onDismiss, maxHeight = 390.dp) {
        Text(
            DesktopStrings["audio_output", "Audio output"],
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = DesktopForeground,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 7.dp),
        )
        ForkAudioOutputRow(
            name = DesktopStrings["d_system_default", "System default"],
            description = "",
            icon = DesktopIcons.Audio.Speaker,
            chosen = selected == DesktopAudioDevices.SYSTEM_DEFAULT,
        ) {
            DesktopAudioDevices.select(DesktopAudioDevices.SYSTEM_DEFAULT)
            onDismiss()
        }
        devices.forEach { device ->
            key(device.id) {
                ForkAudioOutputRow(
                    name = device.name,
                    description = device.description,
                    icon = forkAudioOutputIcon(device.name),
                    chosen = selected == device.id,
                ) {
                    DesktopAudioDevices.select(device.id)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun ForkAudioOutputRow(
    name: String,
    description: String,
    icon: ImageVector,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val reduceAnimation by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val fill by animateColorAsState(
        targetValue = when {
            hovered && chosen -> DesktopForeground.copy(alpha = 0.15f)
            hovered -> DesktopForeground.copy(alpha = 0.09f)
            chosen -> DesktopForeground.copy(alpha = 0.085f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = if (reduceAnimation) 0 else 170),
        label = "fork-audio-output-hover",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(fill)
            .hoverable(interaction)
            .semantics { selected = chosen }
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .heightIn(min = 46.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(DesktopForeground.copy(alpha = if (chosen) 0.15f else 0.075f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = DesktopForeground.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = DesktopForeground,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (description.isNotBlank()) {
                Text(
                    description,
                    color = DesktopSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (chosen) {
            Spacer(Modifier.width(8.dp))
            Icon(BitChordIcons.Check, null, tint = DesktopForeground, modifier = Modifier.size(18.dp))
        }
    }
}

/** Revived's guess from the device name; we have no TV glyph, so HDMI/display get the speaker. */
private fun forkAudioOutputIcon(name: String): ImageVector {
    val n = name.lowercase()
    return when {
        "bluetooth" in n || "buds" in n || "airpods" in n -> DesktopIcons.Audio.Bluetooth
        "headphone" in n || "headset" in n || "earpods" in n -> DesktopIcons.Audio.Headphones
        "usb" in n || "dac" in n -> DesktopIcons.Audio.Usb
        else -> DesktopIcons.Audio.Speaker
    }
}
