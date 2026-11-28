package com.music.bitchord.desktop

import com.music.bitchord.data.model.ForkPlayAll
import com.music.bitchord.data.model.ForkShelfKind
import com.music.bitchord.data.model.ForkShelfStyle
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.ShelfLayout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ForkDesktopHomeCache (Desktop Revived v1.10.1 DesktopHomeCache): bounded, per account, no credentials. */
class ForkDesktopHomeCacheTest {
    private val dir = Files.createTempDirectory("home-cache-test")
    private val file = dir.resolve("home-v1.json")

    private fun shelf(title: String, items: Int = 3, thumb: String? = "https://lh3.googleusercontent.com/abc=w120-h120") = HomeShelf(
        title,
        List(items) { ShelfItem("$title $it", "sub", thumb, "vid$it", null) },
        moreBrowseId = "FEmusic_more", layout = ShelfLayout.LIST,
        fork = ForkShelfStyle(ForkShelfKind.LIST, rows = 4, playAll = ForkPlayAll(playlistId = "RDAMPL"), descriptions = List(items) { "d$it" }, roundItems = setOf(0, items + 5)),
    )

    @Test fun `a saved page reads back for the same account, with its layout`() {
        val page = listOf(shelf("Quick picks"), shelf("Mixed for you"))
        ForkDesktopHomeCache.write(file, "true/acc1", page)
        val back = ForkDesktopHomeCache.read(file, "true/acc1")
        assertEquals(page.map { it.copy(fork = it.fork!!.copy(roundItems = setOf(0))) }, back)
    }

    @Test fun `another account or signed out never sees it`() {
        ForkDesktopHomeCache.write(file, "true/acc1", listOf(shelf("Quick picks")))
        assertTrue(ForkDesktopHomeCache.read(file, "true/acc2").isEmpty())
        assertTrue(ForkDesktopHomeCache.read(file, "false/acc1").isEmpty())
    }

    @Test fun `the account is stored hashed, not in plain`() {
        ForkDesktopHomeCache.write(file, "true/my-account-id", listOf(shelf("Quick picks")))
        assertFalse(Files.readString(file).contains("my-account-id"))
    }

    @Test fun `bounded to Revived's shelves and cards`() {
        ForkDesktopHomeCache.write(file, "id", List(12) { shelf("S$it", items = 30) })
        val back = ForkDesktopHomeCache.read(file, "id")
        assertEquals(ForkDesktopHomeCache.MAX_SHELVES, back.size)
        assertTrue(back.all { it.items.size == ForkDesktopHomeCache.MAX_ITEMS && it.fork!!.descriptions.size == ForkDesktopHomeCache.MAX_ITEMS })
    }

    @Test fun `a URL carrying a login is not written`() {
        assertNull(ForkDesktopHomeCache.withoutCredentials("https://music.example/rest/getCoverArt?id=1&u=me&t=abc&s=salt"))
        assertNull(ForkDesktopHomeCache.withoutCredentials("https://x.example/a.jpg?access_token=secret"))
        assertNull(ForkDesktopHomeCache.withoutCredentials("https://user:pw@x.example/a.jpg"))
        assertNull(ForkDesktopHomeCache.withoutCredentials("file:///C:/a.jpg"))
        val yt = "https://i.ytimg.com/vi/abc/hqdefault.jpg?sqp=xyz&rs=AOn4"
        assertEquals(yt, ForkDesktopHomeCache.withoutCredentials(yt))
        ForkDesktopHomeCache.write(file, "id", listOf(shelf("Navidrome", thumb = "https://nd.example/rest/getCoverArt?id=1&u=me&t=tok&s=salt")))
        val text = Files.readString(file)
        assertFalse(text.contains("tok") || text.contains("u=me"))
    }

    @Test fun `one account's brand channels each have their own page`() {
        val own = ForkDesktopHomeCache.cacheIdentity("true/acc1", null)
        val brand = ForkDesktopHomeCache.cacheIdentity("true/acc1", "UCbrand")
        assertEquals("true/acc1", own)
        assertEquals("true/acc1", ForkDesktopHomeCache.cacheIdentity("true/acc1", " "))
        assertFalse(own == brand)
        ForkDesktopHomeCache.write(file, brand, listOf(shelf("Brand picks")))
        assertTrue(ForkDesktopHomeCache.read(file, own).isEmpty())
        assertTrue(ForkDesktopHomeCache.read(file, ForkDesktopHomeCache.cacheIdentity("true/acc1", "UCother")).isEmpty())
        assertEquals(listOf("Brand picks"), ForkDesktopHomeCache.read(file, brand).map { it.title })
    }

    @Test fun `the page lives in its own folder, out of the media cache trim's top-level files`() {
        // DesktopMediaCache.trim() and clear() list only the cache folder's regular files.
        assertEquals("home", ForkDesktopHomeCache.FOLDER)
        assertTrue(ForkDesktopHomeCache.FOLDER in ForkSettingsReset.CACHE_FOLDERS)
        val nested = dir.resolve(ForkDesktopHomeCache.FOLDER).resolve("home-v1.json")
        ForkDesktopHomeCache.write(nested, "id", listOf(shelf("Quick picks")))
        assertTrue(Files.isRegularFile(nested))
        val topLevel = Files.list(dir).use { s -> s.filter(Files::isRegularFile).toList() }
        assertFalse(nested in topLevel)
    }

    @Test fun `an empty, oversized or foreign file reads as nothing`() {
        assertTrue(ForkDesktopHomeCache.read(dir.resolve("missing.json"), "id").isEmpty())
        Files.writeString(file, "{not json")
        assertTrue(ForkDesktopHomeCache.read(file, "id").isEmpty())
        Files.write(file, ByteArray(ForkDesktopHomeCache.MAX_BYTES + 1) { 'a'.code.toByte() })
        assertTrue(ForkDesktopHomeCache.read(file, "id").isEmpty())
    }
}
