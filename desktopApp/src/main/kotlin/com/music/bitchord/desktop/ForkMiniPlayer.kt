package com.music.bitchord.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bitchord.desktopapp.generated.resources.Res
import bitchord.desktopapp.generated.resources.bitchord_no_music
import bitchord.desktopapp.generated.resources.logo_mark
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.player.MixPulse
import com.music.bitchord.ui.player.rememberMixPulse
import org.jetbrains.compose.resources.painterResource

/**
 * Fork, restyle phase (e): BitChord Desktop Revived 1.10.0's capsule player
 * (`DesktopMiniPlayer.kt`, GPL-3.0) in place of our Apple Music style strip (`DesktopTopBar`).
 *
 * [ForkMiniPlayer] took `DesktopTopBar`'s parameters, so the hook in DesktopApp.kt was the call's
 * name (`DesktopTopBar` itself, unreachable since, is gone). It keeps the strip's window furniture (the mark, Back, the caption buttons of a
 * compact window, the account button, the drag area and the bottom divider) and puts everything
 * the strip played with into one [ForkCapsulePlayer]: transport, the now-playing block with its
 * album/artist links, Automix pulse and scrubber ([ForkTopBarLinks]), volume, audio output,
 * lyrics and queue.
 *
 * Revived v1.10.1 floats its capsule over the page's foot and drops the top bar. That is now the
 * default here too ([ForkPlayerPlacement], ForkFloatingPlayer.kt): DesktopFrame composes this call
 * twice, once in its top-bar slot ([ForkPlayerSlot.TOP]) and once at the page's foot through
 * [ForkBottomDock] ([ForkPlayerSlot.BOTTOM]), and this picks what each place shows. With the
 * floating player the top place is only [ForkTitleStrip] (drag area and Back) and the account
 * button moves to the sidebar; with "Enable old top music player style" the bottom place is empty
 * and the strip below is drawn as before.
 *
 * A narrow window keeps the sidebar (as the icon rail, with the caption buttons in its head) and
 * has no phone mini player under the page, so the strip never needs the caption buttons or to give
 * the track up; `DesktopTopBar`'s `compact` is gone with it.
 *
 * Revived's extra capsule buttons ride along as [liked] / [onToggleLike] (the star) and [songMenu]
 * (our song "…" menu); PiP and Details are [ForkPip] and [ForkNowPlayingDetails].
 *
 * [resumable]: after a restart the queue comes back but nothing is loaded (`selectedSong` is null),
 * so the capsule is idle; Play stays enabled and DesktopApp's [onPlayPause] starts the restored
 * current song (audit area 1, item 1).
 *
 * `DesktopRepeatMode` is private to DesktopApp.kt. Rather than widen it, [ForkMiniPlayer] is
 * generic over the enum: the call site infers it, and the cycle and label are read from its
 * constants (OFF, ALL, ONE, in that order, as `DesktopRepeatMode.next()` / `label()` have them).
 */
@Composable
internal fun <M : Enum<M>> ForkMiniPlayer(
    song: Song?,
    isPlaying: Boolean,
    isLoading: Boolean,
    previousEnabled: Boolean,
    progress: Float,
    volume: Float,
    shuffle: Boolean,
    repeatMode: M,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onShuffleChange: (Boolean) -> Unit,
    onRepeatModeChange: (M) -> Unit,
    onOpenNowPlaying: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOpenAudioOutput: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    sidePanel: DesktopSidePanel?,
    accountAvatar: String?,
    onOpenAccounts: () -> Unit,
    canGoBack: Boolean,
    onBack: () -> Unit,
    forkLinks: ForkTopBarLinks? = null,
    liked: Boolean = false,
    /** Null hides the star (a guest on a YouTube song, as Revived's `youtubeSignedIn || localUri`). */
    onToggleLike: (() -> Unit)? = null,
    /** The song's "…" and its menu; null while nothing is selected. */
    songMenu: (@Composable () -> Unit)? = null,
    resumable: Boolean = false,
) {
    val slot = LocalForkPlayerSlot.current
    val oldTop by ForkPlayerPlacement.oldTop.collectAsState()
    if (slot == ForkPlayerSlot.TOP) ForkSidebarAccount.Publish(accountAvatar, onOpenAccounts)
    val modes = repeatMode.declaringJavaClass.enumConstants
    val repeatOn = repeatMode.ordinal != 0
    val repeatOne = repeatMode.name == "ONE"
    val repeatLabel = repeatMode.name.lowercase().replaceFirstChar { it.uppercase() }
    val capsule: @Composable (Modifier, Dp) -> Unit = { modifier, height ->
        ForkCapsulePlayer(
            song = song,
            isPlaying = isPlaying,
            isLoading = isLoading,
            previousEnabled = previousEnabled,
            progress = progress,
            volume = volume,
            shuffle = shuffle,
            repeatOn = repeatOn,
            repeatOne = repeatOne,
            repeatLabel = repeatLabel,
            onPlayPause = onPlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onShuffleToggle = { onShuffleChange(!shuffle) },
            onRepeatClick = { onRepeatModeChange(modes[(repeatMode.ordinal + 1) % modes.size]) },
            onOpenNowPlaying = onOpenNowPlaying,
            onVolumeChange = onVolumeChange,
            onOpenAudioOutput = onOpenAudioOutput,
            onOpenLyrics = onOpenLyrics,
            onOpenQueue = onOpenQueue,
            sidePanel = sidePanel,
            forkLinks = forkLinks,
            modifier = modifier,
            height = height,
            liked = liked,
            onToggleLike = onToggleLike,
            songMenu = songMenu,
            onOpenPip = ForkPip::toggle,
            pipOpen = ForkPip.open.collectAsState().value,
            onOpenDetails = ForkNowPlayingDetails::toggle,
            detailsOpen = ForkNowPlayingDetails.open,
            resumable = resumable,
        )
    }
    when {
        slot == ForkPlayerSlot.BOTTOM -> {
            if (!oldTop) capsule(Modifier, ForkPlayerPlacement.DOCK_HEIGHT)
            return
        }
        !oldTop -> {
            ForkTitleStrip(canGoBack, onBack)
            return
        }
    }

    DesktopTitleBarDragArea(Modifier.fillMaxWidth().height(64.dp)) {
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .forkBarGlass() // no glass over an artist hero (ForkRevivedArtist)
                        .padding(start = 14.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(Res.drawable.logo_mark),
                        contentDescription = "BitChord",
                        modifier = Modifier.size(width = 28.dp, height = 18.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    DesktopToolbarButton(onClick = onBack, enabled = canGoBack, size = 32.dp) {
                        Icon(
                            DesktopIcons.Navigation.ArrowBack,
                            DesktopStrings["back", "Back"],
                            tint = if (canGoBack) DesktopForeground else DesktopSecondary.copy(alpha = 0.40f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                        capsule(Modifier, 52.dp)
                    }
                    DesktopAccountButton(avatar = accountAvatar, onClick = onOpenAccounts)
                }
                // Appearance > Window buttons: Windows. After the account button, top-aligned and
                // 32 dp tall as Windows draws a tall caption, on the strip's glass (ForkWindowButtons).
                if (forkCaptionAt(ForkCaptionPlace.TOP_PLAYER)) {
                    Box(Modifier.fillMaxHeight().desktopWindowGlass(DesktopChromeEdge.BOTTOM), contentAlignment = Alignment.TopEnd) {
                        ForkWindowsCaptionButtons(ForkCaptionPlace.TOP_PLAYER, Modifier.height(ForkWindowButtons.TALL_STRIP_BUTTON_HEIGHT))
                    }
                }
            }
            if (!ForkRevivedArtist.clearBar) HorizontalDivider( // no rule across an artist hero (ForkRevivedArtist)
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                thickness = 1.dp,
                color = desktopChromeDivider(),
            )
        }
    }
}

/**
 * Revived's capsule: a fully rounded `floatingPlayerSurface` pane with a hairline `barEdge`, a soft
 * drop shadow outside the clip and a faint top-lit sheen; transport on the left, the track in the
 * middle (its artwork shows an expand glyph while the capsule is hovered), tools on the right,
 * where pointing at the speaker swaps the output/lyrics/queue buttons for the volume slider.
 *
 * A narrow capsule moves what it drops into its "…" ([ForkCapsuleLayout], [ForkCapsuleMenuRows]).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ForkCapsulePlayer(
    song: Song?,
    isPlaying: Boolean,
    isLoading: Boolean,
    previousEnabled: Boolean,
    progress: Float,
    volume: Float,
    shuffle: Boolean,
    repeatOn: Boolean,
    repeatOne: Boolean,
    repeatLabel: String,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onShuffleToggle: () -> Unit,
    onRepeatClick: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onOpenAudioOutput: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    sidePanel: DesktopSidePanel?,
    forkLinks: ForkTopBarLinks?,
    modifier: Modifier = Modifier,
    /** 58 dp in Revived's floating dock; 52 dp fits inside our 64 dp strip. */
    height: Dp = 52.dp,
    liked: Boolean = false,
    onToggleLike: (() -> Unit)? = null,
    songMenu: (@Composable () -> Unit)? = null,
    onOpenPip: () -> Unit = {},
    pipOpen: Boolean = false,
    onOpenDetails: () -> Unit = {},
    detailsOpen: Boolean = false,
    resumable: Boolean = false,
) {
    val shape = RoundedCornerShape(percent = 50)
    val dockInteraction = remember { MutableInteractionSource() }
    val dockHovered by dockInteraction.collectIsHoveredAsState()
    val palette = ForkTheme.palette
    val mixBlend = DesktopPlayerSettings.smartMixBlend.collectAsState()
    val reduceAnimation by DesktopPlayerSettings.reduceAnimation.collectAsState()
    val mixPulse = rememberMixPulse({ mixBlend.value }, enabled = !reduceAnimation)
    Surface(
        modifier = modifier
            .widthIn(max = 760.dp).fillMaxWidth()
            // The shadow precedes clipping so it stays outside the capsule.
            .shadow(
                10.dp, shape, clip = false,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.30f),
            )
            .clip(shape)
            .background(palette.floatingPlayerSurface, shape)
            .border(0.5.dp, palette.barEdge, shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.045f), Color.Transparent, Color.Black.copy(alpha = 0.055f)),
                ),
            )
            .hoverable(dockInteraction),
        shape = shape,
        color = Color.Transparent,
        tonalElevation = 0.dp,
    ) {
        BoxWithConstraints(Modifier.height(height).fillMaxWidth()) {
            val layout = ForkCapsuleLayout.at(maxWidth.value)
            val narrow = layout.transportInMenu
            val transportSize = if (narrow) 28.dp else 34.dp
            val toolSize = if (narrow) 28.dp else 32.dp
            val menu = ForkCapsuleMenuActions(
                enabled = song != null,
                transportInMenu = layout.transportInMenu,
                secondaryInMenu = layout.secondaryInMenu,
                shuffle = shuffle,
                repeatOn = repeatOn,
                repeatOne = repeatOne,
                repeatLabel = repeatLabel,
                onShuffleToggle = onShuffleToggle,
                onRepeatClick = onRepeatClick,
                onOpenPip = onOpenPip,
                pipOpen = pipOpen,
                onOpenDetails = onOpenDetails,
                detailsOpen = detailsOpen,
            )
            Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (narrow) 2.dp else 4.dp),
                ) {
                    if (!narrow) DesktopToolbarButton(onClick = onShuffleToggle, size = transportSize) {
                        Icon(
                            DesktopIcons.Player.Shuffle, DesktopStrings["shuffle", "Shuffle"],
                            tint = capsuleTint(shuffle), modifier = Modifier.size(19.dp),
                        )
                    }
                    DesktopToolbarButton(onClick = onPrevious, enabled = previousEnabled, size = transportSize) {
                        Icon(
                            DesktopIcons.Player.FastRewind, DesktopStrings["widget_previous", "Previous"],
                            tint = if (previousEnabled) DesktopForeground else DesktopForeground.copy(alpha = 0.4f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    DesktopToolbarButton(onClick = onPlayPause, enabled = song != null || resumable, size = transportSize) {
                        if (isLoading) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = DesktopForeground, strokeWidth = 2.dp)
                        } else {
                            Icon(
                                if (isPlaying) DesktopIcons.Player.Pause else DesktopIcons.Player.Play,
                                if (isPlaying) "Pause" else "Play",
                                tint = DesktopForeground, modifier = Modifier.size(25.dp),
                            )
                        }
                    }
                    DesktopToolbarButton(onClick = onNext, enabled = song != null, size = transportSize) {
                        Icon(
                            DesktopIcons.Player.FastForward, DesktopStrings["widget_next", "Next"],
                            tint = DesktopForeground, modifier = Modifier.size(22.dp),
                        )
                    }
                    if (!narrow) DesktopToolbarButton(onClick = onRepeatClick, size = transportSize) {
                        Icon(
                            if (repeatOne) DesktopIcons.Player.RepeatOne else DesktopIcons.Player.Repeat,
                            "Repeat $repeatLabel",
                            tint = capsuleTint(repeatOn), modifier = Modifier.size(19.dp),
                        )
                    }
                }
                Spacer(Modifier.width(if (narrow) 8.dp else 14.dp))
                if (song == null) {
                    // The brand mark is drawn centred on the whole capsule, below.
                    Spacer(Modifier.weight(1f))
                } else {
                    ForkCapsuleTrack(
                        song, progress, mixPulse, layout.showArtwork, dockHovered, forkLinks, onOpenNowPlaying,
                        Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.width(8.dp))
                ForkCapsuleExtras(
                    song = song,
                    liked = liked,
                    onToggleLike = onToggleLike,
                    songMenu = songMenu,
                    menu = menu,
                    buttonSize = toolSize,
                )
                ForkCapsuleTools(
                    volume = volume,
                    onVolumeChange = onVolumeChange,
                    onOpenAudioOutput = onOpenAudioOutput,
                    onOpenLyrics = onOpenLyrics,
                    onOpenQueue = onOpenQueue,
                    sidePanel = sidePanel,
                    buttonSize = toolSize,
                    reduceAnimation = reduceAnimation,
                    hasSong = song != null,
                )
            }
            if (song == null) {
                // Revived's idle capsule (DesktopMiniPlayer.kt:115): the brand mark, centred on the
                // capsule itself rather than on the gap between the transport and the tools.
                Image(
                    painterResource(Res.drawable.bitchord_no_music),
                    "BitChord",
                    Modifier.align(Alignment.Center).size(if (height >= 56.dp) 48.dp else 42.dp),
                )
            }
        }
    }
}

/**
 * Revived's `DesktopMiniPlayerTools` head (DesktopMiniPlayer.kt): the song's "…" (our song menu,
 * Revived's `songMenu` / DesktopSongMenuUi.kt :444), the star, then picture-in-picture and the
 * "Now playing details" tab. Each keeps its slot while a song plays. What a narrow capsule drops
 * goes into the "…" ([LocalForkCapsuleMenu], read by [ForkCapsuleMenuRows] in the song menu), or,
 * with no song and so no song menu, into Revived's "Player options" fallback menu.
 */
@Composable
private fun ForkCapsuleExtras(
    song: Song?,
    liked: Boolean,
    onToggleLike: (() -> Unit)?,
    songMenu: (@Composable () -> Unit)?,
    menu: ForkCapsuleMenuActions,
    buttonSize: Dp,
) {
    Row(Modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(buttonSize), contentAlignment = Alignment.Center) {
            if (song != null && songMenu != null) {
                CompositionLocalProvider(LocalForkCapsuleMenu provides menu, content = songMenu)
            } else if (menu.hasOverflow) {
                ForkCapsuleFallbackMenu(menu, buttonSize)
            }
        }
        Box(Modifier.size(buttonSize), contentAlignment = Alignment.Center) {
            if (song != null && onToggleLike != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(percent = 50))
                        .desktopHoverWash()
                        .toggleable(liked, role = Role.Checkbox, onValueChange = { onToggleLike() }),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (liked) DesktopIcons.Player.LikeFilled else DesktopIcons.Player.Like,
                        if (liked) DesktopStrings["remove_from_liked", "Remove from Liked Music"] else DesktopStrings["like", "Like"],
                        tint = capsuleTint(liked),
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
        if (!menu.secondaryInMenu) {
            DesktopToolbarButton(onClick = menu.onOpenPip, enabled = song != null, size = buttonSize) {
                Icon(
                    DesktopIcons.Window.PictureInPicture,
                    DesktopStrings["picture_in_picture", "Picture in picture"],
                    tint = capsuleTint(menu.pipOpen).let { if (song == null) it.copy(alpha = 0.4f) else it },
                    modifier = Modifier.size(19.dp),
                )
            }
            // Nothing to detail while no song is loaded (its toggle ignores it then; item 1).
            DesktopToolbarButton(onClick = menu.onOpenDetails, enabled = song != null, size = buttonSize) {
                Icon(
                    DesktopIcons.Status.Info,
                    DesktopStrings["now_playing_details", "Now playing details"],
                    tint = capsuleTint(menu.detailsOpen).let { if (song == null) it.copy(alpha = 0.4f) else it },
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

/**
 * Whether the playing song can be starred: a YouTube song needs the account, a local file or a
 * Navidrome song never does (the server keeps its own star). The capsule's star and the Details
 * column's heart both ask this, so the two never disagree (audit area 1, item 12).
 */
internal fun forkCanLike(song: Song, youtubeSignedIn: Boolean): Boolean =
    youtubeSignedIn || song.localUri != null || ForkNavidrome.owns(song)

/** Revived's ink for a tool: lit when on, the secondary grey when off. */
private fun capsuleTint(active: Boolean): Color = if (active) DesktopForeground else DesktopSecondary

/**
 * The track: artwork, the linked title and credits, and the 2 dp progress line under them, which
 * covers the whole width and breathes through an Automix blend and is a scrubber when pointed at.
 * Elsewhere a click opens Now Playing.
 */
@Composable
private fun ForkCapsuleTrack(
    song: Song,
    progress: Float,
    mixPulse: MixPulse,
    showArtwork: Boolean,
    dockHovered: Boolean,
    forkLinks: ForkTopBarLinks?,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentProgress by rememberUpdatedState(progress)
    val foreground = DesktopForeground
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onOpenNowPlaying)
            .semantics { contentDescription = "Expand player" },
    ) {
        Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showArtwork) {
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(6.dp))) {
                    DesktopArtwork(song.thumbnailUrl, Modifier.fillMaxSize(), px = ROW_ART_PX)
                    if (dockHovered) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)), contentAlignment = Alignment.Center) {
                            Icon(DesktopIcons.Navigation.OpenInFull, null, tint = Color.White, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                Spacer(Modifier.width(9.dp))
            }
            Column(Modifier.weight(1f).forkDimWhileScrubbing(forkLinks)) {
                Text(
                    forkTopBarTitle(song, forkLinks),
                    color = foreground, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium,
                    fontSize = 14.sp, lineHeight = 17.sp,
                )
                Text(
                    forkTopBarCredits(song, forkLinks),
                    color = foreground.copy(alpha = 0.66f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, fontSize = 13.sp, lineHeight = 16.sp,
                )
            }
        }
        // Drawn rather than sized, so the frame clock of a blend's pulse never recomposes the bar.
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.dp)
                .drawBehind {
                    val radius = CornerRadius(size.height / 2)
                    val base = currentProgress.coerceIn(0f, 1f)
                    val fraction = base + (1f - base) * mixPulse.cover
                    drawRoundRect(foreground.copy(alpha = 0.13f), cornerRadius = radius)
                    drawRoundRect(
                        foreground.copy(alpha = mixPulse.alpha(0.78f)),
                        topLeft = Offset.Zero,
                        size = Size(size.width * fraction, size.height),
                        cornerRadius = radius,
                    )
                },
        )
        forkLinks?.let { ForkTopBarScrubber(it, { currentProgress }, Modifier.align(Alignment.BottomStart)) }
    }
}

/**
 * Output, lyrics and queue, then the speaker. Pointing at the speaker cross-fades the three
 * buttons into the volume slider (Revived's swap, so the track keeps its width); leaving the
 * region or pressing the speaker puts them back. The speaker mutes and restores as
 * [ForkVolume.press] does, and the wheel anywhere over the region steps 5%, as [ForkVolumeControl].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ForkCapsuleTools(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    onOpenAudioOutput: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenQueue: () -> Unit,
    sidePanel: DesktopSidePanel?,
    buttonSize: Dp,
    reduceAnimation: Boolean,
    hasSong: Boolean,
) {
    val level by rememberUpdatedState(volume)
    val change by rememberUpdatedState(onVolumeChange)
    var regionHovered by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var volumeRequested by remember { mutableStateOf(false) }
    var awaitingSpeakerEnter by remember { mutableStateOf(false) }
    val muted = volume <= 0f
    val showVolume = !muted && !awaitingSpeakerEnter && (volumeRequested || dragging)
    Row(
        Modifier
            .height(40.dp)
            .onPointerEvent(PointerEventType.Enter) { regionHovered = true }
            .onPointerEvent(PointerEventType.Exit) {
                regionHovered = false
                if (!dragging) volumeRequested = false
            }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: return@onPointerEvent
                val next = ForkVolume.afterWheel(level, delta)
                if (next == level) return@onPointerEvent
                event.changes.forEach { it.consume() }
                change(next)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(buttonSize * 3).height(40.dp), contentAlignment = Alignment.Center) {
            Crossfade(
                targetState = showVolume,
                animationSpec = if (muted || awaitingSpeakerEnter || reduceAnimation) snap() else tween(120),
            ) { sliderVisible ->
                if (sliderVisible) {
                    DesktopThinSlider(
                        value = volume,
                        onValueChange = {
                            dragging = true
                            onVolumeChange(it)
                        },
                        onValueChangeFinished = {
                            dragging = false
                            if (!regionHovered) volumeRequested = false
                        },
                        idleHeight = 4.dp,
                        activeHeight = 7.dp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CapsuleToolButton(forkOutputGlyphIcon(rememberForkAudioOutputGlyphKind()), DesktopStrings["audio_output", "Audio output"], false, buttonSize, onOpenAudioOutput) // the output's own glyph, AirPlay for this computer (ForkAudioOutputGlyph)
                        // No lyrics without a song: the column would latch open and pop up later (item 1).
                        CapsuleToolButton(BitChordIcons.LyricsQuote, DesktopStrings["lyrics", "Lyrics"], sidePanel == DesktopSidePanel.LYRICS, buttonSize, onOpenLyrics, enabled = hasSong)
                        CapsuleToolButton(DesktopIcons.Player.Queue, DesktopStrings["queue", "Queue"], sidePanel == DesktopSidePanel.QUEUE, buttonSize, onOpenQueue)
                    }
                }
            }
        }
        Box(
            Modifier.onPointerEvent(PointerEventType.Enter) {
                if (level > 0f) {
                    awaitingSpeakerEnter = false
                    volumeRequested = true
                }
            },
        ) {
            DesktopToolbarButton(
                onClick = {
                    awaitingSpeakerEnter = true
                    volumeRequested = false
                    dragging = false
                    change(ForkVolume.press(level))
                },
                size = buttonSize,
            ) {
                val glyph = ForkVolume.glyph(volume)
                Icon(
                    when (glyph) {
                        ForkVolume.Glyph.MUTED -> DesktopIcons.Audio.VolumeOff
                        ForkVolume.Glyph.LOW -> DesktopIcons.Audio.VolumeDown
                        ForkVolume.Glyph.HIGH -> DesktopIcons.Audio.VolumeUp
                    },
                    if (glyph == ForkVolume.Glyph.MUTED) DesktopStrings["unmute", "Unmute"] else DesktopStrings["mute", "Mute"],
                    tint = if (muted) DesktopSecondary else DesktopForeground,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
private fun CapsuleToolButton(icon: ImageVector, label: String, active: Boolean, size: Dp, onClick: () -> Unit, enabled: Boolean = true) {
    DesktopToolbarButton(onClick = onClick, enabled = enabled, size = size) {
        Icon(icon, label, tint = capsuleTint(active).let { if (enabled) it else it.copy(alpha = 0.4f) }, modifier = Modifier.size(19.dp))
    }
}

/**
 * Which of the capsule's controls fit at [widthDp] (Revived v1.10.1 DesktopMiniPlayer.kt:179-188):
 * under 640 dp Shuffle and Repeat move into the "…" and the transport shrinks; under 450 dp
 * picture in picture and Details follow them; under 380 dp the artwork goes. Before this the fork
 * dropped them outright (audit area 1, item 5).
 */
internal data class ForkCapsuleLayout(
    val transportInMenu: Boolean,
    val secondaryInMenu: Boolean,
    val showArtwork: Boolean,
) {
    companion object {
        fun at(widthDp: Float) = ForkCapsuleLayout(
            transportInMenu = widthDp < 640f,
            secondaryInMenu = widthDp < 450f,
            showArtwork = widthDp >= 380f,
        )
    }
}

/** What the capsule's "…" adds while the capsule is too narrow for it (Revived's `DesktopMiniPlayerMenuActions`). */
internal class ForkCapsuleMenuActions(
    val enabled: Boolean,
    val transportInMenu: Boolean,
    val secondaryInMenu: Boolean,
    val shuffle: Boolean,
    val repeatOn: Boolean,
    val repeatOne: Boolean,
    val repeatLabel: String,
    val onShuffleToggle: () -> Unit,
    val onRepeatClick: () -> Unit,
    val onOpenPip: () -> Unit,
    val pipOpen: Boolean,
    val onOpenDetails: () -> Unit,
    val detailsOpen: Boolean,
) {
    val hasOverflow: Boolean get() = transportInMenu || secondaryInMenu
}

/** Set only around the capsule's own "…", so no other song menu shows these rows. */
internal val LocalForkCapsuleMenu = staticCompositionLocalOf<ForkCapsuleMenuActions?> { null }

/**
 * The capsule's dropped controls at the head of its song menu (Revived DesktopSongMenuUi.kt:330,
 * `DesktopMiniPlayerMenuItems`); one hook line in DesktopSongMenuUi.kt's top-level menu calls this.
 */
@Composable
internal fun ForkCapsuleMenuRows(onDismiss: () -> Unit) {
    val actions = LocalForkCapsuleMenu.current?.takeIf { it.hasOverflow } ?: return
    ForkCapsuleMenuItems(actions, onDismiss)
    DesktopMenuDivider()
}

@Composable
private fun ForkCapsuleMenuItems(actions: ForkCapsuleMenuActions, onDismiss: () -> Unit) {
    fun dispatch(action: () -> Unit) {
        onDismiss()
        action()
    }
    if (actions.transportInMenu) {
        DesktopMenuRow(DesktopIcons.Player.Shuffle, DesktopStrings["shuffle", "Shuffle"], selected = actions.shuffle) {
            dispatch(actions.onShuffleToggle)
        }
        DesktopMenuRow(
            if (actions.repeatOne) DesktopIcons.Player.RepeatOne else DesktopIcons.Player.Repeat,
            "Repeat ${actions.repeatLabel}",
            selected = actions.repeatOn,
        ) { dispatch(actions.onRepeatClick) }
        if (actions.secondaryInMenu) DesktopMenuDivider()
    }
    if (actions.secondaryInMenu) {
        DesktopMenuRow(
            DesktopIcons.Window.PictureInPicture,
            DesktopStrings["picture_in_picture", "Picture in picture"],
            selected = actions.pipOpen,
            enabled = actions.enabled,
        ) { dispatch(actions.onOpenPip) }
        DesktopMenuRow(
            DesktopIcons.Status.Info,
            DesktopStrings["now_playing_details", "Now playing details"],
            selected = actions.detailsOpen,
            enabled = actions.enabled,
        ) { dispatch(actions.onOpenDetails) }
    }
}

/** Revived's `DesktopMiniPlayerFallbackMenu`: with no song there is no song menu to carry the rows. */
@Composable
private fun ForkCapsuleFallbackMenu(actions: ForkCapsuleMenuActions, buttonSize: Dp) {
    var open by remember { mutableStateOf(false) }
    Box {
        DesktopToolbarButton(onClick = { open = true }, size = buttonSize) {
            Icon(DesktopIcons.Settings.Tune, "Player options", tint = capsuleTint(open), modifier = Modifier.size(18.dp))
        }
        if (open) {
            val close = { open = false }
            val items: @Composable () -> Unit = { ForkCapsuleMenuItems(actions, close) }
            if (!forkMenuOnPortal(close, content = items)) {
                ForkDropdownMenu(expanded = true, onDismissRequest = close) { items() }
            }
        }
    }
}
