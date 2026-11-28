package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.music.bitchord.data.ForkAppleArtistArt
import com.music.bitchord.data.model.HEADER_ART_PX
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.SubscriptionState
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.components.ShelfRow
import com.music.bitchord.ui.components.contextClick
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.screens.CompactTrackRow
import java.util.prefs.Preferences

/**
 * Fork: Desktop Revived v1.10.1's artist page on the PC (`DesktopApp.kt` `DesktopArtistPage`,
 * `DesktopArtistBanner`, `DesktopArtistHighlights`, `DesktopStatChip`; commits c4d6744e "Redesign
 * desktop artist page around Apple Music hero" and 6c9536cf "Hybrid artist page"):
 *
 * - **Hero** ([ForkRevivedArtistHero]): a tall banner (the page's width / 2.119, 470 to 705 dp)
 *   with the name, Apple's title logo or the signature centred at its foot and the buttons in the
 *   picture: Subscribe, a round white Play, Shuffle. Upstream's row of Subscribe / Play pill /
 *   Shuffle under the banner goes. Apple's photo, moving picture and tint are still ours
 *   ([ForkArtistHeader]); only where things sit changes.
 * - **Under the title bar**: Revived lets the hero run up under the window's caption (its frame's
 *   `fullBleedTop`). Ours has the capsule player strip there, so the strip is drawn over the page
 *   ([ForkOverBar]) and loses its glass while the hero is under it ([forkBarGlass]); once the hero
 *   has scrolled under the strip, the glass is back.
 * - **Highlights** ([forkArtistHighlights]): "Latest Release" (our [ForkArtistTopRelease.pick])
 *   beside "Top Songs" in a window 920 dp wide or more, stacked otherwise, in place of our phone-style
 *   top release card and the Top songs shelf further down.
 * - **Stat chips** ([forkArtistStats]): subscribers and monthly listeners at the page's foot in
 *   Revived's chip (a 7 % foreground fill, hairline rim), not under the banner.
 *
 * Behind the "Revived artist page" switch (Settings, beside "Artist Art"), on until turned off;
 * off is the page as it was.
 */
internal object ForkRevivedArtist {

    const val TITLE = "Revived artist page"
    const val SUBTITLE = "A tall banner under the title bar with Play in it, Latest Release beside Top Songs, and the listener counts at the foot"

    internal const val KEY = "revived_artist_page"
    private val prefs = Preferences.userRoot().node("com/music/bitchord/navidrome_fork")

    private val _enabled = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean(KEY, true))
    val enabled: kotlinx.coroutines.flow.StateFlow<Boolean> = _enabled

    fun set(on: Boolean) {
        _enabled.value = on
        prefs.putBoolean(KEY, on)
        runCatching { prefs.flush() }
    }

    /** Revived's hero height for a page [width] wide. */
    fun heroHeight(width: Dp): Dp = (width / 2.119f).coerceIn(470.dp, 705.dp)

    /** Revived's `DesktopArtistHighlights`: Latest Release beside Top Songs from this width. */
    val SIDE_BY_SIDE_MIN: Dp = 920.dp

    /** The page that has the strip drawn over it, or null: the newest page to claim it wins. */
    private var bleedOwner by mutableStateOf<Any?>(null)

    /** Whether the hero is still under the strip (the strip stays clear of glass while it is). */
    var heroUnderBar by mutableStateOf(false)
        private set

    /** The strip's height, measured by [ForkOverBar]. */
    var barHeight by mutableStateOf(64.dp)
        internal set

    /** Whether an artist page runs under the strip now. */
    val bleed: Boolean get() = bleedOwner != null

    /** The strip without its glass: an artist hero is under it. */
    val clearBar: Boolean get() = bleed && heroUnderBar

    internal fun claim(owner: Any) {
        bleedOwner = owner
    }

    internal fun release(owner: Any) {
        if (bleedOwner === owner) {
            bleedOwner = null
            heroUnderBar = false
        }
    }

    internal fun heroScrolled(underBar: Boolean) {
        heroUnderBar = underBar
    }

    /**
     * Whether the hero is under the strip: the list still on its first item (the hero) and less
     * than [heroPx] - [barPx] of it scrolled away. Pure, for the test.
     */
    fun heroUnder(firstIndex: Int, firstOffset: Int, heroPx: Int, barPx: Int): Boolean =
        firstIndex == 0 && firstOffset < (heroPx - barPx).coerceAtLeast(0)
}

/**
 * On the artist page (its loaded state): whether the Revived layout is on, and while it is (and
 * not offline, when the frame has the offline strip under the bar), the page runs under the
 * capsule strip. [list] is the page's list, read for when the hero has scrolled away.
 */
@Composable
internal fun rememberForkRevivedArtist(list: LazyListState): Boolean {
    val on by ForkRevivedArtist.enabled.collectAsState()
    val offline by ForkOffline.offline.collectAsState()
    val bleed = on && !offline
    val owner = remember { Any() }
    DisposableEffect(bleed) {
        if (bleed) ForkRevivedArtist.claim(owner) else ForkRevivedArtist.release(owner)
        onDispose { ForkRevivedArtist.release(owner) }
    }
    if (bleed) {
        val density = LocalDensity.current
        LaunchedEffect(list, density) {
            snapshotFlow {
                val heroPx = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }?.size ?: 0
                val barPx = with(density) { ForkRevivedArtist.barHeight.roundToPx() }
                ForkRevivedArtist.heroUnder(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, heroPx, barPx)
            }.collect { ForkRevivedArtist.heroScrolled(it) }
        }
    }
    return on
}

/**
 * The frame's top strip ([content]): drawn over the page (z-index 1) and, while an artist page
 * runs under it ([ForkRevivedArtist.bleed]), taking no room in the column, so the page starts at
 * the column's top edge. Otherwise laid out exactly as before.
 */
@Composable
internal fun ForkOverBar(content: @Composable () -> Unit) {
    val bleed = ForkRevivedArtist.bleed
    val density = LocalDensity.current
    Layout(
        content = {
            Box(Modifier.onSizeChanged { ForkRevivedArtist.barHeight = with(density) { it.height.toDp() } }) { content() }
        },
        modifier = Modifier.zIndex(1f),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val width = constraints.constrainWidth(placeables.maxOfOrNull { it.width } ?: 0)
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(width, if (bleed) 0 else height) {
            placeables.forEach { it.place(0, 0) }
        }
    }
}

/** The frame's side column (lyrics, queue): kept clear of the strip while the page runs under it. */
@Composable
internal fun ForkBelowBar(content: @Composable () -> Unit) {
    Box(Modifier.padding(top = if (ForkRevivedArtist.bleed) ForkRevivedArtist.barHeight else 0.dp)) { content() }
}

/**
 * The capsule strip's glass: none, only a light scrim from the top, while an artist hero is under
 * it ([ForkRevivedArtist.clearBar]), so the picture runs up to the window's edge as in Revived;
 * the strip's own glass otherwise.
 */
@Composable
internal fun Modifier.forkBarGlass(): Modifier =
    if (ForkRevivedArtist.clearBar) {
        background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.30f), 1f to Color.Transparent))
    } else {
        desktopWindowGlass(DesktopChromeEdge.BOTTOM)
    }

/**
 * Revived's hero. [art] is Apple's (or null: YouTube's photo alone), drawn as our Apple banner
 * draws it: the photo over YouTube's, the moving picture over that, tinted into the page colour.
 * Name, logo or signature at the foot, centred; then Subscribe (when there is an account to
 * subscribe with), Play, Shuffle.
 */
@Composable
internal fun ForkRevivedArtistHero(
    art: ForkAppleArtistArt?,
    signature: ForkArtistSignature?,
    fallbackUrl: String?,
    name: String,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    subscription: SubscriptionState?,
    onToggleSubscription: ((SubscriptionState) -> Unit)?,
) {
    val page = if (art != null) ForkArtistHeader.pageTint(art) else DesktopSurface
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val heroHeight = ForkRevivedArtist.heroHeight(maxWidth)
        val heroWidth = maxWidth
        // Clipped, and on the page colour as Revived's `DesktopArtistBanner` is: the moving picture's
        // Canvas (DesktopCanvasVideo) scales a square or portrait clip to the hero's width and draws
        // all of it, so without the clip the video ran on below the hero, under Latest Release and
        // Top Songs, and their subtitles sat on moving video (PC check 2026-11-28).
        Box(Modifier.fillMaxWidth().height(heroHeight).clipToBounds().background(page)) {
            DesktopArtwork(fallbackUrl, Modifier.matchParentSize(), px = HEADER_ART_PX)
            if (art != null) {
                ForkLoadedImage(art.heroUrl, Modifier.matchParentSize(), ContentScale.Crop)
                art.videoUrl?.let { ForkArtistMotion(it, Modifier.matchParentSize()) }
            }
            // Revived's two washes: into the page colour at the foot, a touch of shade at the head.
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.04f),
                        0.42f to Color.Transparent,
                        0.72f to page.copy(alpha = 0.46f),
                        1f to page,
                    ),
                ),
            )
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.10f),
                        0.38f to Color.Transparent,
                        1f to Color.Transparent,
                    ),
                ),
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = DesktopPageGutter, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ForkHeroTitle(art, signature, name, heroWidth, heroHeight)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (subscription != null && onToggleSubscription != null) {
                        ForkHeroAction(
                            if (subscription.subscribed) BitChordIcons.Check else BitChordIcons.Plus,
                            if (subscription.subscribed) DesktopStrings["unsubscribe", "Unsubscribe"] else DesktopStrings["subscribe", "Subscribe"],
                        ) { onToggleSubscription(subscription) }
                    }
                    ForkHeroPlay(art, name, onPlay)
                    ForkHeroAction(BitChordIcons.Shuffle, DesktopStrings["shuffle", "Shuffle"], onShuffle)
                }
            }
        }
    }
}

/** Apple's title logo once it has drawn, else the signature (ForkArtistSignatures), else the name. */
@Composable
private fun ForkHeroTitle(art: ForkAppleArtistArt?, signature: ForkArtistSignature?, name: String, width: Dp, heroHeight: Dp) {
    val logoShown = art?.logoUrl?.let { logo ->
        ForkLoadedImage(
            logo,
            Modifier
                .widthIn(max = width * 0.82f)
                .heightIn(max = (heroHeight * 0.30f).coerceAtMost(150.dp))
                .aspectRatio(art.logoAspect.coerceIn(0.4f, 6f)),
            ContentScale.Fit,
            contentDescription = name,
        )
    } ?: false
    if (logoShown) return
    val image = rememberForkSignatureImage(signature)
    if (signature != null && image != null) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ForkSignatureImage(
                signature,
                image,
                name,
                Modifier
                    .padding(bottom = 6.dp)
                    .widthIn(max = width * 0.5f)
                    .heightIn(max = (heroHeight * 0.22f).coerceAtMost(120.dp))
                    .aspectRatio(signatureAspect(signature, image)),
            )
            ForkSignedByCaption(name)
        }
        return
    }
    Text(
        text = name,
        style = MaterialTheme.typography.displayLarge.copy(
            fontWeight = FontWeight.Bold,
            shadow = Shadow(color = Color.Black.copy(alpha = 0.32f), offset = Offset(0f, 2f), blurRadius = 16f),
        ),
        color = Color.White,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Revived's 56 dp white Play: the glyph in Apple's key colour when it reads on white, else black
 * (Revived falls back to a brown; ours is the app's plain Play pill's black).
 */
@Composable
private fun ForkHeroPlay(art: ForkAppleArtistArt?, name: String, onClick: () -> Unit) {
    val key = art?.keyColor?.let(::Color)
    val glyph = if (key != null && key.luminance() < 0.6f) key else Color.Black
    Box(
        Modifier
            .size(56.dp)
            .shadow(5.dp, CircleShape)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(DesktopIcons.Player.Play, contentDescription = "${DesktopStrings["play", "Play"]} $name", tint = glyph, modifier = Modifier.size(31.dp))
    }
}

/** Revived's `DesktopArtistHeroAction`: a 48 dp dark glass circle with a hairline rim. */
@Composable
private fun ForkHeroAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .background(Color.Black.copy(alpha = 0.30f), CircleShape)
            .border(0.8.dp, Color.White.copy(alpha = 0.28f), CircleShape)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(21.dp))
    }
}

/**
 * Revived's highlights item: Latest Release (the newest release on the page's shelves,
 * [ForkArtistTopRelease.pick]; a right-click opens the Home card's release menu, as our card's did)
 * beside Top Songs, three to a column, or the two stacked in a narrower window.
 */
internal fun LazyListScope.forkArtistHighlights(
    sections: List<com.music.bitchord.data.model.HomeShelf>,
    songs: List<Song>,
    onPlaySong: (Int) -> Unit,
    onOpenMenu: (Song) -> Unit,
    onOpenRelease: (ShelfItem, String?) -> Unit,
) {
    val latest = ForkArtistTopRelease.pick(sections)
    if (latest == null && songs.isEmpty()) return
    item(key = "fork-artist-highlights") {
        BoxWithConstraints(
            Modifier.fillMaxWidth().padding(start = DesktopPageGutter, end = DesktopPageGutter, top = 24.dp, bottom = 6.dp),
        ) {
            val release: @Composable (Modifier) -> Unit = { modifier ->
                if (latest != null) {
                    // The menu host's own Box fills its constraints, so it is sized here: given the Row's whole
                    // width it took the 320 dp card's place and left Top Songs a one-letter column (PC check 2026-11-28).
                    Box(modifier) {
                        ForkCardMenuHost { openMenu ->
                            ForkLatestRelease(latest, Modifier.fillMaxWidth(), onClick = { onOpenRelease(latest, "Latest Release") }, onMenu = { openMenu(latest) })
                        }
                    }
                }
            }
            if (maxWidth >= ForkRevivedArtist.SIDE_BY_SIDE_MIN && latest != null && songs.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                    release(Modifier.width(320.dp))
                    ForkTopSongs(songs, onPlaySong, onOpenMenu, Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    release(Modifier.width(320.dp))
                    ForkTopSongs(songs, onPlaySong, onOpenMenu, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun ForkHighlightTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = DesktopForeground)
}

/** Revived's `DesktopArtistLatestRelease`: a 160 dp sleeve, the year over the title and the line under it. */
@Composable
private fun ForkLatestRelease(release: ShelfItem, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    Column(modifier) {
        ForkHighlightTitle(DesktopStrings["latest_release", "Latest Release"])
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .desktopHoverFill(corner = 8.dp)
                .contextClick(onMenu)
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DesktopArtwork(release.thumbnailUrl, Modifier.size(160.dp).clip(RoundedCornerShape(8.dp)), px = 320)
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                ForkArtistTopRelease.releaseYear(release)?.let { year ->
                    Text(year.toString(), color = DesktopSecondary, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(6.dp))
                }
                Text(release.title, color = DesktopForeground, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                Text(release.subtitle, color = DesktopSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Revived's `DesktopArtistTopSongs`: three songs to a column, the columns paged sideways. */
@Composable
private fun ForkTopSongs(songs: List<Song>, onPlaySong: (Int) -> Unit, onOpenMenu: (Song) -> Unit, modifier: Modifier) {
    if (songs.isEmpty()) return
    Column(modifier) {
        ForkHighlightTitle(DesktopStrings["top_songs", "Top songs"])
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints {
            val columnWidth = ((maxWidth - 24.dp) / 3).coerceAtLeast(210.dp)
            ShelfRow(
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(songs.withIndex().chunked(SONGS_PER_COLUMN)) { column ->
                    Column(Modifier.width(columnWidth)) {
                        column.forEach { (index, song) ->
                            CompactTrackRow(
                                title = song.title,
                                subtitle = song.artist,
                                thumbnailUrl = song.thumbnailUrl,
                                onClick = { onPlaySong(index) },
                                onLongPress = { onOpenMenu(song) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Revived's `ARTIST_SONGS_PER_COLUMN` (ours, for the old shelf, is 4). */
private const val SONGS_PER_COLUMN = 3

/** Revived's stat chips, at the page's foot; nothing when YouTube gave neither count. */
internal fun LazyListScope.forkArtistStats(subscribers: String?, monthlyListeners: String?) {
    if (subscribers == null && monthlyListeners == null) return
    item(key = "fork-artist-stats") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = DesktopPageGutter, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // YouTube's text already reads "1.2M subscribers"; the number alone is kept, as upstream.
            subscribers?.let { ForkStatChip(DesktopIcons.Settings.Account, "${it.substringBefore(' ')} subscribers") }
            monthlyListeners?.let { ForkStatChip(DesktopIcons.Audio.GraphicEq, "${it.substringBefore(' ')} monthly listeners") }
        }
    }
}

/** Revived's `DesktopStatChip`: a 7 % foreground fill and a hairline rim in place of our glass chip. */
@Composable
private fun ForkStatChip(icon: ImageVector, text: String) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(DesktopForeground.copy(alpha = 0.07f))
            .border(0.5.dp, DesktopForeground.copy(alpha = 0.18f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = DesktopSecondary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(7.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = DesktopForeground)
    }
}

/** The "Revived artist page" switch, under "Artist Art" (ForkArtistArtSwitch). */
@Composable
internal fun ForkRevivedArtistSwitch() {
    val on by ForkRevivedArtist.enabled.collectAsState()
    ForkMarked { SettingsToggle(ForkRevivedArtist.TITLE, ForkRevivedArtist.SUBTITLE, on, ForkRevivedArtist::set) }
}
