package com.music.bitchord.fork

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.spotify.ForkSpotifyFiles
import com.music.bitchord.data.spotify.ForkSpotifyKv
import com.music.bitchord.data.spotify.ForkSpotifyTokenStore
import com.music.bitchord.data.spotify.ForkSpotifyTokens
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val FORK_SPOTIFY_PREFS = "bitchord_fork_spotify"

/**
 * Fork: where the phone keeps the Spotify Web API connection (the shared [com.music.bitchord.data.spotify.ForkSpotifySync]'s
 * three stores), ported from Prism's `data/spotify/SpotifyStore.kt`.
 *
 * - Tokens ([ForkSpotifyPhoneTokens]): AES-GCM under an Android Keystore key, in a file in
 *   [Context.getNoBackupFilesDir]. That directory is never in Android's backups or device transfers, so no
 *   `backup_rules.xml` / `data_extraction_rules.xml` line is needed (and a sealed copy restored elsewhere couldn't be
 *   opened anyway: the key never leaves this phone). The app's own Export data ([ForkBackup]) carries only
 *   `ForkSettings`, so it never sees these either.
 * - The rest ([ForkSpotifyPhoneKv], prefs [FORK_SPOTIFY_PREFS]): the Client ID (public in PKCE), the switches, guards,
 *   cursors and the account's id and name. No secret; the pending sign-in's verifier lives here only for the minutes a
 *   sign-in waits, as in the shared code.
 * - The features' files ([ForkSpotifyPhoneFiles]): `filesDir/fork-spotify/`, written atomically.
 */
class ForkSpotifyPhoneKv(private val prefs: SharedPreferences) : ForkSpotifyKv {
    override fun getLong(key: String, default: Long): Long = runCatching { prefs.getLong(key, default) }.getOrDefault(default)
    override fun putLong(key: String, value: Long) {
        prefs.edit().apply { if (value == 0L) remove(key) else putLong(key, value) }.apply()
    }
    override fun getString(key: String): String? = runCatching { prefs.getString(key, null) }.getOrNull()
    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

class ForkSpotifyPhoneFiles(private val dir: File) : ForkSpotifyFiles {
    override fun read(name: String): String? = File(dir, name).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    override fun write(name: String, text: String) {
        dir.mkdirs()
        val target = File(dir, name)
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            // Some file systems won't rename over an existing file.
            target.delete()
            if (!tmp.renameTo(target)) { target.writeText(text); tmp.delete() }
        }
    }

    override fun delete(name: String) { File(dir, name).delete() }
}

/**
 * The tokens, sealed. Kept decrypted in memory once read ([ForkSpotifySync.connected] asks for them often), and
 * written straight through on every change.
 */
class ForkSpotifyPhoneTokens(private val file: File, private val prefs: SharedPreferences) : ForkSpotifyTokenStore {

    @Serializable
    private data class Sealed(
        val access: String? = null,
        val refresh: String? = null,
        val expiresAt: Long = 0,
        val scope: String = "",
        val revoked: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    @Volatile private var loaded = false
    @Volatile private var plain: ForkSpotifyTokens? = null
    @Volatile private var revokedNow = false

    private fun ensure() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val s = file.takeIf { it.isFile }?.let { f -> runCatching { json.decodeFromString(Sealed.serializer(), f.readText()) }.getOrNull() }
            revokedNow = s?.revoked == true
            plain = if (s?.access == null) null else Box.open(s.access)?.let { access ->
                ForkSpotifyTokens(access, s.refresh?.let(Box::open), s.expiresAt, s.scope)
            }
            // Present but unreadable (the key is gone): treated as not connected; the listener connects again.
            if (s?.access != null && plain == null) Log.w(TAG, "Spotify tokens could not be opened; connect again")
            loaded = true
        }
    }

    /**
     * Sealing is inside the `runCatching` too (audit 2026-11-28 #8): a Keystore error used to escape from here after
     * [plain] had changed, failing the request whose refresh had just succeeded. Now the tokens stay in memory for this
     * process (the only copy Spotify still honours after a rotation) and the failure is logged.
     */
    private fun persist() {
        val t = plain
        runCatching {
            val s = Sealed(
                access = t?.access?.let(Box::seal),
                refresh = t?.refresh?.let(Box::seal),
                expiresAt = t?.expiresAt ?: 0,
                scope = t?.scope.orEmpty(),
                revoked = revokedNow,
            )
            file.parentFile?.mkdirs()
            if (t == null && !revokedNow) { file.delete(); return }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(Sealed.serializer(), s))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }.onFailure { Log.w(TAG, "Spotify tokens not saved: ${it.javaClass.simpleName}") }
    }

    override fun loadTokens(): ForkSpotifyTokens? { ensure(); return plain }

    override fun saveTokens(tokens: ForkSpotifyTokens?) {
        synchronized(lock) {
            ensure()
            plain = tokens
            persist()
            if (tokens == null) Box.forget()
        }
    }

    override var clientId: String
        get() = prefs.getString(CLIENT_ID, "").orEmpty()
        set(v) { prefs.edit().putString(CLIENT_ID, v.trim()).apply() }

    override var revoked: Boolean
        get() { ensure(); return revokedNow }
        set(v) {
            synchronized(lock) {
                ensure()
                if (revokedNow != v) { revokedNow = v; persist() }
            }
        }

    /** AES-GCM under a key in the Android Keystore ([ALIAS]); the key never leaves the phone. */
    private object Box {
        private const val ALIAS = "bitchord_fork_spotify_tokens"
        private const val IV = 12

        private fun key(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val gen = KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                android.security.keystore.KeyGenParameterSpec.Builder(
                    ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build(),
            )
            return gen.generateKey()
        }

        fun seal(plain: String): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            return java.util.Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
        }

        fun open(sealed: String): String? = runCatching {
            val all = java.util.Base64.getDecoder().decode(sealed)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, IV)) }
            String(cipher.doFinal(all, IV, all.size - IV), Charsets.UTF_8)
        }.getOrNull()

        /** Disconnect: the key goes with the tokens. */
        fun forget() { runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } }
    }

    companion object {
        private const val TAG = "BitChordSpotify"
        private const val CLIENT_ID = "spotify_client_id"
        const val FILE = "fork-spotify-auth.json"
    }
}
