package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.desktop.forkicons.DesktopIcons
import java.util.prefs.Preferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Fork: where the capsule player sits, ported from BitChord Desktop Revived v1.10.1.
 *
 * Revived floats its player at the foot of the content column (`DesktopBottomChrome` →
 * `DesktopMiniPlayer`, DesktopApp.kt :6479) and has no top bar; Appearance > "Enable old top music
 * player style" (`DesktopAppearanceSettings.enableOldTopMusicPlayerStyle`, DesktopSettingsScreen.kt
 * :616-627) brings the top player back. Ours is the same switch over our own two layouts: off (the
 * default, as in Revived) the capsule floats at the bottom; on, the 64 dp strip of phase (e) with
 * the capsule, Back and the account button returns as it was.
 *
 * With the bottom player there is no strip, so what lived in it moves: the account button to the
 * foot of the sidebar ([ForkSidebarAccountRow]), Back to a slim title strip over the page
 * ([ForkTitleStrip], which is also the window's drag area beside the sidebar's caption, the role of
 * Revived's integrated title-bar spacer). Saved in the fork switches' Preferences node.
 */
internal object ForkPlayerPlacement {
    private const val KEY_OLD_TOP = "enable_old_top_music_player_style"

    const val TITLE = "Enable old top music player style"
    const val SUBTITLE = "Use the original desktop top player instead of the new floating bottom player"

    /** Revived's 132 dp: the 58 dp capsule, its 20 dp foot margin and room to scroll clear of it. */
    val PAGE_BOTTOM_WITH_DOCK: Dp = 132.dp

    /** What a page had under the top strip. */
    val PAGE_BOTTOM_WITH_TOP_PLAYER: Dp = 16.dp

    /** Revived's floating capsule is 58 dp; the top strip's is 52 dp to fit its 64 dp. */
    val DOCK_HEIGHT: Dp = 58.dp

    /** As tall as the sidebar's caption (SIDEBAR_CAPTION_HEIGHT), so the two drag areas line up. */
    val TITLE_STRIP_HEIGHT: Dp = 34.dp

    private val prefs = Preferences.userRoot().node("com/music/bitchord/navidrome_fork")

    private val _oldTop = MutableStateFlow(prefs.getBoolean(KEY_OLD_TOP, false))

    /** On: the top strip of phase (e). Off (default): the floating bottom capsule. */
    val oldTop: StateFlow<Boolean> = _oldTop

    fun setOldTop(enabled: Boolean) {
        _oldTop.value = enabled
        prefs.putBoolean(KEY_OLD_TOP, enabled)
        runCatching { prefs.flush() }
    }

    /**
     * The narrow window's phone tab bar and mini player (`DesktopBottomChrome`'s compact branch):
     * never drawn now, the narrow window has the sidebar rail (ForkSidebarWidthPolicy).
     */
    const val PHONE_TABS: Boolean = false
}

/** Which of DesktopFrame's places a [ForkMiniPlayer] call is composed in. */
internal enum class ForkPlayerSlot { TOP, BOTTOM }

/** DesktopFrame's top-bar slot is TOP; [ForkBottomDock] calls the same slot again as BOTTOM. */
internal val LocalForkPlayerSlot = staticCompositionLocalOf { ForkPlayerSlot.TOP }

/** The page's bottom padding: room for the floating capsule, or the old strip's 16 dp. */
@Composable
internal fun forkPageBottomPadding(): Dp {
    val oldTop by ForkPlayerPlacement.oldTop.collectAsState()
    return if (oldTop) ForkPlayerPlacement.PAGE_BOTTOM_WITH_TOP_PLAYER else ForkPlayerPlacement.PAGE_BOTTOM_WITH_DOCK
}

/**
 * The foot of the page box, where Revived's `DesktopBottomChrome` lays the capsule: centred, 10 dp
 * from the sides, 20 dp from the bottom. The box is the page's alone (the lyrics / queue column is
 * its sibling in DesktopFrame's row), so the capsule keeps clear of the side panel without
 * Revived's `LocalDesktopShelfEndInset`, which exists because its Home panel floats over the page.
 * [player] is DesktopFrame's top-bar slot; [ForkMiniPlayer] draws the capsule there in BOTTOM.
 */
@Composable
internal fun BoxScope.ForkBottomDock(player: @Composable () -> Unit) {
    val oldTop by ForkPlayerPlacement.oldTop.collectAsState()
    if (oldTop) return
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 20.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        CompositionLocalProvider(LocalForkPlayerSlot provides ForkPlayerSlot.BOTTOM, content = player)
    }
}

/**
 * Over the page while the player floats at the bottom: the window's drag area beside the sidebar's
 * caption (the empty strip still moves and double-click maximizes the window, as the old strip
 * did) and the page's Back, which lived in the old strip. Painted with the page's own ground so the
 * page reads as running to the top, as Revived's, rather than under a band of chrome.
 */
@Composable
internal fun ForkTitleStrip(canGoBack: Boolean, onBack: () -> Unit) {
    DesktopTitleBarDragArea(
        Modifier
            .fillMaxWidth()
            .height(ForkPlayerPlacement.TITLE_STRIP_HEIGHT)
            .then(forkPageGround()?.let { Modifier.background(it) } ?: Modifier),
    ) {
        Row(Modifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (canGoBack) {
                DesktopToolbarButton(onClick = onBack, size = 28.dp) {
                    Icon(
                        DesktopIcons.Navigation.ArrowBack,
                        DesktopStrings["back", "Back"],
                        tint = DesktopForeground,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            // Appearance > Window buttons: Windows puts the caption buttons at this strip's end.
            ForkWindowsCaptionButtons(ForkCaptionPlace.TITLE_STRIP)
        }
    }
}

/**
 * DesktopFrame's `pageGround`, which is local to it: the page's solid colour over a system material
 * unless "App background" lets the material show, then Acrylic's dark tint (its private
 * ACRYLIC_PAGE_TINT, 0.42) or nothing. Without a material the window's own ground is the page's.
 */
@Composable
private fun forkPageGround(): Color? {
    val material by DesktopWindowBackdrop.active.collectAsState()
    val appBackground by DesktopWindowBackdrop.appBackground.collectAsState()
    val glass = material.isMaterial
    return when {
        glass && !appBackground -> DesktopBackground
        glass && material == DesktopBackdrop.ACRYLIC -> Color.Black.copy(alpha = 0.42f)
        else -> null
    }
}

/**
 * Hooks the capsule offers for features ported elsewhere. Each button stays hidden while its hook
 * is null, so wiring one is a single assignment in the feature's own file:
 * - [openPip]: Revived's picture-in-picture launcher (`DesktopPipLauncher`, DesktopMiniPlayer.kt);
 *   [pipOpen] tints it while the window is up. For the `ForkPip*` port.
 * - [toggleDetails]: Revived's "Now playing details" side-panel tab (`DesktopSidePanel.DETAILS`);
 *   [detailsOpen] tints it while shown.
 * Both are wired to their ports ([ForkPip], [ForkNowPlayingDetails]) from the start.
 */
internal object ForkCapsuleHooks {
    var openPip: (() -> Unit)? by mutableStateOf({ ForkPip.toggle() })
    var pipOpen: () -> Boolean = { ForkPip.open.value }
    var toggleDetails: (() -> Unit)? by mutableStateOf({ ForkNowPlayingDetails.toggle() })
    var detailsOpen: () -> Boolean = { ForkNowPlayingDetails.open }
}

/**
 * The account button's avatar and action, published by the TOP [ForkMiniPlayer] (which DesktopApp
 * already hands them to) for [ForkSidebarAccountRow]. The avatar is snapshot state (equal strings
 * don't recompose the sidebar); the action is read at click time.
 */
internal object ForkSidebarAccount {
    var avatar: String? by mutableStateOf(null)
    var open: () -> Unit = {}

    @Composable
    fun Publish(avatar: String?, onOpen: () -> Unit) {
        SideEffect {
            this.avatar = avatar
            open = onOpen
        }
    }
}

/**
 * The account button at the foot of the sidebar, above Settings, while the player floats at the
 * bottom (Revived's sidebar `onOpenAccounts` row); the old top strip keeps it beside the capsule.
 */
@Composable
internal fun ForkSidebarAccountRow() {
    val oldTop by ForkPlayerPlacement.oldTop.collectAsState()
    if (oldTop) return
    val label = DesktopStrings["accounts", "Accounts"]
    val inDrawer = LocalForkSidebarInDrawer.current
    val onClick: () -> Unit = {
        ForkSidebarAccount.open()
        if (inDrawer) ForkSidebarDrawer.close()
    }
    if (LocalForkSidebarCollapsed.current) {
        Box(Modifier.fillMaxWidth().height(42.dp), contentAlignment = Alignment.Center) {
            DesktopAccountButton(avatar = ForkSidebarAccount.avatar, onClick = onClick)
        }
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .desktopHoverFill(corner = 8.dp, alpha = 0.075f)
            .clickable(onClick = onClick)
            .padding(horizontal = 1.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DesktopAccountButton(avatar = ForkSidebarAccount.avatar, onClick = onClick)
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            color = DesktopSecondary,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Appearance: Revived's "Enable old top music player style". */
@Composable
internal fun ForkOldTopPlayerRow() {
    val oldTop by ForkPlayerPlacement.oldTop.collectAsState()
    SettingsToggle(ForkPlayerPlacement.TITLE, ForkPlayerPlacement.SUBTITLE, oldTop, ForkPlayerPlacement::setOldTop)
}
