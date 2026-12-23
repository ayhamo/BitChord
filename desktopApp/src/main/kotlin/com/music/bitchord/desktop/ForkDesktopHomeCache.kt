package com.music.bitchord.desktop

import com.music.bitchord.data.model.ForkHomeChips
import com.music.bitchord.data.model.ForkNavButton
import com.music.bitchord.data.model.ForkPlayAll
import com.music.bitchord.data.model.ForkShelfKind
import com.music.bitchord.data.model.ForkShelfStyle
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.ShelfLayout
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.HexFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Fork: Home's first page kept on disk so the next start draws it at once (Desktop Revived v1.10.1
 * `DesktopHomeCache.kt`). While YouTube's feed is still loading, Home shows the page saved last time
 * for the same account ([ForkDesktopHome.present]); the first fresh page replaces it whole and is
 * saved in its place.
 *
 * Only the YouTube section is kept. The Navidrome shelves come from the owner's own server (artwork
 * URLs there are signed per request, see `NavidromeRepository.withLogin`) and Spotify's mixes need its
 * sign-in; both already load on their own beside the feed ([ForkDesktopHome.load]).
 *
 * What is written is Revived's bounded subset: at most [MAX_SHELVES] shelves of [MAX_ITEMS] cards,
 * [MAX_BYTES] in all, plus the fork's per-shelf layout ([ForkShelfStyle]) so a cached Speed dial or
 * card shelf is drawn as the fresh one will be (no jump when it is replaced). No session cookie,
 * visitor id or continuation token is stored, nor the chips and their params. A shelf's own browse
 * params are kept (its "See all" `moreParams`, its buttons' and its Play all's params): they are the
 * public navigation parameters YouTube sends every listener of that shelf, needed for those links to
 * work from the saved page. A URL carrying anything that looks like a credential in its query is
 * dropped ([withoutCredentials]). The account is recorded only as a SHA-256 of `DesktopApp`'s Home
 * identity (`"<signed in>/<account id>"`) joined with the active brand/profile channel
 * ([cacheIdentity]), and a page saved for one account or channel is never shown for another.
 *
 * The file sits in its own [FOLDER] under the media cache: as a loose file there it was a candidate
 * for `DesktopMediaCache.trim()`'s least-recently-used eviction (audit 2026-11-28), which only
 * looks at the folder's top-level files. "Reset all app data" empties the folder
 * (ForkSettingsReset.CACHE_FOLDERS).
 *
 * A chip's Home (ForkHomeChips) is neither shown from nor written to the cache: it is not the page a
 * start opens on.
 */
internal object ForkDesktopHomeCache {

    internal const val FOLDER = "home"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file: Path get() = DesktopMediaCache.directory.resolve(FOLDER).resolve("home-v1.json")

    /** The saved page for the identity Home is loading now, or null (none, another account, or read failed). */
    val cached = MutableStateFlow<List<HomeShelf>?>(null)
    private var current: String? = null
    private var currentKey: String? = null
    private var reading: Job? = null

    /**
     * `DesktopApp`'s Home identity (signed in / account) with the brand or profile channel in use:
     * one Google account can switch between its own channel and brand channels
     * (`DesktopAccounts.activeProfileId`), each with its own Home, and `DesktopApp`'s identity
     * leaves the channel out, so one channel's saved page was shown for another (audit 2026-11-28).
     */
    internal fun cacheIdentity(identity: String, profileId: String?): String =
        if (profileId.isNullOrBlank()) identity else "$identity/profile:$profileId"

    /**
     * Called as Home starts loading for [identity]: forgets the page of any other identity at once
     * and reads this one's off the UI thread.
     */
    @Synchronized
    fun prime(identity: String?) {
        reading?.cancel()
        val key = identity?.let { cacheIdentity(it, runCatching { DesktopAccounts.activeProfileId() }.getOrNull()) }
        if (key != currentKey) cached.value = null
        current = identity
        currentKey = key
        if (key == null) return
        reading = scope.launch {
            val page = read(file, key)
            synchronized(this@ForkDesktopHomeCache) { if (currentKey == key) cached.value = page.takeIf { it.isNotEmpty() } }
        }
    }

    /**
     * Saves YouTube's first page of Home for [identity]; skipped for a chip's Home. Saved under the
     * channel [prime] saw for that load, so a channel switched while the page loaded does not get
     * the old channel's page.
     */
    @Synchronized
    fun save(identity: String?, shelves: List<HomeShelf>) {
        if (identity == null || ForkHomeChips.selected.value != null || shelves.none { it.items.isNotEmpty() }) return
        val key = currentKey?.takeIf { identity == current } ?: return
        scope.launch { write(file, key, shelves) }
    }

    /** SHA-256 of [identity], length-prefixed as Revived's `Identity.fingerprint()`. */
    internal fun fingerprint(identity: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("${identity.length}:$identity".toByteArray()))

    internal fun read(path: Path, identity: String): List<HomeShelf> = runCatching {
        val content = Files.newInputStream(path).use { it.readNBytes(MAX_BYTES + 1) }
        if (content.size > MAX_BYTES) return emptyList()
        val saved = json.decodeFromString<Envelope>(content.decodeToString())
        if (saved.version != VERSION || saved.identity != fingerprint(identity)) return emptyList()
        saved.shelves.take(MAX_SHELVES).map { it.toShelf() }.filter { it.items.isNotEmpty() }
    }.getOrDefault(emptyList())

    internal fun write(path: Path, identity: String, shelves: List<HomeShelf>) {
        runCatching {
            val envelope = Envelope(VERSION, fingerprint(identity), shelves.filter { it.items.isNotEmpty() }.take(MAX_SHELVES).map(::fromShelf))
            val bytes = json.encodeToString(Envelope.serializer(), envelope).encodeToByteArray()
            if (bytes.size > MAX_BYTES) return
            Files.createDirectories(path.parent)
            val partial = Files.createTempFile(path.parent, ".home-", ".tmp")
            try {
                Files.write(partial, bytes)
                Files.move(partial, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(partial)
            }
        }.onFailure { DesktopTrackLog.log("home cache: not saved: ${it.javaClass.simpleName}") }
    }

    /** Query parameter names that carry a login: Subsonic's `u`/`t`/`s`/`p`, and the usual token names. */
    private val CREDENTIAL_PARAMS = setOf(
        "u", "t", "s", "p", "token", "access_token", "auth", "authorization", "key", "apikey", "api_key",
        "password", "pass", "cookie", "session", "sessionid", "sid", "jwt",
    )

    /** [url], or null when it is not plain http(s) or its query names a credential. */
    internal fun withoutCredentials(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.rawUserInfo != null) return null
        val names = uri.rawQuery.orEmpty().split('&').map { it.substringBefore('=').lowercase() }
        return url.takeIf { names.none { it in CREDENTIAL_PARAMS } }
    }

    private fun fromShelf(shelf: HomeShelf): Shelf {
        val items = shelf.items.take(MAX_ITEMS)
        return Shelf(
            shelf.title, shelf.subtitle, shelf.moreBrowseId, shelf.moreParams, shelf.layout,
            items.map { Item(it.title, it.subtitle, withoutCredentials(it.thumbnailUrl), it.videoId, it.browseId, it.isVideo) },
            shelf.fork?.let { style ->
                Style(
                    style.kind, style.rows, withoutCredentials(style.headerThumbnailUrl), style.headerBrowseId,
                    style.playAll?.let { PlayAll(it.videoId, it.playlistId, it.params, it.label) },
                    style.buttons.map { Button(it.title, it.browseId, it.params, it.stripeColor, it.icon) },
                    style.descriptions.take(items.size), style.roundItems.filter { it < items.size }.toSet(), style.renderer,
                )
            },
        )
    }

    private fun Shelf.toShelf() = HomeShelf(
        title,
        items.take(MAX_ITEMS).map { ShelfItem(it.title, it.subtitle, it.thumbnailUrl, it.videoId, it.browseId, it.isVideo) },
        subtitle, moreBrowseId, moreParams, layout,
        style?.let { s ->
            ForkShelfStyle(
                s.kind, s.rows, s.headerThumbnailUrl, s.headerBrowseId,
                s.playAll?.let { ForkPlayAll(it.videoId, it.playlistId, it.params, it.label) },
                s.buttons.map { ForkNavButton(it.title, it.browseId, it.params, it.stripeColor, it.icon) },
                s.descriptions, s.roundItems, s.renderer,
            )
        },
    )

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Envelope(val version: Int, val identity: String, val shelves: List<Shelf>)

    @Serializable
    private data class Shelf(
        val title: String, val subtitle: String, val moreBrowseId: String?, val moreParams: String?,
        val layout: ShelfLayout, val items: List<Item>, val style: Style? = null,
    )

    @Serializable
    private data class Item(
        val title: String, val subtitle: String, val thumbnailUrl: String?,
        val videoId: String?, val browseId: String?, val isVideo: Boolean,
    )

    @Serializable
    private data class Style(
        val kind: ForkShelfKind, val rows: Int, val headerThumbnailUrl: String?, val headerBrowseId: String?,
        val playAll: PlayAll?, val buttons: List<Button>, val descriptions: List<String>, val roundItems: Set<Int>,
        val renderer: String,
    )

    @Serializable
    private data class PlayAll(val videoId: String?, val playlistId: String?, val params: String?, val label: String)

    @Serializable
    private data class Button(val title: String, val browseId: String, val params: String?, val stripeColor: Long?, val icon: String?)

    private const val VERSION = 1
    internal const val MAX_BYTES = 384 * 1024
    internal const val MAX_SHELVES = 8
    internal const val MAX_ITEMS = 16
}
