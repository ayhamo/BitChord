package com.music.bitchord.desktop

import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.data.model.artworkAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ForkArtworkSourceTest {

    @Test
    fun `a converted video's large artwork falls back to hqdefault and then the capsule's copy`() {
        val thumb = "https://i.ytimg.com/vi/abc123/hq720.jpg?sqp=xyz&rs=sig"
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/abc123/maxresdefault.jpg",
                "https://i.ytimg.com/vi/abc123/hqdefault.jpg",
                thumb, // hqdefault is also the capsule's ROW_ART_PX copy; last, the URL as stored
            ),
            ForkArtworkSource.candidates(thumb, 800),
        )
        assertEquals(
            listOf("https://i.ytimg.com/vi/abc123/sddefault.jpg", "https://i.ytimg.com/vi/abc123/hqdefault.jpg"),
            ForkArtworkSource.candidates("https://i.ytimg.com/vi/abc123/hqdefault.jpg", 300),
        )
    }

    @Test
    fun `a song cover is asked at its size first`() {
        val cover = "https://lh3.googleusercontent.com/abc=w60-h60-l90-rj"
        val candidates = ForkArtworkSource.candidates(cover, CARD_ART_PX)
        assertEquals("https://lh3.googleusercontent.com/abc=w480-h480-l90-rj", candidates.first())
        assertTrue(candidates.size == candidates.distinct().size)
    }

    @Test
    fun `the blurred backdrop asks for a thumbnail every video has`() {
        val id = "https://i.ytimg.com/vi/abc123/"
        assertEquals(id + "hqdefault.jpg", (id + "maxresdefault.jpg").artworkAt(ForkArtworkSource.BLUR_PX))
        assertEquals(id + "hqdefault.jpg", (id + "sddefault.jpg").artworkAt(ForkArtworkSource.BLUR_PX))
        assertEquals(id + "hqdefault.jpg", (id + "hqdefault.jpg").artworkAt(ForkArtworkSource.BLUR_PX))
    }

    @Test
    fun `nothing to try without a url`() {
        assertEquals(emptyList(), ForkArtworkSource.candidates(null, 800))
        assertEquals(emptyList(), ForkArtworkSource.candidates(" ", 800))
    }
}
