package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.desktop.forkicons.DesktopIcons
import com.music.bitchord.ui.icons.BitChordIcons
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Fork: Revived v1.10.1's Downloads > Playlists (`DesktopPlaylistDownloads.kt` and the Downloads page
 * in its DesktopApp.kt): playlists and albums downloaded whole stand in Downloads as themselves, a
 * cover with its state, beside the loose songs.
 *
 * Revived keeps a store of its own for them (`playlist_downloads`). Ours already has the record:
 * every "Download all" of a playlist or album page or card goes through [ForkPlaylistSync.remember]
 * (the phone's `Downloads.rememberCollection`), which "Keep playlists updated" and "Delete download"
 * read. This tab draws that record; the download engine, the files and the deleting stay
 * [DesktopDownloadQueue], [ForkPlaylistSync] and [ForkCollectionActions.deleteDownloads], so a
 * second store can't disagree with them. What the record does not hold, it does not show: a
 * Spotify or server playlist (only YouTube playlists and albums are recorded), or a playlist
 * downloaded before the record existed, until its "Download all" is used once more.
 *
 * Revived's "Update available" badge is left out: with "Keep playlists updated" on, the record
 * follows the playlist by itself.
 */

/** Where a record has got to: Revived's `DesktopPlaylistDownloadProgress`. */
internal data class ForkPlaylistProgress(val total: Int, val done: Int, val active: Int) {
    /** Every song the record names is on disk. */
    val complete: Boolean get() = total > 0 && done >= total

    /** Asked for and not finished: the row shows its bar. */
    val downloading: Boolean get() = active > 0 && !complete

    /** The share a determinate bar reads; songs in flight count, it never passes the whole. */
    val fraction: Float get() = if (total <= 0) 0f else (done + active).coerceIn(0, total).toFloat() / total
}

/** Revived's `offlineProgress`, over the record's track ids. */
internal fun forkPlaylistProgress(videoIds: List<String>, downloadedIds: Set<String>, activeIds: Set<String>): ForkPlaylistProgress {
    val ids = videoIds.distinct()
    val done = ids.count { it in downloadedIds }
    val active = ids.count { it in activeIds && it !in downloadedIds }
    return ForkPlaylistProgress(total = ids.size, done = done, active = active)
}

/** Revived's `playlistDownloadLine`: what it is and where it stands, in one clause. */
internal fun forkPlaylistLine(playlist: Boolean, progress: ForkPlaylistProgress): String {
    val billing = if (playlist) "Playlist" else "Album"
    val songs = if (progress.total == 1) "1 song" else "${progress.total} songs"
    return when {
        progress.downloading -> "$billing · ${progress.done + progress.active} of ${progress.total} downloading"
        progress.complete -> "$billing · $songs · available offline"
        progress.done > 0 -> "$billing · ${progress.done} of ${progress.total} downloaded"
        else -> "$billing · $songs"
    }
}

/** The record's downloaded songs in the record's order, the ones to play offline. */
internal fun forkRecordSongs(videoIds: List<String>, downloads: List<Song>): List<Song> {
    val byId = downloads.associateBy(Song::videoId)
    return videoIds.distinct().mapNotNull(byId::get)
}

/**
 * The tabs of a local-music page. Songs, Artists and Albums keep the indices DesktopLocalMusicPage
 * dispatches on (0, 1, 2); Revived's Playlists tab ([PLAYLISTS]) is drawn between Songs and Artists.
 */
internal object ForkDownloadsTabs {
    const val PLAYLISTS = 3

    fun order(withPlaylists: Boolean): List<Pair<Int, String>> =
        if (withPlaylists) listOf(0 to "Songs", PLAYLISTS to "Playlists", 1 to "Artists", 2 to "Albums")
        else listOf(0 to "Songs", 1 to "Artists", 2 to "Albums")

    /** Where [selected] sits in the tab row. */
    fun position(selected: Int, withPlaylists: Boolean): Int =
        order(withPlaylists).indexOfFirst { it.first == selected }.coerceAtLeast(0)
}

/** Downloads > Playlists: the recorded playlists and albums as covers ([DesktopLibraryView.GRID]) or rows. */
@Composable
internal fun ForkDownloadedPlaylists(view: DesktopLibraryView, downloads: List<Song>) {
    LaunchedEffect(Unit) { ForkPlaylistSync.load() }
    val recorded by ForkPlaylistSync.recorded.collectAsState()
    val active by DesktopDownloadQueue.active.collectAsState()
    val records = remember(recorded) { recorded.values.filter { it.videoIds.isNotEmpty() }.reversed() }
    // The window's list holds the newest downloads only; a record's own files name the older ones.
    val onDisk by produceState(downloads.mapTo(HashSet()) { it.videoId } as Set<String>, records, downloads) {
        value = withContext(Dispatchers.IO) {
            downloads.mapTo(HashSet()) { it.videoId } +
                records.flatMap { record -> record.files.filter { (_, path) -> File(path).isFile }.keys }
        }
    }
    val activeIds = remember(active) {
        active.filterValues { it.state is DesktopDownloadState.Queued || it.state is DesktopDownloadState.Running }.keys
    }
    if (records.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(BitChordIcons.Download, null, tint = DesktopAccent, modifier = Modifier.size(42.dp))
            Spacer(Modifier.height(14.dp))
            Text("No playlist downloads", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Use \"Download all\" on a playlist or album, and it will stand here.",
                color = DesktopSecondary,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val grid = view == DesktopLibraryView.GRID
    val state = rememberLazyGridState()
    LazyVerticalGrid(
        columns = if (grid) GridCells.Adaptive(minSize = 168.dp) else GridCells.Fixed(1),
        state = state,
        modifier = Modifier.fillMaxSize().forkScrollFade(state),
        contentPadding = PaddingValues(bottom = 32.dp + LocalDesktopBottomInset.current),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(if (grid) 16.dp else 4.dp),
    ) {
        items(records, key = { it.id }) { record ->
            val progress = forkPlaylistProgress(record.videoIds, onDisk, activeIds)
            val actions = remember(record, downloads) { RecordActions(record, downloads) }
            if (grid) PlaylistTile(record, progress, actions) else PlaylistRow(record, progress, actions)
        }
    }
}

/** What a record's click and menu do, through the window's own calls ([ForkCollectionActions.window]). */
private class RecordActions(val record: ForkPlaylistSync.Record, private val downloads: List<Song>) {
    private val item = ShelfItem(record.title, record.subtitle, record.thumbnailUrl, videoId = null, browseId = record.id)

    fun open() {
        ForkCollectionActions.window?.open?.invoke(item)
    }

    /** The downloaded songs, so it plays offline; the page ([open]) has the rest. */
    fun play(shuffled: Boolean) {
        val songs = forkRecordSongs(record.videoIds, downloads)
        if (songs.isEmpty()) {
            ForkNotice.show("Nothing of “${record.title}” is downloaded yet")
            return
        }
        ForkCollectionActions.window?.play?.invoke(
            if (shuffled) songs.shuffled() else songs,
            ForkCollectionActions.sourceOf(record.title, record.id),
        )
    }

    fun delete() {
        val window = ForkCollectionActions.window ?: return
        window.scope.launch {
            ForkCollectionActions.deleteDownloads(record.id, record.videoIds.toSet(), "'${record.title}' (${record.id})")
        }
    }
}

/** Revived's `DesktopPlaylistDownloadTile`: a square cover carrying its state, its menu on hover. */
@Composable
private fun PlaylistTile(record: ForkPlaylistSync.Record, progress: ForkPlaylistProgress, actions: RecordActions) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Column(Modifier.fillMaxWidth().hoverable(hover).desktopRowClickable { actions.open() }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp))) {
            DesktopArtwork(record.thumbnailUrl, Modifier.matchParentSize(), px = 400)
            // A short scrim along the cover's foot, so the bar and badge read over busy artwork.
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(0f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.42f)),
                ),
            )
            if (progress.downloading) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                    color = DesktopAccent,
                    trackColor = DesktopForeground.copy(alpha = 0.2f),
                )
            }
            if (progress.complete) TileBadge(DesktopIcons.Actions.Downloaded, "Available offline", DesktopAccent)
            if (hovered) RecordMenuButton(record, actions, Modifier.align(Alignment.TopEnd))
        }
        Spacer(Modifier.height(8.dp))
        RecordLabels(record, progress)
    }
}

/** Revived's `DesktopPlaylistDownloadRow`. */
@Composable
private fun PlaylistRow(record: ForkPlaylistSync.Record, progress: ForkPlaylistProgress, actions: RecordActions) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ForkTheme.palette.cardInsetFill)
            .desktopRowClickable { actions.open() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DesktopArtwork(record.thumbnailUrl, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), px = 120)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            RecordLabels(record, progress)
            if (progress.downloading) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.padding(top = 5.dp).width(160.dp).height(3.dp),
                    color = DesktopAccent,
                    trackColor = DesktopForeground.copy(alpha = 0.2f),
                )
            }
        }
        RecordMenuButton(record, actions)
    }
}

@Composable
private fun RecordLabels(record: ForkPlaylistSync.Record, progress: ForkPlaylistProgress) {
    Text(record.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, color = DesktopForeground)
    Text(
        forkPlaylistLine(record.followed, progress),
        color = DesktopSecondary,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The state chip in a tile's corner. */
@Composable
private fun TileBadge(icon: ImageVector, description: String, tint: Color) {
    Box(
        Modifier.padding(8.dp).size(26.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(16.dp))
    }
}

/** Play, Shuffle, Open and "Delete download" (asked twice, as everywhere else). */
@Composable
private fun RecordMenuButton(record: ForkPlaylistSync.Record, actions: RecordActions, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        DesktopMoreButton(onClick = { open = true })
        ForkDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(DesktopStrings["play", "Play"]) },
                leadingIcon = { Icon(BitChordIcons.Play, null) },
                onClick = { open = false; actions.play(shuffled = false) },
            )
            DropdownMenuItem(
                text = { Text(DesktopStrings["shuffle", "Shuffle"]) },
                leadingIcon = { Icon(BitChordIcons.Shuffle, null) },
                onClick = { open = false; actions.play(shuffled = true) },
            )
            DropdownMenuItem(
                text = { Text(if (record.followed) DesktopStrings["open_playlist", "Open playlist"] else DesktopStrings["open_album", "Open album"]) },
                leadingIcon = { Icon(DesktopIcons.Status.LibraryMusic, null) },
                onClick = { open = false; actions.open() },
            )
            ForkDeleteDownloadRow(record.title) {
                open = false
                actions.delete()
            }
        }
    }
}
