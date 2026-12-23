package com.music.bitchord.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.sun.jna.Native
import com.sun.jna.Structure
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Fork: the page memory policy of Desktop Revived v1.10.1 (`DesktopPageMemoryPolicy.kt`,
 * `DesktopHomeRetention.kt` and the RSS loop in its `DesktopApp`). Every five seconds the process's
 * resident memory (native audio, Skia images and the JVM together; the heap size alone misses most of
 * it) is read; at [TRIM_THRESHOLD_BYTES] or more the least recently used page that is not on screen
 * has its loaded results dropped and the decoded artwork cache is emptied. A page dropped this way
 * loads again when it is next opened (Home from [ForkDesktopHomeCache] first, so it is not blank).
 *
 * Narrower than Revived on purpose: our Home is kept while other pages are visited ("a page keeps its
 * place", DesktopApp), so Revived's unconditional discard of Home on every departure is not ported;
 * only the pressure-driven eviction is. Home, Explore and New ([ForkNewFeed], Revived's New page,
 * which Revived evicts too) are evictable; Search's results are left alone so a search is never lost
 * under the listener. Search's empty-field landing is Explore's grid, so Search counts as the
 * Explore page here ([forkMemoryPage]).
 */
internal object ForkPageMemoryPolicy {
    /**
     * Revived's 300 MiB would trip all the time here: this fork's PC (2026-11-28, pc-shot readings) sits
     * at 450-1055 MB resident in ordinary use (bigger Automix analyser, canvases, PiP), so Home and Explore
     * would reload after almost every visit elsewhere. 1200 MiB keeps the policy for real pressure only.
     */
    const val TRIM_THRESHOLD_BYTES = 1_200L * 1_024L * 1_024L

    // The active page may have no inactive sibling to evict. Throttle native trimming so it does not
    // run on every 5-second poll (Revived's ACTIVE_PAGE_TRIM_COOLDOWN_NS).
    const val ACTIVE_PAGE_TRIM_COOLDOWN_NS = 30L * 1_000_000_000L

    const val HOME = "home"
    const val EXPLORE = "explore"
    /** `DesktopDestination.NEW`'s id. */
    const val NEW = "new"
    val EVICTABLE = setOf(HOME, EXPLORE, NEW)

    fun shouldTrimActivePage(rssBytes: Long, elapsedSinceTrimNs: Long): Boolean =
        rssBytes >= TRIM_THRESHOLD_BYTES && elapsedSinceTrimNs >= ACTIVE_PAGE_TRIM_COOLDOWN_NS

    fun <T> oldestInactive(usageOldestFirst: List<T>, active: T, evictable: Set<T>): T? =
        usageOldestFirst.firstOrNull { it != active && it in evictable }

    /** Decoded artwork, and on Linux the C heap's free pages. No System.gc(): a stop-the-world pause starves the audio sink. */
    fun trimProcessMemory() {
        DesktopArtworkCache.clear()
        trimNativeHeapOnly()
    }

    /** Hands freed C-heap pages back (Linux); the artwork caches are left as they are. */
    fun trimNativeHeapOnly() {
        if (System.getProperty("os.name").contains("Linux", ignoreCase = true)) {
            runCatching { LinuxLibC.instance?.malloc_trim(0L) }
        }
    }

    // Do not substitute JVM heap size for resident memory: native allocations are substantial.
    fun processResidentBytes(): Long? = runCatching {
        val os = System.getProperty("os.name")
        when {
            os.contains("Linux", ignoreCase = true) ->
                Files.readAllLines(Path.of("/proc/self/status"))
                    .firstOrNull { it.startsWith("VmRSS:") }
                    ?.substringAfter(':')?.trim()
                    ?.split(Regex("\\s+"))?.firstOrNull()?.toLongOrNull()?.times(1024L)
            os.contains("Windows", ignoreCase = true) -> {
                val counters = ProcessCounters()
                counters.cb = counters.size()
                if (WindowsProcessMemory.instance.GetProcessMemoryInfo(Kernel32.INSTANCE.GetCurrentProcess(), counters, counters.size())) {
                    counters.WorkingSetSize
                } else null
            }
            else -> null
        }
    }.getOrNull()

    // The shipped Windows build is x86_64, whose SIZE_T is eight bytes.
    @Structure.FieldOrder(
        "cb", "PageFaultCount", "PeakWorkingSetSize", "WorkingSetSize",
        "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage",
        "QuotaPeakNonPagedPoolUsage", "QuotaNonPagedPoolUsage",
        "PagefileUsage", "PeakPagefileUsage",
    )
    class ProcessCounters : Structure() {
        @JvmField var cb: Int = 0
        @JvmField var PageFaultCount: Int = 0
        @JvmField var PeakWorkingSetSize: Long = 0
        @JvmField var WorkingSetSize: Long = 0
        @JvmField var QuotaPeakPagedPoolUsage: Long = 0
        @JvmField var QuotaPagedPoolUsage: Long = 0
        @JvmField var QuotaPeakNonPagedPoolUsage: Long = 0
        @JvmField var QuotaNonPagedPoolUsage: Long = 0
        @JvmField var PagefileUsage: Long = 0
        @JvmField var PeakPagefileUsage: Long = 0
    }

    private interface WindowsProcessMemory : StdCallLibrary {
        fun GetProcessMemoryInfo(process: WinNT.HANDLE, counters: ProcessCounters, size: Int): Boolean
        companion object {
            val instance: WindowsProcessMemory by lazy {
                Native.load("psapi", WindowsProcessMemory::class.java, W32APIOptions.DEFAULT_OPTIONS)
            }
        }
    }

    @Suppress("FunctionName")
    private interface LinuxLibC : com.sun.jna.Library {
        fun malloc_trim(pad: Long): Int
        companion object {
            val instance: LinuxLibC? by lazy { runCatching { Native.load("c", LinuxLibC::class.java) }.getOrNull() }
        }
    }
}

/**
 * Whether Home's feed is what is on screen (Revived's `isHomeFeedVisible`): Home selected and no
 * page opened over it. An artist, album or category opened from Home, or Settings, leaves the
 * sidebar on Home while the feed is hidden, so Home counts as inactive then. The full-screen player is
 * an overlay and keeps Home visible underneath.
 */
internal fun forkHomeFeedVisible(
    onHome: Boolean,
    nestedPageOpen: Boolean = false,
    settingsOpen: Boolean = false,
): Boolean = onHome && !nestedPageOpen && !settingsOpen

/**
 * The page key [ForkPageMemoryWatch] is given, from `DesktopDestination.id`. Search counts as
 * Explore: its empty-field landing draws Explore's state (ForkPcSearchLanding), and Explore reloads
 * only on a change of destination, so dropping Explore while Search showed it left the landing on
 * its skeleton until the page was left and opened again (audit 2026-11-28).
 */
internal fun forkMemoryPage(homeFeedVisible: Boolean, destinationId: String): String = when {
    homeFeedVisible -> ForkPageMemoryPolicy.HOME
    destinationId == ForkPageMemoryPolicy.EXPLORE || destinationId == "search" -> ForkPageMemoryPolicy.EXPLORE
    else -> destinationId
}

/**
 * The RSS watch, placed once in `DesktopApp`. [page] is the page on screen ([ForkPageMemoryPolicy.HOME],
 * [ForkPageMemoryPolicy.EXPLORE] or any other key); [evictHome]/[evictExplore] drop that page's loaded
 * results, and [reloadHome] runs when Home is shown again after being dropped (Explore reloads by
 * itself once its state is back to Loading). New's feed lives in [ForkNewFeed], dropped here directly
 * ([ForkNewFeed.evict]); its page loads again on the next visit.
 */
@Composable
internal fun ForkPageMemoryWatch(
    page: String,
    evictHome: () -> Unit,
    reloadHome: () -> Unit,
    evictExplore: () -> Unit,
) {
    val usage = remember { mutableStateListOf<String>() }
    val homeDropped = remember { booleanArrayOf(false) }
    val active by rememberUpdatedState(page)
    val onEvictHome by rememberUpdatedState(evictHome)
    val onReloadHome by rememberUpdatedState(reloadHome)
    val onEvictExplore by rememberUpdatedState(evictExplore)
    LaunchedEffect(page) {
        usage.remove(page)
        usage.add(page)
        if (page == ForkPageMemoryPolicy.HOME && homeDropped[0]) {
            homeDropped[0] = false
            onReloadHome()
        }
    }
    LaunchedEffect(Unit) {
        var lastActiveTrimNanos = System.nanoTime()
        while (isActive) {
            delay(5_000L)
            val rss = withContext(Dispatchers.IO) { ForkPageMemoryPolicy.processResidentBytes() }
            if (rss == null || rss < ForkPageMemoryPolicy.TRIM_THRESHOLD_BYTES) continue
            val evict = ForkPageMemoryPolicy.oldestInactive(usage.toList(), active, ForkPageMemoryPolicy.EVICTABLE)
            if (evict == null) {
                val now = System.nanoTime()
                if (ForkPageMemoryPolicy.shouldTrimActivePage(rss, now - lastActiveTrimNanos)) {
                    withContext(Dispatchers.IO) { ForkPageMemoryPolicy.trimNativeHeapOnly() }
                    lastActiveTrimNanos = System.nanoTime()
                }
                continue
            }
            when (evict) {
                ForkPageMemoryPolicy.HOME -> { onEvictHome(); homeDropped[0] = true }
                ForkPageMemoryPolicy.EXPLORE -> onEvictExplore()
                ForkPageMemoryPolicy.NEW -> ForkNewFeed.evict()
            }
            usage.remove(evict)
            withContext(Dispatchers.IO) { ForkPageMemoryPolicy.trimProcessMemory() }
            DesktopTrackLog.log("memory: dropped inactive page $evict at ${rss / 1_048_576L} MiB RSS")
        }
    }
}
