package com.music.bitchord.fork

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Playback switches the fork adds (fork-only), in their own prefs file so
 * upstream changes to `AppSettings` never conflict with them.
 */
object ForkSettings {

    private lateinit var prefs: SharedPreferences

    private val _crossfadeOnSkip = MutableStateFlow(true)

    /**
     * Next and Previous blend into the chosen track instead of cutting to it:
     * a plain fade of the crossfade length, or with Automix on and no length,
     * Automix's 6 s fallback (songs that end on their own stay Automix's); see
     * `CrossfadeController.crossfadeSkip`.
     */
    val crossfadeOnSkip: StateFlow<Boolean> = _crossfadeOnSkip.asStateFlow()

    private val _backdropClips = com.music.bitchord.ui.player.ForkCanvasSwitch.backdrops // the player reads it live
    private val _animatedCovers = com.music.bitchord.ui.player.ForkCanvasSwitch.covers // the player and album pages read it live
    private val _musicVideoCanvas = com.music.bitchord.ui.player.ForkCanvasSwitch.videos // the clip lookup reads it live
    private val _navidromeScrobble = MutableStateFlow(true)
    private val _navidromeHomeShelves = MutableStateFlow(true)
    private val _clipCacheMb = MutableStateFlow(DEFAULT_CLIP_CACHE_MB)
    private val _navidromeYouTubeHistory = MutableStateFlow(false)
    private val _downloadOnMobile = MutableStateFlow(false)
    private val _preloadSongs = MutableStateFlow(0)
    private val _offlineMode = MutableStateFlow(false)
    private val _coverFade = com.music.bitchord.ui.player.ForkCoverFade.enabled // the player reads it live

    /** A Navidrome song's `.background.mp4` plays full screen; see `NavidromeClips`. */
    val backdropClips: StateFlow<Boolean> = _backdropClips.asStateFlow()

    /** Animated covers from the online services (Apple Music etc.); separate from the Navidrome backdrops. See `ForkCanvasSwitch.covers`. */
    val animatedCovers: StateFlow<Boolean> = _animatedCovers.asStateFlow()

    /** A loop cut from the song's own music video as the backdrop, before Spotify's; see `ForkCanvasSources`, `ForkVideoCanvas`. */
    val musicVideoCanvas: StateFlow<Boolean> = _musicVideoCanvas.asStateFlow()

    /** "Now playing" and finished plays are reported to Navidrome; see `NavidromeScrobble`. */
    val navidromeScrobble: StateFlow<Boolean> = _navidromeScrobble.asStateFlow()

    /** The Navidrome shelves on top of Home; see `NavidromeHome`. */
    val navidromeHomeShelves: StateFlow<Boolean> = _navidromeHomeShelves.asStateFlow()

    /** The video clip cache's size in MB (upstream: a fixed 150); see `ForkClipCache`. */
    val clipCacheMb: StateFlow<Int> = _clipCacheMb.asStateFlow()

    /** Navidrome plays also go to the YouTube Music history (off by default); see `ForkYouTubeHistory`. */
    val navidromeYouTubeHistory: StateFlow<Boolean> = _navidromeYouTubeHistory.asStateFlow()

    /** "Available offline" downloads and pre-loading may also use mobile data (any metered network); Wi-Fi always; see `ForkNetwork`. */
    val downloadOnMobile: StateFlow<Boolean> = _downloadOnMobile.asStateFlow()

    /** How many Navidrome songs after the playing one are loaded whole into the song cache (0 = off); see `ForkPreload`. */
    val preloadSongs: StateFlow<Int> = _preloadSongs.asStateFlow()

    /** At a song change the old cover stays until the new one loads, then dissolves into it (off by default); see `ForkCoverFade`. */
    val coverFade: StateFlow<Boolean> = _coverFade.asStateFlow()

    /** Only what is on the phone is shown, as with no network; see `ForkNetwork.offline`. */
    val offlineMode: StateFlow<Boolean> = _offlineMode.asStateFlow()

    private val _automixStyle = MutableStateFlow(com.music.bitchord.playback.smart.AutomixStyle.DEFAULT)

    /**
     * "Automix style": Automix v2 (the YouTube Music extension's engine, ported; the default on a fresh
     * install, `AutomixStyle.DEFAULT`) or BitChord's own Automix; the planner reads it each tick (`CrossfadeController` passes it to
     * `planTransition`), see `ForkAutomixStyle` and `ForkV2Automix`. A saved "Web AutoDJ" or
     * "Advanced AutoDJ" (both removed) reads as Automix v2 and is stored as it ([readAutomix]).
     */
    val automixStyle: StateFlow<com.music.bitchord.playback.smart.AutomixStyle> = _automixStyle.asStateFlow()

    private val _automixPhraseBars = MutableStateFlow(0)

    /**
     * "Automix phrase length": 0 (Auto: each blend's length from the two songs), 8 or 16 bars, the PC's
     * setting of the same name (Desktop Revived d150d26f). `CrossfadeController` passes it to
     * `planTransition` as `phraseBars`, for every Automix style; a fixed length is the planner's blend,
     * so it turns the loop mix away, as on the PC.
     */
    val automixPhraseBars: StateFlow<Int> = _automixPhraseBars.asStateFlow()

    /** The clip cache's saved size, read on its own: the cache opens on another thread before [init] runs. */
    fun applySavedClipLimit(context: Context) {
        ForkClipCache.applyLimit(context.getSharedPreferences("bitchord_fork", Context.MODE_PRIVATE).getInt(KEY_CLIP_CACHE_MB, DEFAULT_CLIP_CACHE_MB))
    }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("bitchord_fork", Context.MODE_PRIVATE)
        // The Apple Music token backup (ForkAppleTokenBackup) lives here; not in BACKED_UP, so never exported.
        com.music.bitchord.data.canvas.ForkAppleTokenBackup.store = object : com.music.bitchord.data.canvas.ForkAppleTokenBackup.Store {
            override fun read(): String? = prefs.getString(KEY_APPLE_TOKEN_BACKUP, null)
            override fun write(line: String?) {
                prefs.edit().apply { if (line == null) remove(KEY_APPLE_TOKEN_BACKUP) else putString(KEY_APPLE_TOKEN_BACKUP, line) }.apply()
            }
        }
        _crossfadeOnSkip.value = prefs.getBoolean(KEY_CROSSFADE_ON_SKIP, true)
        _backdropClips.value = prefs.getBoolean(KEY_BACKDROP_CLIPS, true)
        _animatedCovers.value = prefs.getBoolean(KEY_ANIMATED_COVERS, true)
        _musicVideoCanvas.value = prefs.getBoolean(KEY_MUSIC_VIDEO_CANVAS, true)
        _navidromeScrobble.value = prefs.getBoolean(KEY_NAVIDROME_SCROBBLE, true)
        _navidromeHomeShelves.value = prefs.getBoolean(KEY_NAVIDROME_HOME_SHELVES, true)
        _clipCacheMb.value = prefs.getInt(KEY_CLIP_CACHE_MB, DEFAULT_CLIP_CACHE_MB)
        _navidromeYouTubeHistory.value = prefs.getBoolean(KEY_NAVIDROME_YT_HISTORY, false)
        _downloadOnMobile.value = prefs.getBoolean(KEY_DOWNLOAD_ON_MOBILE, false)
        _preloadSongs.value = prefs.getInt(KEY_PRELOAD_SONGS, 0)
        _offlineMode.value = prefs.getBoolean(KEY_OFFLINE_MODE, false)
        _coverFade.value = prefs.getBoolean(KEY_COVER_FADE, false)
        ForkLyricsSettings.init(context) // the lyrics rulebook's settings and per-song offsets
        readAutomix()
        // Automix v2's whole-song evidence, measured by TrackAnalyzer beside its analyses (ForkV2EvidenceStore).
        com.music.bitchord.playback.smart.automixv2.ForkV2EvidenceStore.install(context.filesDir)
        ForkAppleAnalysisPhone.install(context) // Apple Music's analysis and Best Mix (apple-analysis.md, best-mix.md)
        // Apple-made grids are Apple's: no weak-grid refit on them (analysis-cases.md "A weak grid at the other end's tempo")
        com.music.bitchord.playback.smart.automixv2.ForkV2BarPhase.appleMade = { com.music.bitchord.playback.smart.automixv2.ForkAppleAnalysisStore.sourceOf(it) != null }
        com.music.bitchord.ui.theme.ForkSystemBars.mode.value = prefs.getString(KEY_SYSTEM_BARS, null)
            ?.let { saved -> com.music.bitchord.ui.theme.ForkSystemBars.Mode.entries.firstOrNull { it.name == saved } }
            ?: com.music.bitchord.ui.theme.ForkSystemBars.Mode.NONE
        ForkYouTubeHistory.init(context)
        ForkNetwork.init(context)
        ForkQueues.init(context)
        ForkClipCache.applyLimit(_clipCacheMb.value)
        // The canvas rulebook's saved lookups (ForkCanvasStore) and the music-video loops (ForkCanvasSources)
        com.music.bitchord.data.canvas.ForkCanvasStore.init(context.filesDir)
        ForkCanvasSources.videoDir = java.io.File(context.cacheDir, "fork_canvas_video")
        // The canvas rulebook's settings (canvas.md 13), the per-song canvas choices and best parts.
        com.music.bitchord.data.canvas.ForkCanvasChoices.init(context.filesDir)
        com.music.bitchord.data.canvas.ForkBestParts.init(context.filesDir)
        loadCanvasSettings()
        // Canvas controls stay up until tapped away (upstream hides them after 5 s). Once, so the
        // owner can turn auto-hide back on in Settings.
        if (!prefs.getBoolean(KEY_CANVAS_MANUAL_SET, false)) {
            com.music.bitchord.data.settings.AppSettings.setSpotifyCanvasAutoHide(false)
            prefs.edit().putBoolean(KEY_CANVAS_MANUAL_SET, true).apply()
        }
    }

    fun setBackdropClips(value: Boolean) {
        _backdropClips.value = value
        prefs.edit().putBoolean(KEY_BACKDROP_CLIPS, value).apply()
    }

    fun setAnimatedCovers(value: Boolean) {
        _animatedCovers.value = value
        prefs.edit().putBoolean(KEY_ANIMATED_COVERS, value).apply()
    }

    fun setMusicVideoCanvas(value: Boolean) {
        _musicVideoCanvas.value = value
        prefs.edit().putBoolean(KEY_MUSIC_VIDEO_CANVAS, value).apply()
        // The source list's music-video switch is this switch (canvas.md 13.2).
        com.music.bitchord.data.canvas.ForkCanvasSettings.setOn(com.music.bitchord.data.canvas.ForkCanvasRules.Source.YOUTUBE_MUSIC_VIDEO, value)
    }

    /** The canvas settings' values, kept as strings in the fork prefs. */
    private val canvasStore = object : com.music.bitchord.data.canvas.ForkCanvasSettings.Store {
        override fun get(key: String): String? = prefs.getString(key, null)
        override fun put(key: String, value: String?) {
            prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
        }
    }

    /** Reads the canvas settings and the Best part button; "Music video canvas" then follows the list. */
    private fun loadCanvasSettings() {
        com.music.bitchord.data.canvas.ForkCanvasSettings.load(canvasStore, _musicVideoCanvas.value)
        _musicVideoCanvas.value = com.music.bitchord.data.canvas.ForkCanvasSettings.videoOn()
        if (com.music.bitchord.data.canvas.ForkBestParts.takeOldButtonOff(canvasStore)) com.music.bitchord.data.settings.AppSettings.setShowBestPart(false) // the old Best part button, off: v1.10's pill off
        joinSpotifySwitch()
    }

    /**
     * v1.10's "Disable Spotify Canvas" (`AppSettings.disableSpotifyCanvas`) is the one Spotify switch (owner,
     * 2026-11-24: upstream's version wins where it does the same). The §13 source list's Spotify on/off is
     * its other side: turning it off sets upstream's flag, so everything upstream filters by it (the album
     * header, the lyrics share's clips, Top picks, the TV player, the signed-in lookup) follows the list.
     * At start upstream's flag wins when it is set (a v1.10 setting or a restored backup); otherwise a
     * list with Spotify off sets it, which carries a phone over from the fork's own switch once.
     */
    private fun joinSpotifySwitch() {
        val spotify = com.music.bitchord.data.canvas.ForkCanvasRules.Source.SPOTIFY
        com.music.bitchord.data.canvas.ForkCanvasSettings.onSourceSet = { source, on ->
            if (source == spotify && com.music.bitchord.data.settings.AppSettings.disableSpotifyCanvas.value == on) {
                com.music.bitchord.data.settings.AppSettings.setDisableSpotifyCanvas(!on)
            }
        }
        val flag = com.music.bitchord.data.settings.AppSettings.disableSpotifyCanvas.value
        if (!spotifyJoined(flag, spotify in com.music.bitchord.data.canvas.ForkCanvasSettings.enabled.value)) {
            com.music.bitchord.data.canvas.ForkCanvasSettings.setOn(spotify, false)
            if (!flag) com.music.bitchord.data.settings.AppSettings.setDisableSpotifyCanvas(true)
        }
    }

    /** Whether Spotify Canvas is on once the two switches are joined: only with upstream's flag clear and the list's Spotify on. */
    internal fun spotifyJoined(disableFlag: Boolean, listHasSpotify: Boolean): Boolean = !disableFlag && listHasSpotify

    /**
     * After upstream's settings were replaced (an import, a Drive restore) with no fork section to
     * re-read: upstream's flag may have changed under the list, so the two are joined again. Before
     * this the list kept its old Spotify state until the next start (audit 2026-11-24).
     */
    internal fun rejoinSpotifySwitch() {
        if (this::prefs.isInitialized) joinSpotifySwitch()
    }

    fun setNavidromeScrobble(value: Boolean) {
        _navidromeScrobble.value = value
        prefs.edit().putBoolean(KEY_NAVIDROME_SCROBBLE, value).apply()
    }

    fun setNavidromeYouTubeHistory(value: Boolean) {
        _navidromeYouTubeHistory.value = value
        prefs.edit().putBoolean(KEY_NAVIDROME_YT_HISTORY, value).apply()
    }

    fun setClipCacheMb(value: Int) {
        _clipCacheMb.value = value
        prefs.edit().putInt(KEY_CLIP_CACHE_MB, value).apply()
        ForkClipCache.applyLimit(value)
    }

    fun setNavidromeHomeShelves(value: Boolean) {
        _navidromeHomeShelves.value = value
        prefs.edit().putBoolean(KEY_NAVIDROME_HOME_SHELVES, value).apply()
    }

    fun setDownloadOnMobile(value: Boolean) {
        _downloadOnMobile.value = value
        prefs.edit().putBoolean(KEY_DOWNLOAD_ON_MOBILE, value).apply()
    }

    fun setPreloadSongs(value: Int) {
        _preloadSongs.value = value
        prefs.edit().putInt(KEY_PRELOAD_SONGS, value).apply()
    }

    /** "Hide system bars" (Settings > Appearance); see `ForkSystemBars`. */
    fun setSystemBars(value: com.music.bitchord.ui.theme.ForkSystemBars.Mode) {
        com.music.bitchord.ui.theme.ForkSystemBars.mode.value = value
        prefs.edit().putString(KEY_SYSTEM_BARS, value.name).apply()
    }

    fun setOfflineMode(value: Boolean) {
        _offlineMode.value = value
        prefs.edit().putBoolean(KEY_OFFLINE_MODE, value).apply()
    }

    fun setCoverFade(value: Boolean) {
        _coverFade.value = value
        prefs.edit().putBoolean(KEY_COVER_FADE, value).apply()
    }

    fun setAutomixStyle(value: com.music.bitchord.playback.smart.AutomixStyle) {
        _automixStyle.value = value
        com.music.bitchord.playback.smart.ForkMixPicks.style = value
        prefs.edit().putString(KEY_AUTOMIX_STYLE, value.key).apply()
    }

    /** Automix style, phrase length and the overview's picks, from the prefs (start-up and a restored backup). */
    private fun readAutomix() {
        val saved = prefs.getString(KEY_AUTOMIX_STYLE, null)
        // A removed style's key (Web / Advanced AutoDJ) is stored as Automix v2's from now on, and the
        // removed "Shorter blend when keys clash" switch goes: Automix v2 always weighs the keys.
        val migrated = com.music.bitchord.playback.smart.AutomixStyle.migratedKey(saved)
        // No saved style (a fresh install, or one that never chose): Automix v2, as the extension and the
        // phone patches start. A saved choice, BitChord's included, stays. Read from the key as it is
        // stored from now on: an unknown key is removed just below, so it reads as the default now
        // rather than as BitChord on this start and Automix v2 on the next.
        _automixStyle.value = com.music.bitchord.playback.smart.AutomixStyle.fromSaved(migrated)
        if (saved != null && migrated != saved || prefs.contains(KEY_AUTOMIX_KEY_AWARE)) {
            prefs.edit().apply { if (migrated == null) remove(KEY_AUTOMIX_STYLE) else putString(KEY_AUTOMIX_STYLE, migrated) }.remove(KEY_AUTOMIX_KEY_AWARE).apply()
        }
        _automixPhraseBars.value = prefs.getInt(KEY_AUTOMIX_PHRASE_BARS, 0).takeIf { it in PHRASE_BAR_CHOICES } ?: 0
        com.music.bitchord.playback.smart.ForkMixPicks.style = _automixStyle.value
        // The transition editor's overrides per pair of songs (ForkV2OverrideStore, editor.md §1), read
        // by Automix v2: one JSON string, re-read here after a restored backup.
        com.music.bitchord.playback.smart.automixv2.ForkV2OverrideStore.install(
            load = { prefs.getString(KEY_AUTOMIX_OVERRIDES, null) },
            save = { prefs.edit().putString(KEY_AUTOMIX_OVERRIDES, it).apply() },
        )
        // The overview's older picks ("a->b\tstyle\tbars" lines) move into it once, and their pref goes:
        // also what a backup from before the editor brings back (KEY_AUTOMIX_PAIR_PICKS stays backed up).
        if (prefs.contains(KEY_AUTOMIX_PAIR_PICKS)) {
            com.music.bitchord.playback.smart.automixv2.ForkV2OverrideStore.migrateLegacyPicks(prefs.getString(KEY_AUTOMIX_PAIR_PICKS, null))
            prefs.edit().remove(KEY_AUTOMIX_PAIR_PICKS).apply()
        }
    }

    fun setAutomixPhraseBars(value: Int) {
        val bars = value.takeIf { it in PHRASE_BAR_CHOICES } ?: 0
        _automixPhraseBars.value = bars
        prefs.edit().putInt(KEY_AUTOMIX_PHRASE_BARS, bars).apply()
    }

    fun setCrossfadeOnSkip(value: Boolean) {
        _crossfadeOnSkip.value = value
        prefs.edit().putBoolean(KEY_CROSSFADE_ON_SKIP, value).apply()
    }

    /**
     * What a backup carries ([ForkBackup]): the switches, not the device's state. Offline mode is
     * left out (it describes this phone's network right now), and so is the one-off canvas flag.
     */
    /** The canvas settings (canvas.md 13) and the Best part button, all strings. Before [BACKED_UP], which adds them. */
    private val CANVAS_KEYS = com.music.bitchord.data.canvas.ForkCanvasSettings.KEYS + com.music.bitchord.data.canvas.ForkBestParts.KEY_BUTTON

    private val BACKED_UP = listOf(
        KEY_CROSSFADE_ON_SKIP, KEY_BACKDROP_CLIPS, KEY_ANIMATED_COVERS, KEY_MUSIC_VIDEO_CANVAS, KEY_NAVIDROME_SCROBBLE,
        KEY_NAVIDROME_HOME_SHELVES, KEY_CLIP_CACHE_MB, KEY_NAVIDROME_YT_HISTORY, KEY_DOWNLOAD_ON_MOBILE,
        KEY_PRELOAD_SONGS, KEY_COVER_FADE,
        // Automix style and what goes with it (the PC maps the same keys, ForkBackup.FORK there).
        // A backup's "automix_key_aware" (a removed switch) is not read: Automix v2 always weighs the keys.
        KEY_AUTOMIX_STYLE, KEY_AUTOMIX_PHRASE_BARS, KEY_AUTOMIX_PAIR_PICKS, KEY_AUTOMIX_OVERRIDES,
    ) + CANVAS_KEYS

    /**
     * Parts of an imported backup's fork section this phone doesn't use (the PC's own settings),
     * as JSON, so the next export writes them back and a PC -> phone -> PC trip keeps them (the PC
     * carries the phone's settings the same way). Not in [BACKED_UP], so never exported as a setting.
     */
    internal var carriedSections: String?
        get() = if (!this::prefs.isInitialized) null else prefs.getString(KEY_CARRIED_SECTIONS, null)
        set(value) {
            if (!this::prefs.isInitialized) return
            prefs.edit().apply { if (value == null) remove(KEY_CARRIED_SECTIONS) else putString(KEY_CARRIED_SECTIONS, value) }.apply()
        }

    private const val KEY_CARRIED_SECTIONS = "backup_carried_sections"
    private const val KEY_APPLE_TOKEN_BACKUP = "apple_token_backup"

    /** The stored values of [BACKED_UP], typed as the preference file holds them. */
    internal fun exportForBackup(): Map<String, Any?> =
        if (!this::prefs.isInitialized) emptyMap() else prefs.all.filterKeys { it in BACKED_UP }

    /** Replaces [BACKED_UP] with [values] (a key left out goes back to its default) and re-reads them. */
    internal fun importFromBackup(values: Map<String, Any?>) {
        if (!this::prefs.isInitialized) return
        prefs.edit().apply {
            BACKED_UP.forEach { key ->
                when (val value = backupValue(key, values[key])) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is String -> putString(key, value)
                    else -> remove(key)
                }
            }
        }.commit()
        _crossfadeOnSkip.value = prefs.getBoolean(KEY_CROSSFADE_ON_SKIP, true)
        _backdropClips.value = prefs.getBoolean(KEY_BACKDROP_CLIPS, true)
        _animatedCovers.value = prefs.getBoolean(KEY_ANIMATED_COVERS, true)
        _musicVideoCanvas.value = prefs.getBoolean(KEY_MUSIC_VIDEO_CANVAS, true)
        _navidromeScrobble.value = prefs.getBoolean(KEY_NAVIDROME_SCROBBLE, true)
        _navidromeHomeShelves.value = prefs.getBoolean(KEY_NAVIDROME_HOME_SHELVES, true)
        _clipCacheMb.value = prefs.getInt(KEY_CLIP_CACHE_MB, DEFAULT_CLIP_CACHE_MB)
        _navidromeYouTubeHistory.value = prefs.getBoolean(KEY_NAVIDROME_YT_HISTORY, false)
        _downloadOnMobile.value = prefs.getBoolean(KEY_DOWNLOAD_ON_MOBILE, false)
        _preloadSongs.value = prefs.getInt(KEY_PRELOAD_SONGS, 0)
        _coverFade.value = prefs.getBoolean(KEY_COVER_FADE, false)
        readAutomix()
        loadCanvasSettings()
        ForkClipCache.applyLimit(_clipCacheMb.value)
    }

    /**
     * [value] from a backup if it is what [key] holds here, else null (the key goes back to its
     * default). A backup is a file that is copied and edited: an Int under a switch's key, stored as
     * is, made every later `getBoolean` throw, in `init` too, so the app crashed on each start; and
     * a count outside the Settings choices (a 10 000-song pre-load, a negative cache) has no row to
     * set it back.
     */
    internal fun backupValue(key: String, value: Any?): Any? = when (key) {
        KEY_CLIP_CACHE_MB -> (value as? Int)?.takeIf { it in CLIP_CACHE_CHOICES_MB }
        KEY_PRELOAD_SONGS -> (value as? Int)?.takeIf { it in PRELOAD_CHOICES }
        KEY_AUTOMIX_PHRASE_BARS -> (value as? Int)?.takeIf { it in PHRASE_BAR_CHOICES }
        // A style this build doesn't know is the default, as a missing one is; a removed one
        // (Web / Advanced AutoDJ) comes in as Automix v2 (AutomixStyle.migratedKey).
        KEY_AUTOMIX_STYLE -> com.music.bitchord.playback.smart.AutomixStyle.migratedKey(value as? String)
        // Both read leniently (ForkV2OverrideStore): a line or a pair it can't read is dropped, the rest kept.
        KEY_AUTOMIX_PAIR_PICKS -> value as? String
        KEY_AUTOMIX_OVERRIDES -> value as? String
        in CANVAS_KEYS -> value as? String
        in BACKED_UP -> value as? Boolean
        else -> null
    }

    private const val KEY_CROSSFADE_ON_SKIP = "crossfade_on_skip"
    private const val KEY_BACKDROP_CLIPS = "backdrop_clips"
    private const val KEY_ANIMATED_COVERS = "animated_covers"
    private const val KEY_MUSIC_VIDEO_CANVAS = "music_video_canvas"
    private const val KEY_NAVIDROME_SCROBBLE = "navidrome_scrobble"
    private const val KEY_NAVIDROME_HOME_SHELVES = "navidrome_home_shelves"
    private const val KEY_CANVAS_MANUAL_SET = "canvas_manual_set"
    private const val KEY_CLIP_CACHE_MB = "clip_cache_mb"
    private const val KEY_NAVIDROME_YT_HISTORY = "navidrome_yt_history"
    private const val KEY_DOWNLOAD_ON_MOBILE = "download_on_mobile"
    private const val KEY_PRELOAD_SONGS = "preload_songs"
    private const val KEY_OFFLINE_MODE = "offline_mode"
    private const val KEY_SYSTEM_BARS = "system_bars"
    private const val KEY_COVER_FADE = "cover_fade"
    private const val KEY_AUTOMIX_STYLE = "automix_style"
    /** The removed "Shorter blend when keys clash" switch's key, only to clear it ([readAutomix]). */
    private const val KEY_AUTOMIX_KEY_AWARE = "automix_key_aware"
    /** The overview's picks before the editor: only read once, to move them into [KEY_AUTOMIX_OVERRIDES]. */
    private const val KEY_AUTOMIX_PAIR_PICKS = "automix_pair_picks"

    /** The transition editor's overrides, `{"a>b": override}` JSON (ForkV2OverrideStore); the PC's key too. */
    private const val KEY_AUTOMIX_OVERRIDES = "automix_pair_overrides"
    private const val KEY_AUTOMIX_PHRASE_BARS = "automix_phrase_bars"

    const val DEFAULT_CLIP_CACHE_MB = 150

    /**
     * Automix (upstream's `smart_fade_enabled`) on a fresh install: on, as the extension and the phone
     * patches start. Read by AppSettings' one-line hook only as `getBoolean`'s default, so a saved
     * choice (off included) stays.
     */
    const val DEFAULT_AUTOMIX_ON = true

    /** The sizes offered for the clip cache. */
    val CLIP_CACHE_CHOICES_MB = listOf(150, 300, 500, 1024)

    /** The pre-load counts offered (0 = off). */
    val PRELOAD_CHOICES = listOf(0, 1, 2, 3, 5)

    /** The Automix phrase lengths offered, in bars (0 = Auto), as the PC's. */
    val PHRASE_BAR_CHOICES = listOf(0, 8, 16)
}
