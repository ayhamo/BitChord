package com.music.bitchord.fork

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.PillTextField

/**
 * Fork: Last.fm sign-in on a build with no Last.fm app key of its own.
 *
 * Upstream's releases are built with its Last.fm key and secret (`LASTFM_API_KEY`/`LASTFM_SECRET`
 * repo secrets → `BuildConfig`), and the phone's login sends only those. The fork's builds have no
 * such secrets, so `BuildConfig` is empty, `auth.getMobileSession` went out with no key and Last.fm
 * refused it: "Last.fm login doesn't work on the fork, works on main" (reported 2026-11-27). The PC
 * already asks for the listener's own key and secret when its build has none
 * (`DesktopScrobbling.hasBuiltInLastFmKey`); this is the phone's same fallback: the login alert
 * shows two more fields, kept in AppSettings' encrypted store (`setLastfmApiKey`/`setLastfmSecret`),
 * which [AppSettings.lastfmApiKey] already prefers over `BuildConfig`. A key comes from
 * last.fm/api/account/create; the listener types it, nothing is filled in for them.
 */
class ForkLastfmKey internal constructor(initialKey: String, initialSecret: String) {
    var apiKey by mutableStateOf(initialKey)
    var secret by mutableStateOf(initialSecret)

    /** The fields are shown: this build carries no key of its own. */
    val needed: Boolean get() = !hasBuiltIn()

    /** Sign-in can go: the build has a key, or both fields are filled. */
    val ready: Boolean get() = !needed || (apiKey.isNotBlank() && secret.isNotBlank())

    /** Before the login: the typed key and secret become the ones [AppSettings] hands to `LastFM`. */
    fun save() {
        if (!needed) return
        AppSettings.setLastfmApiKey(apiKey.trim())
        AppSettings.setLastfmSecret(secret.trim())
    }

    companion object {
        fun hasBuiltIn(): Boolean = BuildConfig.LASTFM_API_KEY.isNotBlank() && BuildConfig.LASTFM_SECRET.isNotBlank()
    }
}

@Composable
fun rememberForkLastfmKey(): ForkLastfmKey = remember {
    val built = ForkLastfmKey.hasBuiltIn()
    ForkLastfmKey(
        if (built) "" else AppSettings.lastfmApiKey.value,
        if (built) "" else AppSettings.lastfmSecret.value,
    )
}

/** The two fields under the password, only when the build has no key. */
@Composable
fun ForkLastfmKeyFields(key: ForkLastfmKey?, enabled: Boolean) {
    if (key == null || !key.needed) return
    Spacer(Modifier.height(8.dp))
    PillTextField(
        value = key.apiKey,
        onValueChange = { key.apiKey = it },
        placeholder = "Last.fm API key",
        enabled = enabled,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
    )
    Spacer(Modifier.height(8.dp))
    PillTextField(
        value = key.secret,
        onValueChange = { key.secret = it },
        placeholder = "Last.fm shared secret",
        enabled = enabled,
        isPassword = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
}

/** The alert's description when the fields are shown. */
const val FORK_LASTFM_KEY_NOTE = "This build has no Last.fm app key. Enter your own API key and shared secret from last.fm/api/account/create."
