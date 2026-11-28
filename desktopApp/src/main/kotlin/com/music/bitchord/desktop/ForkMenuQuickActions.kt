package com.music.bitchord.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.navidrome.NavidromeRadio
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.icons.BitChordIcons

/**
 * Fork: the song menu's Like / Dislike / Share as one row of three tiles, Desktop Revived v1.10.1's
 * quick actions (`DesktopSongMenuUi.kt` `DesktopMenuQuickAction`, "Mobile's three horizontal
 * actions"), in place of the menu's separate Like, Dislike and Share rows.
 *
 * The tiles call the very callbacks those rows did: `onToggleLike` / `onToggleDislike` reach
 * DesktopApp's `toggleLike` / `toggleDislike`, so `rate()`, and a Navidrome song's heart is still
 * its star on the server. Rating keeps the menu open (the tile lights up, as the rows did); Share
 * closes it.
 *
 * Who gets which tile: Like and Dislike while signed in to YouTube on a song with a YouTube
 * identity, as upstream's rows; a Navidrome song (which upstream's rows skipped, since its stream
 * URL makes it look like a local file) gets Like alone, since its star has no "dislike". Share
 * only on a YouTube song, as upstream's Share row. A station gets nothing.
 */
internal object ForkMenuQuickActionsRules {

    data class Tiles(val like: Boolean, val dislike: Boolean, val share: Boolean) {
        val any: Boolean get() = like || dislike || share
    }

    fun tiles(signedIn: Boolean, offline: Boolean, navidrome: Boolean, station: Boolean): Tiles = when {
        station -> Tiles(like = false, dislike = false, share = false)
        navidrome -> Tiles(like = true, dislike = false, share = false)
        else -> Tiles(like = signedIn && !offline, dislike = signedIn && !offline, share = !offline)
    }
}

/**
 * The row and the divider under it; true when it drew, and then the caller leaves out its own
 * Like, Dislike and Share rows.
 */
@Composable
internal fun ForkMenuQuickActions(
    song: Song,
    signedIn: Boolean,
    liked: Boolean,
    disliked: Boolean,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onShare: () -> Unit,
): Boolean {
    val tiles = ForkMenuQuickActionsRules.tiles(
        signedIn = signedIn,
        offline = song.localUri != null,
        navidrome = ForkNavidrome.owns(song),
        station = NavidromeRadio.isRadio(song.videoId),
    )
    if (!tiles.any) return false
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (tiles.like) {
            ForkMenuQuickTile(
                if (liked) BitChordIcons.HeartFilled else BitChordIcons.Heart,
                DesktopStrings["like", "Like"], liked, Modifier.weight(1f), onToggleLike,
            )
        }
        if (tiles.dislike) {
            ForkMenuQuickTile(
                if (disliked) DesktopIcons.Player.DislikeFilled else DesktopIcons.Player.Dislike,
                DesktopStrings["dislike", "Dislike"], disliked, Modifier.weight(1f), onToggleDislike,
            )
        }
        if (tiles.share) {
            ForkMenuQuickTile(DesktopIcons.Actions.Share, DesktopStrings["share", "Share"], false, Modifier.weight(1f), onShare)
        }
    }
    DesktopMenuDivider()
    return true
}

/**
 * One tile, Revived's `DesktopMenuQuickAction`: icon over label, 52 dp tall, 10 dp corners, a
 * 9 % foreground fill faded in over 170 ms on hover (none with Reduce animation). The icon takes
 * the accent while the rating is set, as the menu's rows tinted it.
 */
@Composable
private fun ForkMenuQuickTile(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val reduceAnimation by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val hoverFill by animateColorAsState(
        targetValue = if (hovered) DesktopForeground.copy(alpha = 0.09f) else Color.Transparent,
        animationSpec = tween(durationMillis = if (reduceAnimation) 0 else 170),
        label = "forkMenuQuickTileHover",
    )
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(hoverFill)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, label, tint = if (selected) DesktopAccent else DesktopForeground, modifier = Modifier.size(22.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = DesktopForeground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
