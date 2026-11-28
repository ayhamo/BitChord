package com.music.bitchord.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.youTubeThumbnailFallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fork: large artwork that falls back to the copy the capsule shows, for the Now Playing Details
 * column ([ForkNowPlayingDetails]) and picture in picture ([ForkPipWindow]).
 *
 * Why (PC check 2026-11-28): after "Convert to video" the song's artwork is a YouTube video
 * thumbnail (`i.ytimg.com/vi/<id>/…`). `artworkAt(800)` / `artworkAt(CARD_ART_PX)` turn that into
 * `maxresdefault` / `sddefault`, which many uploads don't have (YouTube answers 404), and
 * [DesktopArtworkCache.load] has no fallback, so both surfaces stayed blank. The capsule asks for
 * [ROW_ART_PX], which keeps the rendition the song came with, and drew fine. The phone gets past
 * the same 404 with its OkHttp interceptor (`YouTubeThumbnailFallback`); here the candidates are
 * tried in order: the large copy, `hqdefault` (every video has it), then the capsule's own URL.
 */
internal object ForkArtworkSource {

    /** The URLs to try for [url] drawn [px] wide, best first, without repeats. */
    fun candidates(url: String?, px: Int): List<String> {
        if (url.isNullOrBlank()) return emptyList()
        val large = url.artworkAt(px)
        return listOfNotNull(
            large,
            large?.let(::youTubeThumbnailFallback),
            url.artworkAt(ROW_ART_PX),
            url,
        ).filter { it.isNotBlank() }.distinct()
    }

    /**
     * The size to hand `rememberFullArtworkBlurImage` (PiP's blurred backdrop). That loader asks
     * Coil for `url.artworkAt(px)` with no fallback, so at [CARD_ART_PX] a converted video asked
     * for `maxresdefault` and the backdrop stayed blank where it 404s (PC check 2026-11-28). The
     * blur decodes a 128 px copy anyway; at [ROW_ART_PX] a YouTube thumbnail comes back down to
     * `hqdefault`, which every video has, and a cover is asked at 160 px.
     */
    const val BLUR_PX = ROW_ART_PX

    /** The first of [candidates] that loads, or null. */
    suspend fun load(url: String?, px: Int): ImageBitmap? {
        for (candidate in candidates(url, px)) {
            DesktopArtworkCache.load(candidate)?.let { return it }
        }
        return null
    }
}

/** [DesktopArtwork], loading through [ForkArtworkSource] so a missing large rendition falls back. */
@Composable
internal fun ForkFallbackArtwork(
    url: String?,
    modifier: Modifier = Modifier,
    px: Int,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val bitmap by produceState<ImageBitmap?>(null, url, px) {
        value = withContext(Dispatchers.IO) { ForkArtworkSource.load(url, px) }
    }
    val image = bitmap
    if (image == null) {
        Box(modifier.background(Color(0xFF2B2B35)))
    } else {
        Image(BitmapPainter(image), contentDescription, modifier, contentScale = contentScale)
    }
}
