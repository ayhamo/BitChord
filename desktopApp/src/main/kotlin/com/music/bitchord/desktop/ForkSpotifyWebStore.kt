package com.music.bitchord.desktop

import com.music.bitchord.data.spotify.ForkSpotifyFiles
import com.music.bitchord.data.spotify.ForkSpotifyKv
import com.music.bitchord.data.spotify.ForkSpotifyTokenStore
import com.music.bitchord.data.spotify.ForkSpotifyTokens
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException

import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.prefs.Preferences

/**
 * Fork: where the PC keeps the Spotify Web API features' state (shared core: `data/spotify/ForkSpotifySync`).
 *
 * - [Tokens]: in [DesktopPersistence], the store that already holds the `sp_dc` cookie and the Last.fm session key,
 *   so a backup, a portable folder and a sign-out treat them alike. The refresh token is long-lived (it lasts until the
 *   listener removes access), so on Windows it is sealed with DPAPI the way [DesktopPersistence.saveSourceConfigs]
 *   seals source credentials; off Windows it is kept as the cookie is, and when DPAPI fails on Windows it is kept in
 *   memory only ([Tokens.sessionOnly], audit 2026-11-28 #13; it used to fall back to plain JSON). A portable folder carried to
 *   another Windows account can't unseal it: [Tokens.loadTokens] then answers null and the section offers Connect.
 * - [Kv]: a node of its own under Java Preferences (the portable folder's `data\prefs` through [ForkFilePreferences]).
 * - [Files]: `bitchord/spotify-web/` in the app's data folder, beside [ForkQueues]' file (inside `data\` in the
 *   portable app, whose launcher points `user.home` there).
 */
internal object ForkSpotifyWebStore {

    private const val KEY_TOKENS = "fork_spotify_web_tokens"
    private const val KEY_CLIENT_ID = "fork_spotify_web_client_id"
    private const val KEY_REVOKED = "fork_spotify_web_revoked"
    private const val SEALED = "dpapi:"

    private val persistence by lazy { DesktopPersistence() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    object Tokens : ForkSpotifyTokenStore {
        @Volatile private var cached: ForkSpotifyTokens? = null
        @Volatile private var loaded = false

        @Synchronized
        override fun loadTokens(): ForkSpotifyTokens? {
            if (loaded) return cached
            val raw = persistence.string(KEY_TOKENS).trim()
            val text = when {
                raw.isEmpty() -> null
                raw.startsWith(SEALED) -> runCatching { Base64.getDecoder().decode(raw.removePrefix(SEALED)) }.getOrNull()
                    ?.let(DesktopWindowsCrypto::unprotect)
                    ?.toString(StandardCharsets.UTF_8)
                else -> raw
            }
            cached = text?.let { runCatching { json.decodeFromString(ForkSpotifyTokens.serializer(), it) }.getOrNull() }
            loaded = true
            return cached
        }

        @Synchronized
        override fun saveTokens(tokens: ForkSpotifyTokens?) {
            cached = tokens
            loaded = true
            if (tokens == null) {
                persistence.saveString(KEY_TOKENS, "")
                sessionOnly = false
                return
            }
            val text = json.encodeToString(ForkSpotifyTokens.serializer(), tokens)
            val sealed = DesktopWindowsCrypto.protect(text.toByteArray(StandardCharsets.UTF_8))
            sessionOnly = storeAs(DesktopPlatform.isWindows, sealed?.let { SEALED + Base64.getEncoder().encodeToString(it) }, text).let { kept ->
                persistence.saveString(KEY_TOKENS, kept.orEmpty())
                kept == null
            }
            if (sessionOnly) DesktopTrackLog.log("spotify web: Windows could not protect the sign-in; kept for this session only")
            runCatching { persistence.preferences.flush() } // a refresh token Spotify just rotated must survive a crash
        }

        /**
         * True when the last tokens could not be sealed on Windows and are held in memory only (audit 2026-11-28 #13):
         * the refresh token lasts until the listener removes access, so it is never written there in plain text; the
         * section says so, and the next start asks for Connect again.
         */
        @Volatile var sessionOnly = false
            private set

        /** What to write: the sealed form, else the plain one only off Windows (as the cookie is kept), else nothing. */
        internal fun storeAs(windows: Boolean, sealed: String?, plain: String): String? = sealed ?: plain.takeUnless { windows }

        override var clientId: String
            get() = persistence.string(KEY_CLIENT_ID).trim()
            set(value) = persistence.saveString(KEY_CLIENT_ID, value.trim())

        override var revoked: Boolean
            get() = persistence.boolean(KEY_REVOKED, false)
            set(value) = persistence.saveBoolean(KEY_REVOKED, value)
    }

    object Kv : ForkSpotifyKv {
        private val node: Preferences by lazy { Preferences.userRoot().node("com.music.bitchord.desktop.spotifyweb") }

        override fun getLong(key: String, default: Long): Long = node.getLong(key, default)

        override fun putLong(key: String, value: Long) = node.putLong(key, value)

        override fun getString(key: String): String? = node.get(key, null)

        override fun putString(key: String, value: String?) {
            if (value == null) node.remove(key) else node.put(key, value)
        }
    }

    object Files : ForkSpotifyFiles {
        /** As [ForkQueues]' file: the data folder, not a cache that a cleanup may empty. */
        val folder: File by lazy {
            val base = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "${System.getProperty("user.home")}/.local/share"
            File(base, "bitchord/spotify-web")
        }

        /** The core names its files itself; a separator in one would leave [folder]. */
        private fun at(name: String): File {
            require(name.isNotBlank() && name.none { it == '/' || it == '\\' } && name != "." && name != "..") { "bad file name" }
            return File(folder, name)
        }

        @Synchronized
        override fun read(name: String): String? = runCatching { at(name).takeIf(File::isFile)?.readText() }.getOrNull()

        /** Through a temp file and a move, so a crash mid-write leaves the last good copy. */
        @Synchronized
        override fun write(name: String, text: String) {
            val target = at(name)
            folder.mkdirs()
            val temp = File(folder, "$name.tmp")
            temp.writeText(text)
            try {
                java.nio.file.Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }

        @Synchronized
        override fun delete(name: String) {
            runCatching { at(name).delete() }
        }
    }

    /** The Client ID typed but not yet connected with, so the field keeps it between openings of the dialog. */
    var draftClientId: String
        get() = Kv.getString("fork_spotify_web_client_draft") ?: Tokens.clientId
        set(value) = Kv.putString("fork_spotify_web_client_draft", value.trim().ifEmpty { null })
}
