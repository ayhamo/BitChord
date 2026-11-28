package com.music.bitchord.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.model.ArtistPage
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.Song
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.playback.PlaybackPosition

/**
 * The side column's "Now playing" details (fork; ported from BitChord Desktop Revived v1.10.1
 * `DesktopNowPlayingDetails.kt:74` and its DETAILS tab in `DesktopSidePanel.kt:46`).
 *
 * Spotify's track details beside the page: the cover (or the song's backdrop clip), a three-line
 * lyrics preview, the artist's picture, bio and audience, the credits, and the next two songs. It
 * reuses what the window already has (the playhead, the lyrics lookup, the queue, the canvas the
 * player found); the only fetch of its own is the artist page.
 *
 * Differences from Revived: our window is dark only, so its light-theme inks are gone; the clip is
 * the one our canvas providers found for the player (any source) instead of a separate Spotify
 * lookup; a Navidrome song's artist is a server page, so no YouTube Music artist is looked up for it.
 */
internal object ForkNowPlayingDetails {
    /** Set by the window each composition: opens the Details column, or puts it away. */
    internal var toggler: () -> Unit = {}

    /** Set by the window: reads the column's snapshot state, so a composable calling [open] follows it. */
    internal var isOpen: () -> Boolean = { false }

    /** For the capsule's Details button (and Ctrl+Alt+D). */
    fun toggle() = toggler()

    /** Whether the Details column is showing; observable when read in composition. */
    val open: Boolean get() = isOpen()

    const val TITLE = "Now playing"
}

@Composable
internal fun ForkNowPlayingDetailsPanel(
    song: Song,
    isPlaying: Boolean,
    liked: Boolean,
    /**
     * Null hides the heart. DesktopApp passes the capsule star's own rule ([forkCanLike]), so a
     * Navidrome or local song has a heart here as it has a star there (audit area 1, item 12);
     * Revived's `signedIn && localUri == null` hid it for both.
     */
    onToggleLike: (() -> Unit)?,
    lyrics: List<LyricLine>?,
    lyricsLoading: Boolean,
    position: PlaybackPosition,
    queue: List<Song>,
    queueIndex: Int,
    canvas: DesktopCanvasArtwork?,
    onShowLyrics: () -> Unit,
    onShowQueue: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onOpenArtist: (String?, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var artistPage by remember(song.artistId, song.artist) { mutableStateOf<ArtistPage?>(null) }
    var artistLoading by remember(song.artistId, song.artist) { mutableStateOf(true) }
    LaunchedEffect(song.artistId, song.artist) {
        artistLoading = true
        artistPage = null
        // The credited channel first; a name search only matches exactly, so no wrong-artist bio.
        val artistId = (song.artistId ?: song.artists.firstOrNull()?.browseId)
            ?.takeUnless { ForkNavidrome.ownsPage(it) }
            ?: if (ForkNavidrome.owns(song)) null else YtMusicRepository.findArtistPageId(song.artist).getOrNull()
        if (artistId != null) artistPage = YtMusicRepository.artistPage(artistId).getOrNull()
        artistLoading = false
    }

    val shape = RoundedCornerShape(9.dp)
    val tile = Color(0xFF222222)
    val surface = ForkTheme.palette.lyricsSurface
    val palette = rememberDesktopArtworkPalette(song.thumbnailUrl)
    val lyricsCardColor = lyricsPreviewSurfaceColor(palette, dark = true)
    val clip = canvas?.takeIf { it.url.isNotBlank() }
    val upcoming = queue.withIndex().filter { it.index > queueIndex }.take(2)

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        // A backdrop clip is a portrait loop; the still cover stays underneath until it has a frame.
        Box(Modifier.fillMaxWidth().aspectRatio(if (clip != null) 0.78f else 1f).clip(shape)) {
            ForkFallbackArtwork(url = song.thumbnailUrl, modifier = Modifier.fillMaxSize(), px = 800, contentDescription = "Artwork for " + song.title) // a converted video's maxresdefault may not exist (ForkArtworkSource)
            if (clip != null) {
                key(clip.url) {
                    DesktopCanvasView(url = clip.url, fallbackUrl = clip.fallbackUrl, modifier = Modifier.fillMaxSize(), isPlaying = isPlaying)
                }
                // Only the edges fade into the column; the clip itself keeps its colours.
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to surface,
                            0.10f to surface.copy(alpha = 0.58f),
                            0.22f to Color.Transparent,
                            0.62f to Color.Transparent,
                            0.82f to surface.copy(alpha = 0.42f),
                            1f to surface,
                        ),
                    ),
                )
                Row(
                    Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(start = 18.dp, end = 10.dp, top = 42.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(song.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            song.artist, color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { onOpenArtist(song.artistId, song.artist) },
                        )
                    }
                    DetailsActions(liked, onToggleLike, { onOpenArtist(song.artistId, song.artist) }, Color.White, 32)
                }
            }
        }
        if (clip == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(song.title, color = DesktopForeground, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        song.artist, color = DesktopSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { onOpenArtist(song.artistId, song.artist) },
                    )
                }
                DetailsActions(liked, onToggleLike, { onOpenArtist(song.artistId, song.artist) }, DesktopSecondary, 34)
            }
        }
        LyricsPreviewCard(lyrics, lyricsLoading, position, onShowLyrics, lyricsCardColor)
        ArtistOverviewCard(
            artistName = artistPage?.name?.takeIf(String::isNotBlank) ?: song.artist,
            artistImage = artistPage?.thumbnailUrl,
            about = artistPage?.description,
            audience = artistPage?.monthlyListenerCount?.takeIf(String::isNotBlank) ?: artistPage?.subscriberCountText?.takeIf(String::isNotBlank),
            loading = artistLoading,
            tile = tile,
            onOpenArtist = { onOpenArtist(song.artistId ?: song.artists.firstOrNull()?.browseId, song.artist) },
        )
        CreditsPreviewCard(song.artists.ifEmpty { listOf(ArtistRef(song.artist, song.artistId)) }, tile, onOpenArtist)
        Column(Modifier.fillMaxWidth().clip(shape).background(tile).padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Next in queue", color = DesktopForeground, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                PanelTextAction("Open queue", onShowQueue)
            }
            Spacer(Modifier.height(14.dp))
            if (upcoming.isEmpty()) {
                Text("Nothing up next", color = DesktopSecondary, fontSize = 13.sp)
            } else {
                upcoming.forEach { (index, next) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).clickable { onPlayQueueIndex(index) }.padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        DesktopArtwork(next.thumbnailUrl, Modifier.size(47.dp).clip(RoundedCornerShape(4.dp)), px = 160)
                        Column(Modifier.weight(1f)) {
                            Text(next.title, color = DesktopForeground, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(next.artist, color = DesktopSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun DetailsActions(liked: Boolean, onToggleLike: (() -> Unit)?, onArtist: () -> Unit, tint: Color, size: Int) {
    if (onToggleLike != null) {
        DesktopToolbarButton(onClick = onToggleLike, size = size.dp) {
            Icon(
                if (liked) DesktopIcons.Player.LikeFilled else DesktopIcons.Player.Like,
                if (liked) "Remove from liked" else "Add to liked",
                tint = if (liked) DesktopAccent else tint,
                modifier = Modifier.size(19.dp),
            )
        }
    }
    DesktopToolbarButton(onClick = onArtist, size = size.dp) {
        Icon(DesktopIcons.Status.Info, "Artist details", tint = tint, modifier = Modifier.size(19.dp))
    }
}

private const val LYRICS_PREVIEW_MOTION_MS = 400
private const val LYRICS_PREVIEW_EXIT_MS = 220

/** The full lyrics view's handover curve. */
private val LYRICS_PREVIEW_EASING = CubicBezierEasing(0.41f, 0f, 0.12f, 0.99f)

/** The current line and the next two; gaps are never previewed as verses (Revived). */
internal fun detailsLyricWindow(lyrics: List<LyricLine>?, positionMs: Long): List<LyricLine> {
    val lines = lyrics.orEmpty().filter { !it.isGap && it.text.isNotBlank() }
    if (lines.isEmpty()) return emptyList()
    val index = lines.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0)
    return lines.drop(index).take(3)
}

@Composable
private fun LyricsPreviewCard(
    lyrics: List<LyricLine>?,
    loading: Boolean,
    position: PlaybackPosition,
    onShowLyrics: () -> Unit,
    cardColor: Color,
) {
    val lyricsBlur by DesktopPlayerSettings.lyricsBlur.collectAsState()
    val reduceAnimation by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val motionMs = if (reduceAnimation) 0 else LYRICS_PREVIEW_MOTION_MS
    val exitMs = if (reduceAnimation) 0 else LYRICS_PREVIEW_EXIT_MS
    val lines = detailsLyricWindow(lyrics, position.positionMs)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(cardColor).clickable(onClick = onShowLyrics).padding(17.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Lyrics preview", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
            PanelTextAction("Show more", onShowLyrics, Color.White)
        }
        Spacer(Modifier.height(13.dp))
        if (lines.isEmpty()) {
            Text(if (loading) "Loading lyrics…" else "Lyrics aren't available for this track", fontSize = 14.sp, color = Color.White.copy(alpha = 0.78f))
        } else {
            Box(Modifier.fillMaxWidth()) {
                AnimatedContent(
                    targetState = lines.map { it.text },
                    transitionSpec = {
                        (fadeIn(tween(motionMs, easing = LYRICS_PREVIEW_EASING)) +
                            slideInVertically(tween(motionMs, easing = LYRICS_PREVIEW_EASING)) { height -> height / 4 }) togetherWith
                            (fadeOut(tween(exitMs, easing = LYRICS_PREVIEW_EASING)) +
                                slideOutVertically(tween(exitMs, easing = LYRICS_PREVIEW_EASING)) { height -> -height / 6 })
                    },
                    label = "lyricsPreviewMotion",
                ) { visibleLines ->
                    Column {
                        visibleLines.forEachIndexed { i, line ->
                            // The full lyrics' settle: the sung line crisp, the next ones softer.
                            val lineBlur by animateDpAsState(if (!lyricsBlur || i == 0) 0.dp else 1.dp, tween(motionMs, easing = LYRICS_PREVIEW_EASING), label = "lyricsPreviewBlur$i")
                            val lineAlpha by animateFloatAsState(when (i) { 0 -> 1f; 1 -> 0.8f; else -> 0.7f }, tween(motionMs, easing = LYRICS_PREVIEW_EASING), label = "lyricsPreviewAlpha$i")
                            val lineScale by animateFloatAsState(if (i == 0) 1f else 0.98f, tween(motionMs, easing = LYRICS_PREVIEW_EASING), label = "lyricsPreviewScale$i")
                            Text(
                                line, color = Color.White, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .graphicsLayer {
                                        alpha = lineAlpha
                                        scaleX = lineScale
                                        scaleY = lineScale
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                    }
                                    .blur(lineBlur, BlurredEdgeTreatment.Unbounded)
                                    .padding(bottom = 7.dp),
                            )
                        }
                    }
                }
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(0f to Color.Transparent, 0.58f to Color.Transparent, 0.82f to cardColor.copy(alpha = 0.58f), 1f to cardColor),
                    ),
                )
            }
        }
    }
}

@Composable
private fun ArtistOverviewCard(
    artistName: String,
    artistImage: String?,
    about: String?,
    audience: String?,
    loading: Boolean,
    tile: Color,
    onOpenArtist: () -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(tile)) {
        Box(Modifier.fillMaxWidth().height(170.dp).clip(shape).clickable(onClick = onOpenArtist)) {
            DesktopArtwork(artistImage, Modifier.fillMaxSize(), px = 700)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.58f), Color.Transparent, Color.Black.copy(alpha = 0.12f)))))
            Text("About the artist", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopStart).padding(15.dp))
        }
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(artistName, color = DesktopForeground, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                PanelTextAction("View artist", onOpenArtist)
            }
            if (audience != null) Text(audience, color = DesktopSecondary, fontSize = 12.sp)
            val description = about?.takeIf(String::isNotBlank)
            Text(
                description ?: if (loading) "Loading artist info…" else "View this artist on YouTube Music",
                color = DesktopSecondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 4, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CreditsPreviewCard(artists: List<ArtistRef>, tile: Color, onOpenArtist: (String?, String) -> Unit) {
    var expanded by remember(artists) { mutableStateOf(false) }
    val unique = artists.filter { it.name.isNotBlank() }.distinctBy { it.name.trim().lowercase() }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(tile).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Credits", color = DesktopForeground, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (unique.size > 2) PanelTextAction(if (expanded) "Show less" else "Show all", { expanded = !expanded })
        }
        unique.take(if (expanded) unique.size else 2).forEachIndexed { index, artist ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpenArtist(artist.browseId, artist.name) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(artist.name, color = DesktopForeground, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (index == 0) "Main artist" else "Featured artist", color = DesktopSecondary, fontSize = 11.sp)
                }
                Icon(DesktopIcons.Navigation.ChevronRight, "View artist", tint = DesktopSecondary, modifier = Modifier.size(19.dp))
            }
        }
    }
}

/** The lyrics card: a neutral grey tinted by the cover's hue, never replaced by it (Revived). */
internal fun lyricsPreviewSurfaceColor(artworkPalette: DesktopArtworkPalette, dark: Boolean): Color {
    val base = if (dark) Color(0xFF393939) else Color(0xFFE5E9F0)
    val source = if (artworkPalette == DesktopArtworkPalette.Default) Color(0xFF808080) else artworkPalette.primary
    return tintSurfaceFromArtwork(base, source, if (dark) 0.28f else 0.22f)
}

internal fun tintSurfaceFromArtwork(base: Color, source: Color, amount: Float): Color {
    val average = (source.red + source.green + source.blue) / 3f
    return Color(
        red = (base.red + (source.red - average) * amount).coerceIn(0f, 1f),
        green = (base.green + (source.green - average) * amount).coerceIn(0f, 1f),
        blue = (base.blue + (source.blue - average) * amount).coerceIn(0f, 1f),
    )
}

@Composable
private fun PanelTextAction(label: String, onClick: () -> Unit, tint: Color = DesktopSecondary) {
    Text(
        text = label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint,
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 5.dp, vertical = 5.dp),
    )
}
