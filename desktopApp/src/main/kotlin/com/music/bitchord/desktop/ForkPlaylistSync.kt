package com.music.bitchord.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.spotify.SPOTIFY_PAGE_PREFIX
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Fork: "Keep playlists updated", the phone's `PlaylistSync` on the desktop. Keeps the YouTube
 * playlists downloaded whole ("Download all") in step with their online copies while the setting
 * is on.
 *
 * Copied from the phone rule by rule:
 * - Only ever adds. A track the listener deleted is still named by its playlist's record, so it
 *   does not come back; a track removed online keeps its file, and only leaves the record (so it
 *   would be fetched again if it were added back).
 * - What is new is worked out fresh on every check and recorded only once it has been dealt with,
 *   so a check cut short (the app closed, a page failing) leaves the rest new for the next one.
 * - Only YouTube playlists: not albums, not Spotify's (no YouTube copy to compare) and not the
 *   server's, whose kept playlists already follow the server by themselves
 *   (`NavidromeOffline.syncPlaylists`, on every Home load).
 * - More than [ASK_ABOVE] new tracks in one playlist are asked about first.
 * - The schedule: twice a day, a check when the switch goes on, and on launch a catch-up when the
 *   last complete check is over [CATCH_UP_MILLIS] old.
 *
 * The phone's WorkManager job, Wi-Fi and battery rules and notifications have no PC counterpart:
 * the schedule is a loop in this process, the ask is a card over the window ([AskHost]) and the
 * "Added to …" message is a [ForkNotice]. Offline mode, switched on, holds the check back.
 *
 * The record (`bitchord/fork_playlist_sync.json` in the data folder) is this file's own: the PC's
 * downloads list keeps loose tracks, and only the 200 newest. A record is dropped once every file
 * downloaded for it is gone (the phone's `forgetCollection`, for "a record whose files are
 * already gone"): files deleted one by one, or outside the app, can empty a playlist without
 * anybody asking for it to be forgotten, and a playlist whose files were all deleted is not one to
 * keep refilling. A page's or card's "Delete download" forgets its record at once ([forget]).
 */
internal object ForkPlaylistSync {

    private const val KEY_ENABLED = "sync_downloaded_playlists"
    private const val KEY_LAST_CHECK = "playlist_sync_last_complete_check"

    /** The phone's period, without Android's flex. */
    private const val PERIOD_MILLIS = 12L * 60 * 60 * 1000

    /** How stale the last whole check may be when the app starts. */
    private const val CATCH_UP_MILLIS = 6L * 60 * 60 * 1000

    /** How often the loop looks at the clock; the checks themselves are [PERIOD_MILLIS] apart. */
    private const val TICK_MILLIS = 15L * 60 * 1000

    /**
     * The longest a check waits on one playlist's downloads. It holds [running] meanwhile, so a
     * download that never settles would otherwise block every later check for the rest of the run;
     * the tracks still unsettled then count as not handled and stay new for the next check.
     */
    private const val DOWNLOAD_WAIT_MILLIS = 2L * 60 * 60 * 1000

    /**
     * The longest one whole check may hold [running], downloads included. The per-playlist wait
     * alone let a check with several busy playlists hold it for hours each, with an approved
     * "Download" waiting behind it; what is left unsettled stays new for the next check.
     */
    private const val CHECK_DEADLINE_MILLIS = DOWNLOAD_WAIT_MILLIS

    /** A check that could read nothing (offline, no network) is tried again after this, not after [PERIOD_MILLIS]. */
    private const val NOTHING_READ_RETRY_MILLIS = 30L * 60 * 1000

    /** After launch, before the first look: the window's startup check of the downloads goes first. */
    private const val FIRST_LOOK_MILLIS = 90_000L

    /** The most one playlist may fetch without being asked; about 1.7 GB of lossless. */
    internal const val ASK_ABOVE = 50

    /** Between requests for pages and for playlists: none of this is in a hurry. */
    private const val PAUSE_MILLIS = 400L

    data class Record(
        /** The id YouTube answers to, with its `VL`. */
        val id: String,
        val title: String,
        val subtitle: String,
        val thumbnailUrl: String?,
        /** Every track the record names, in the playlist's order as last seen. */
        val videoIds: List<String>,
        /** The files downloaded for it, by track, so "every file is gone" can be told. */
        val files: Map<String, String> = emptyMap(),
        /**
         * False for an album downloaded whole (the phone's record of releases downloaded whole):
         * never checked for new tracks, only there so a playlist's "Delete download" leaves the
         * tracks the album also holds ([keptByOthers]). Without it, deleting a playlist deleted
         * the shared tracks out of a downloaded album.
         */
        val followed: Boolean = true,
    )

    private val persistence = DesktopPersistence()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val file: File by lazy {
        // The app's data folder rather than a cache, as [ForkQueues] and [ForkOffline] keep theirs.
        val base = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "${System.getProperty("user.home")}/.local/share"
        File(base, "bitchord/fork_playlist_sync.json")
    }

    private val _enabled = MutableStateFlow(persistence.boolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val records = MutableStateFlow<Map<String, Record>>(emptyMap())
    @Volatile private var loaded = false

    /** Playlists waiting for a yes, with how many new tracks each has. */
    private val _asks = MutableStateFlow<Map<String, Pair<String, Int>>>(emptyMap())

    /** One check at a time, however many of the triggers fire together. */
    private val running = Mutex()
    private val writeLock = Mutex()
    @Volatile private var lastAttempt = 0L

    /**
     * The tracks a check is downloading for each playlist right now. They are not in its record
     * until they have settled, so "Delete download" during a sync used to leave them downloading
     * and on disk with nothing following them ([inFlightOf]).
     */
    private val inFlight = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        persistence.saveBoolean(KEY_ENABLED, on)
        if (!on) _asks.value = emptyMap()
    }

    /**
     * Starts the schedule. Off, it only waits on the switch: a setting that defaults to off
     * costs a launch nothing.
     */
    fun install() {
        // Files that finish for a recorded track are noted, for the "every file is gone" rule.
        scope.launch {
            DesktopDownloadQueue.finished.collect { saved ->
                val path = saved.localPath ?: return@collect
                // Loaded first: a download carried over from the last session can finish before
                // anything else has read the record, and would otherwise go unnoted.
                ensureLoaded()
                var changed = false
                records.update { current ->
                    current.mapValues { (_, record) ->
                        if (saved.videoId in record.videoIds && record.files[saved.videoId] != path) {
                            changed = true
                            record.copy(files = record.files + (saved.videoId to path))
                        } else {
                            record
                        }
                    }
                }
                if (changed) persist()
            }
        }
        // Switched on: a check now, as the phone queues one.
        scope.launch {
            enabled.drop(1).collect { on -> if (on) launch { runCheck() } }
        }
        scope.launch {
            delay(FIRST_LOOK_MILLIS)
            var first = true
            while (true) {
                if (enabled.value) {
                    val now = System.currentTimeMillis()
                    val sinceComplete = now - (persistence.string(KEY_LAST_CHECK, "0").toLongOrNull() ?: 0L)
                    // A check that failed partway is due again after a period, not on every tick:
                    // the next launch's catch-up is the phone's early retry.
                    if (checkDue(first, sinceComplete, now - lastAttempt)) runCheck()
                }
                first = false
                delay(TICK_MILLIS)
            }
        }
    }

    /**
     * Records a playlist downloaded whole, the phone's `Downloads.rememberCollection`: [songs] are
     * what was asked for, merged with what was asked before (a playlist fetched in pages can be
     * downloaded twice from two depths of it), the new order leading. Anything but a YouTube
     * playlist is left alone.
     *
     * The record's files also take in the tracks already downloaded before this "Download all"
     * (the window's downloads list, files still on disk): [DesktopDownloadQueue.finished] only
     * notes the ones finishing from now on, so deleting the few new files used to leave none noted,
     * the playlist was unfollowed as "every file is gone", and [keptByOthers] stopped guarding the
     * rest.
     */
    fun remember(browseId: String, type: BrowseType, title: String, subtitle: String, thumbnailUrl: String?, songs: List<Song>) {
        val followed = type == BrowseType.PLAYLIST
        if (!followed && type != BrowseType.ALBUM) return
        // An album is recorded too, unfollowed: only so another release's delete leaves its tracks.
        val id = (if (followed) syncableBrowseId(browseId) else browseId.takeIf(String::isNotBlank)) ?: return
        val ids = songs.filterNot { it.videoId.isBlank() }.map { it.videoId }.distinct()
        if (ids.isEmpty()) return
        scope.launch {
            ensureLoaded()
            val idSet = ids.toHashSet()
            val onDisk = downloadedFiles().filterKeys { it in idSet }
            records.update { current ->
                val existing = current[id]
                current + (
                    id to Record(
                        id = id,
                        title = title.ifBlank { existing?.title.orEmpty() },
                        subtitle = subtitle,
                        thumbnailUrl = thumbnailUrl ?: existing?.thumbnailUrl,
                        videoIds = (ids + existing?.videoIds.orEmpty()).distinct(),
                        files = onDisk + existing?.files.orEmpty(),
                        followed = followed || existing?.followed == true,
                    )
                )
            }
            persist()
        }
    }

    /** Every record, by its key, for Downloads > Playlists ([ForkDownloadedPlaylists]); [load] first. */
    val recorded: StateFlow<Map<String, Record>> get() = records

    /** Reads the record file if nothing has yet ([recorded] is empty until then). */
    fun load() {
        scope.launch { ensureLoaded() }
    }

    /** The tracks the record for [browseId] names; empty when it is not a followed playlist. */
    suspend fun tracksOf(browseId: String): Set<String> {
        val id = recordKey(browseId) ?: return emptySet()
        ensureLoaded()
        return records.value[id]?.videoIds?.toSet().orEmpty()
    }

    /** Fork: the files the record for [browseId] names, by track; empty when it is not a followed playlist. */
    suspend fun filesOf(browseId: String): Map<String, String> {
        val id = recordKey(browseId) ?: return emptyMap()
        ensureLoaded()
        return records.value[id]?.files.orEmpty()
    }

    /**
     * What every record but [browseId]'s names, by track and by file: a release's "Delete download"
     * leaves those, as the phone's `Downloads.tracksOnlyIn` does (one file can answer to two ids).
     */
    suspend fun keptByOthers(browseId: String, trackIds: Set<String> = emptySet()): Pair<Set<String>, Set<String>> {
        ensureLoaded()
        val own = recordKey(browseId)
        val others = records.value.values.filter { it.id != own && !sameRelease(it, browseId, trackIds) }
        return others.flatMapTo(HashSet()) { it.videoIds } to others.flatMapTo(HashSet()) { it.files.values }
    }

    /** The tracks [inFlight] for [browseId]'s playlist: a check is downloading them right now. */
    fun inFlightOf(browseId: String): Set<String> = recordKey(browseId)?.let { inFlight[it] }.orEmpty()

    /**
     * An album record that is the release being deleted under another id (an album answers to its
     * `MPREb_` and its `OLAK5uy_` id): every track it names is among [trackIds]. Counted as one
     * of the others, it kept every one of its own tracks from being deleted. Only when an album is
     * what is being deleted: a playlist holding a whole album must still leave that album's tracks.
     */
    private fun sameRelease(record: Record, browseId: String, trackIds: Set<String>): Boolean =
        !record.followed && ForkCollectionActions.cardType(browseId) == BrowseType.ALBUM &&
            record.videoIds.isNotEmpty() && trackIds.containsAll(record.videoIds)

    /** The key a release's record is under: a playlist's `VL` id, an album's own id. */
    private fun recordKey(browseId: String): String? = syncableBrowseId(browseId) ?: browseId.takeIf(String::isNotBlank)

    /**
     * Stops following [browseId], the phone's `forgetCollection` after "Delete download": a playlist
     * the listener has just removed from the computer is not one to fill again.
     */
    suspend fun forget(browseId: String, trackIds: Set<String> = emptySet()) {
        val id = recordKey(browseId) ?: return
        ensureLoaded()
        val doomed = records.value.values.filter { it.id == id || sameRelease(it, browseId, trackIds) }.map { it.id }
        if (doomed.isEmpty()) return
        records.update { it - doomed.toSet() }
        _asks.update { it - id }
        persist()
    }

    /**
     * The id a check looks at, under the id YouTube answers to (`VL…`), or null for anything
     * without a YouTube playlist behind it: an album (`MP…`), a Spotify playlist and every
     * `local:` page (the server's, the computer's own) carry a `:` or the album prefix.
     */
    internal fun syncableBrowseId(id: String): String? = when {
        id.isBlank() || ':' in id || id.startsWith(SPOTIFY_PAGE_PREFIX) || id.startsWith("MP") || id.startsWith("OLAK5uy_") -> null
        id.startsWith("VL") -> id
        else -> "VL$id"
    }

    // ---- A check ------------------------------------------------------------

    /**
     * Goes through every recorded playlist in turn. Only a check that read every playlist to its
     * end is stamped as complete. [approved] (the ask card's "Download") checks that one playlist
     * only, fetches its batch over [ASK_ABOVE], and waits for a check already running rather than
     * being dropped behind it. It used to approve every record: one "Download" fetched every
     * playlist's big batch, asks never shown and ones answered "Not now" included.
     */
    private suspend fun runCheck(approved: String? = null) {
        if (approved != null) {
            // Said out loud: the "Download" waits behind a check already running, and nothing
            // on screen showed for it until then.
            if (!running.tryLock()) {
                ForkNotice.show(DesktopStrings["playlist_sync_waiting", "Downloads once the playlist check under way is done"])
                running.lock()
            }
        } else if (!running.tryLock()) {
            return
        }
        // Stamped when the check ends, not before it reads: one that could read nothing (offline,
        // no network) used to push the next try a whole period away.
        var readSomething = false
        val deadline = System.currentTimeMillis() + CHECK_DEADLINE_MILLIS
        try {
            ensureLoaded()
            if (ForkOffline.switched.value) {
                DesktopTrackLog.log("playlist sync: offline mode, not checked")
                return
            }
            var whole = true
            for (id in approved?.let { listOf(it) } ?: records.value.keys.toList()) {
                if (!enabled.value) return
                val record = records.value[id] ?: continue
                if (filesAllGone(record)) {
                    DesktopTrackLog.log("playlist sync: every file of '${record.title}' is gone; no longer following it")
                    records.update { it - id }
                    persist()
                    continue
                }
                if (!record.followed) continue // an album downloaded whole: recorded, never checked
                if (System.currentTimeMillis() >= deadline) {
                    whole = false
                    DesktopTrackLog.log("playlist sync: the check ran out of time; the rest waits for the next one")
                    break
                }
                val listing = readWholePlaylist(id)
                if (listing.opened) readSomething = true
                if (!listing.complete) {
                    whole = false
                    DesktopTrackLog.log("playlist sync: '${record.title}' was not read to its end; the rest waits for the next check")
                }
                update(record, listing, approved = id == approved, deadline = deadline)
                delay(PAUSE_MILLIS)
            }
            if (whole && approved == null) persistence.saveString(KEY_LAST_CHECK, System.currentTimeMillis().toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never a retry loop: the next period (or launch) is the next try.
            DesktopTrackLog.log("playlist sync: check failed: ${e.message}")
        } finally {
            if (approved == null) lastAttempt = attemptStamp(System.currentTimeMillis(), readSomething) // one approved playlist doesn't push back everyone's 12 h check
            running.unlock()
        }
    }

    /**
     * When a check that ended at [now] counts as attempted: then, when it read at least one
     * playlist's opening page; otherwise early enough that the next is due [NOTHING_READ_RETRY_MILLIS]
     * later, a back-off rather than a retry loop.
     */
    internal fun attemptStamp(now: Long, readSomething: Boolean): Long =
        if (readSomething) now else now - PERIOD_MILLIS + NOTHING_READ_RETRY_MILLIS

    /** Whether the schedule's tick runs a check: on launch a catch-up, later once a period has gone by both. */
    internal fun checkDue(first: Boolean, sinceComplete: Long, sinceAttempt: Long): Boolean =
        if (first) sinceComplete >= CATCH_UP_MILLIS else sinceComplete >= PERIOD_MILLIS && sinceAttempt >= PERIOD_MILLIS

    private suspend fun update(record: Record, listing: Listing, approved: Boolean, deadline: Long) {
        val known = record.videoIds.toHashSet()
        val fresh = listing.songs.filter { it.videoId !in known }
        if (fresh.isEmpty()) {
            // Nothing written, as on the phone: the record only changes alongside new tracks. The
            // ask goes only when the listing is whole: a failed read (no songs at all) used to
            // clear an ask nobody had answered.
            if (listing.complete) _asks.update { it - record.id }
            return
        }
        if (fresh.size > ASK_ABOVE && !approved) {
            _asks.update { it + (record.id to (record.title to fresh.size)) }
            DesktopTrackLog.log("playlist sync: ${fresh.size} new tracks in '${record.title}', waiting for a yes")
            return
        }
        if (listing.complete || approved) _asks.update { it - record.id }
        // Already on this computer for some other reason: joins the playlist without being fetched again.
        val saved = DesktopAppUiHost.downloaded.value
        val (onDisk, missing) = fresh.partition { it.videoId in saved }
        val cover = listing.cover ?: record.thumbnailUrl?.takeIf { it.startsWith("http") }
        val fetch = missing.map { song ->
            if (song.thumbnailUrl.isNullOrBlank() && cover != null) song.copy(thumbnailUrl = cover) else song
        }
        inFlight[record.id] = fetch.mapTo(HashSet()) { it.videoId }
        val arrived = try {
            downloadNow(fetch, (deadline - System.currentTimeMillis()).coerceAtLeast(0L))
        } finally {
            inFlight.remove(record.id)
        }
        val handled = onDisk.mapTo(HashSet()) { it.videoId } + arrived.handled
        writeRecord(record, listing, handled)
        DesktopTrackLog.log("playlist sync: '${record.title}': ${fresh.size} new, ${arrived.saved} downloaded, ${onDisk.size} already here")
        // Deleted meanwhile ("Delete download"): there is nothing it was added to.
        if (arrived.saved > 0 && records.value[record.id] != null) {
            ForkNotice.show(DesktopStrings.format("playlist_sync_done_title", record.title, arrived.saved, fallback = "Added to %1\$s: %2\$d"))
        }
    }

    /**
     * The listing as the record keeps it ([listing] without what is still to be dealt with, in
     * the playlist's own order: a track left out stays new, so the next check tries it again).
     * Read again first: the record may have gone meanwhile, and writing it back would bring it
     * back from the dead.
     */
    private fun writeRecord(record: Record, listing: Listing, handled: Set<String>) {
        var changed = false
        records.update { current ->
            val now = current[record.id] ?: return@update current
            val known = now.videoIds.toHashSet()
            val seen = listing.songs.filter { it.videoId in known || it.videoId in handled }.map { it.videoId }
            // A listing cut short says nothing about what comes after it, so there the rest of the
            // record stays (the phone drops it, and finds those tracks again as new ones already
            // on the device; here the downloads list may have let them fall out of its 200).
            val order = if (listing.complete) seen else (seen + now.videoIds).distinct()
            if (order == now.videoIds) return@update current
            changed = true
            current + (record.id to now.copy(videoIds = order))
        }
        if (changed) persist()
    }

    private class Batch(val handled: Set<String>, val saved: Int)

    /**
     * Fetches [songs] through the download queue and waits until each has settled, the phone's
     * `Downloads.downloadNow`. Handled are the ones nobody needs to come back to: saved, called
     * off by the listener, or already queued from a click. A track that failed is not among them,
     * so the next check tries it again.
     */
    private suspend fun downloadNow(songs: List<Song>, waitMillis: Long): Batch {
        if (songs.isEmpty()) return Batch(emptySet(), 0)
        val before = DesktopDownloadQueue.active.value
        val alreadyGoing = songs.filter { before[it.videoId]?.state.let { s -> s == DesktopDownloadState.Queued || s is DesktopDownloadState.Running } }
            .mapTo(HashSet()) { it.videoId }
        val ours = songs.filter { it.videoId !in alreadyGoing }
        val savedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        // Undispatched, so it is subscribed before the first enqueue: [DesktopDownloadQueue.finished]
        // replays nothing, and a track already in the media cache can finish almost at once.
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            DesktopDownloadQueue.finished.collect { if (ours.any { s -> s.videoId == it.videoId }) savedIds += it.videoId }
        }
        try {
            DesktopDownloadQueue.enqueueAll(ours)
            val settled = withTimeoutOrNull(minOf(DOWNLOAD_WAIT_MILLIS, waitMillis)) {
                DesktopDownloadQueue.active.first { active ->
                    ours.all { song ->
                        val state = active[song.videoId]?.state
                        state == null || state is DesktopDownloadState.Failed
                    }
                }
            }
            if (settled == null) DesktopTrackLog.log("playlist sync: downloads still unsettled when the check's time ran out; those wait for the next check")
            // The last finished emission can land a moment after its row leaves [active].
            delay(500)
        } finally {
            watcher.cancel()
        }
        val active = DesktopDownloadQueue.active.value
        // Settled and not failed only: a track still queued or running (the wait ran out) stays new.
        val handled = alreadyGoing + ours.filter { active[it.videoId] == null }.map { it.videoId }
        return Batch(handled, savedIds.size)
    }

    /**
     * Every file noted for [record] is gone, and none of its tracks has a download on disk in the
     * window's list either (a record made before [remember] took those in, or a track saved for
     * another reason, still holds the playlist). Without the window's list, its ids stand in.
     */
    private fun filesAllGone(record: Record): Boolean {
        if (record.files.isEmpty() || record.files.values.any { File(it).isFile }) return false
        val ids = record.videoIds.toHashSet()
        val window = ForkCollectionActions.window ?: return DesktopAppUiHost.downloaded.value.none { it in ids }
        // A download with no path is taken as still there: nothing is unfollowed on a guess.
        return window.downloads().none { it.videoId in ids && it.localPath?.let { path -> File(path).isFile } != false }
    }

    /** The window's downloads with a file on disk, by track (empty before the window has lent its list). */
    private fun downloadedFiles(): Map<String, String> =
        ForkCollectionActions.window?.downloads().orEmpty()
            .mapNotNull { song -> song.localPath?.takeIf { File(it).isFile }?.let { song.videoId to it } }
            .toMap()

    // ---- Reading a playlist -------------------------------------------------

    /**
     * @property complete whether this reached the end of the playlist. False when a request
     *   failed; [songs] is then whatever came before it, still worth acting on since a check only
     *   ever adds.
     */
    private class Listing(val songs: List<Song>, val complete: Boolean, val cover: String? = null, val opened: Boolean = true)

    /**
     * Every track in a playlist, however many pages it runs to; the phone's own walk rather than
     * `YtMusicRepository.allSongs`, which stops at a page limit and turns a failed page into a
     * shorter list without saying so. Only the rows a page lists as its own, so YouTube's
     * suggestions are never taken for part of it.
     */
    private suspend fun readWholePlaylist(browseId: String): Listing {
        val opening = YtMusicRepository.browseSongs(browseId).getOrNull() ?: return Listing(emptyList(), complete = false, opened = false)
        val (songs, complete) = walkPages(
            opening.songs,
            opening.continuation,
            more = { token -> YtMusicRepository.moreSongs(token).getOrNull()?.let { it.songs to it.continuation } },
            pause = { delay(PAUSE_MILLIS) },
        )
        return Listing(songs, complete, opening.header?.thumbnailUrl)
    }

    /**
     * The walk itself: [first] and then every page [more] hands back for a token, each track once.
     * Complete only when a page came back with no token. A page with nothing new but a token
     * still attached (a feed looped back on itself, or a page that came back short) stops the walk
     * as incomplete: taken as the end, the record was cut to what had been read and the tracks
     * after it, deleted by the listener, came back as new ones and were downloaded again.
     */
    internal suspend fun walkPages(
        first: List<Song>,
        token: String?,
        more: suspend (String) -> Pair<List<Song>, String?>?,
        pause: suspend () -> Unit = {},
    ): Pair<List<Song>, Boolean> {
        val songs = LinkedHashMap<String, Song>()
        first.forEach { songs.putIfAbsent(it.videoId, it) }
        var next = token
        while (next != null) {
            pause()
            val (pageSongs, pageToken) = more(next) ?: return songs.values.toList() to false
            val before = songs.size
            pageSongs.forEach { songs.putIfAbsent(it.videoId, it) }
            if (songs.size == before) return songs.values.toList() to false
            next = pageToken
        }
        return songs.values.toList() to true
    }

    // ---- The ask --------------------------------------------------------------

    /**
     * The phone's "New songs in X: N · Tap to download" notification, as a card over the window
     * until it is answered. "Download" checks that playlist with the yes (only its own ask goes).
     */
    @Composable
    fun AskHost() {
        val asks by _asks.collectAsState()
        val (id, ask) = asks.entries.firstOrNull()?.toPair() ?: return
        val (title, count) = ask
        Popup(alignment = Alignment.BottomCenter, offset = IntOffset(0, -180)) {
            val shape = RoundedCornerShape(10.dp)
            Row(
                Modifier.widthIn(max = 520.dp).clip(shape).desktopCard(shape).padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    DesktopStrings.format("playlist_sync_ask_title", title, count, fallback = "New songs in %1\$s: %2\$d"),
                    Modifier.weight(1f, fill = false),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = {
                    _asks.update { it - id }
                    scope.launch { runCheck(approved = id) }
                }) { Text(DesktopStrings["download", "Download"], color = DesktopAccent) }
                TextButton(onClick = { _asks.update { it - id } }) {
                    Text(DesktopStrings["not_now", "Not now"], color = DesktopSecondary)
                }
            }
        }
    }

    // ---- The record on disk ---------------------------------------------------

    private suspend fun ensureLoaded() {
        if (loaded) return
        writeLock.withLock {
            if (loaded) return
            val read = runCatching {
                if (!file.isFile) emptyMap() else parse(json.parseToJsonElement(file.readText()).jsonObject["playlists"]?.jsonArray)
            }.getOrElse {
                DesktopTrackLog.log("playlist sync: record unreadable: ${it.message}")
                emptyMap()
            }
            // Merged: a playlist recorded before the file was read stays.
            records.update { read + it }
            loaded = true
        }
    }

    private fun persist() {
        scope.launch {
            writeLock.withLock {
                runCatching {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.path + ".tmp")
                    tmp.writeText(
                        buildJsonObject {
                            put("playlists", buildJsonArray { records.value.values.forEach { add(it.toJson()) } })
                        }.toString(),
                    )
                    // Not File.renameTo: on Windows it won't replace a file that exists.
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                }.onFailure { DesktopTrackLog.log("playlist sync: record not saved: ${it.message}") }
            }
        }
    }

    private fun Record.toJson() = buildJsonObject {
        put("id", id)
        put("title", title)
        put("subtitle", subtitle)
        thumbnailUrl?.let { put("thumbnailUrl", it) }
        put("videoIds", buildJsonArray { videoIds.forEach { add(JsonPrimitive(it)) } })
        put("files", buildJsonObject { files.forEach { (k, v) -> put(k, v) } })
        if (!followed) put("followed", false)
    }

    private fun parse(array: JsonArray?): Map<String, Record> = array.orEmpty().mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val id = o.str("id") ?: return@mapNotNull null
        Record(
            id = id,
            title = o.str("title").orEmpty(),
            subtitle = o.str("subtitle").orEmpty(),
            thumbnailUrl = o.str("thumbnailUrl"),
            videoIds = (o["videoIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            files = (o["files"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap(),
            followed = (o["followed"] as? JsonPrimitive)?.contentOrNull != "false",
        )
    }.associateBy { it.id }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

/** The phone's row, where the phone has it: in Downloads, after the download settings. */
@Composable
internal fun ForkPlaylistSyncToggle() {
    val on by ForkPlaylistSync.enabled.collectAsState()
    SettingsToggle(
        title = DesktopStrings["sync_downloaded_playlists", "Keep playlists updated"],
        subtitle = DesktopStrings["sync_downloaded_playlists_subtitle", "Checks twice a day and downloads songs newly added to your downloaded playlists"],
        checked = on,
        onCheckedChange = ForkPlaylistSync::setEnabled,
    )
}
