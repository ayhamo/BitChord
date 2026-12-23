package com.music.bitchord.fork

import com.music.bitchord.data.stats.StoredBucket
import java.io.File

/**
 * Fork: adds plays into some of [com.music.bitchord.data.stats.ListeningStats]' months without touching the others
 * (audit 2026-11-28 #1), for [ForkSpotifyHistoryImport] (a data download, and "Recent plays" every 3 hours).
 *
 * The import used to go through upstream's `importAll`, a restore: it deletes every month file, then writes the given
 * ones with a plain `writeText`. That was tolerable for a rare, deliberate import, not for a 3-hourly worker:
 * - a process killed between the deletes and the last write lost Replay months;
 * - a month `exportAll` couldn't parse was left out of the list, then deleted for good;
 * - the player's 30 s flush, holding a snapshot taken before the import, renamed it over the merged month afterwards,
 *   so the Spotify plays were lost while already noted in the seen index (never folded again).
 *
 * Here, called by `ListeningStats.forkMergeMonths` under its write lock and its bucket lock, each changed month is built
 * from the freshest copy ([current]: the open month's in-memory bucket, else its file), written aside and renamed over
 * its own file only; a month whose file exists but can't be read is left alone (its plays are not folded, so not noted
 * as seen). [adopt] then hands a written month back as the open one, marked dirty, so even a flush whose snapshot was
 * taken just before is followed by one that carries the plays.
 */
internal object ForkStatsMonths {

    /**
     * [changes]: month key ("2026-11") -> how to add to it. [current]: the month as it is now, null when none or
     * unreadable. Returns the months written.
     */
    fun merge(
        directory: File,
        changes: Map<String, (StoredBucket) -> StoredBucket>,
        current: (String) -> StoredBucket?,
        encode: (StoredBucket) -> String,
        adopt: (String, StoredBucket) -> Unit,
    ): Set<String> {
        val written = LinkedHashSet<String>()
        directory.mkdirs()
        for ((key, change) in changes) {
            val file = File(directory, "$key.json")
            val base = current(key) ?: if (file.exists()) continue else StoredBucket(month = key)
            val merged = change(base)
            val ok = runCatching {
                val text = encode(merged)
                val tmp = File(directory, "$key.json.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) {
                    // renameTo won't replace on some file systems; never leave the month without its file.
                    file.delete()
                    if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
                }
            }.isSuccess
            if (ok) { written += key; adopt(key, merged) }
        }
        return written
    }
}
