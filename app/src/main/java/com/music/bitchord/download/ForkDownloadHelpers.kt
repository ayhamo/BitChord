package com.music.bitchord.download

import java.io.File

/*
 * Fork: the download fixes' helpers, moved out of `DownloadStore` and `Downloads` unchanged so those
 * upstream files keep only their call lines. Extensions on the two objects, so the calls inside them
 * (and the tests' `DownloadStore.forkTakeUtf8(…)`) read as before.
 */

/**
 * fork: the 255-byte ceiling is bytes, not characters: 120 CJK characters are 360 UTF-8 bytes and
 * such a title failed to download at all. Cut to [FORK_MAX_STEM_BYTES], which leaves room for the
 * extension, a " (2)" and the `.part`'s dot, timestamp and suffix ([forkPartFile]); never inside
 * a surrogate pair.
 */
internal fun DownloadStore.forkTakeUtf8(text: String, maxBytes: Int): String {
    var bytes = 0
    var end = 0
    while (end < text.length) {
        val codePoint = text.codePointAt(end)
        val size = when {
            codePoint < 0x80 -> 1
            codePoint < 0x800 -> 2
            codePoint < 0x10000 -> 3
            else -> 4
        }
        if (bytes + size > maxBytes) break
        bytes += size
        end += Character.charCount(codePoint)
    }
    return text.substring(0, end)
}

/** fork: see [forkTakeUtf8]. */
internal const val FORK_MAX_STEM_BYTES = 200

/*
 * (Audit 2026-11-28 item 23: the commit-time rename `forkFreeName` is gone. Since v1.10.1 upstream's
 * `DownloadStore.reserveAndBegin` reserves a name no other worker holds and no file has before `begin`
 * runs, and is `begin`'s only caller, so the rename never picked another name; `commitNow` is upstream's.)
 */

/**
 * fork: a `.part` of this download's own. Two tracks that come to the same file name ("Intro" on two
 * releases) run at once in four workers; sharing one, the second deleted the first's and both then
 * published whatever was left. A crash's leftovers go once they are a day old, not while one may be writing.
 */
internal fun DownloadStore.forkPartFile(folder: File, stem: String): File {
    val dayAgo = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    folder.listFiles { file -> file.name.startsWith("$stem.") && file.name.endsWith(".part") && file.lastModified() < dayAgo }
        ?.forEach { it.delete() }
    return File(folder, "$stem.${System.nanoTime()}.part")
}

/**
 * fork (audit 2026-11-28 item 19): the jobs `Downloads.onStopped` puts back in the queue. v1.10.1 keeps every
 * row with a durable job Queued for its recovery worker, and since every enqueue writes one, the fork's
 * "Stopped by Android; tap to retry" was never shown. When Android itself refused or ended the foreground
 * ([refused]: `DownloadService.promote` refused, or `onTimeout` once the day's data-sync budget is used up,
 * Android 15+, shared with `ForkOfflineService`), the recovery worker's `setForeground` is refused under the
 * same budget, so the rows sat "Queued" with no reason and a tap did nothing (`enqueue` returns on an id still
 * pending). Then none is kept: every row fails with the fork's reason and a tap starts it again. Any other
 * stop keeps upstream's recovery.
 */
internal fun Downloads.forkRecoverable(
    ids: Collection<String>,
    jobs: Map<String, PendingDownload>,
    refused: Boolean,
): List<PendingDownload> = if (refused) emptyList() else recoverableDownloads(ids, jobs)

/**
 * fork: release [id]'s tracks (its record and what its own tap asked for, [requested]) that are
 * queued or running and that no other release names, so `Downloads.deleteCollection` can call them off.
 */
internal fun Downloads.inFlightOnlyIn(
    id: String,
    collections: Map<String, SavedCollection>,
    requested: Set<String>,
    active: Map<String, DownloadState>,
): List<String> {
    val others = collections.values.filter { it.id != id }.flatMapTo(HashSet()) { it.videoIds }
    return (collections[id]?.videoIds.orEmpty() + requested).distinct().filter { videoId ->
        videoId !in others && active[videoId].let { it is DownloadState.Queued || it is DownloadState.Running }
    }
}
