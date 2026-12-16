package com.music.bitchord.fork

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.components.FieldConfig
import com.music.bitchord.ui.components.ServerEditorHost
import dev.chrisbanes.haze.HazeState

/*
 * Fork: upstream's WebDAV and SMB server editors, moved out of `BitChordApp` (MainActivity.kt) whole
 * and unchanged but for `onClose()` in place of `showWebDavEditor = false` / `showSmbEditor = false`.
 *
 * Why: `BitChordApp` is one composable at the JVM's 64 KB limit on a method's bytecode (upstream
 * moves pieces out of it for the same reason, e.g. `LastfmSignInHost` in v1.11). After the v1.11
 * merge the fork's hook lines put it over: `:app` failed with "Method too large: BitChordApp".
 * These two blocks are self-contained (they read settings and the haze state only), so each is
 * its own composable here and `BitChordApp` keeps a one-line call.
 */

/** The WebDAV server editor; [onClose] when it is saved or dismissed. */
@Composable
fun ForkWebDavEditor(hazeState: HazeState, onClose: () -> Unit) {
    BackHandler { onClose() }
    ServerEditorHost(
        hazeState = hazeState,
        title = stringResource(R.string.webdav),
        description = stringResource(R.string.webdav_description),
        fields = listOf(
            FieldConfig(
                initial = AppSettings.webdavUrl.value,
                placeholder = stringResource(R.string.webdav_server_url_hint),
                keyboardType = KeyboardType.Uri,
            ),
            FieldConfig(
                initial = AppSettings.webdavUsername.value,
                placeholder = stringResource(R.string.username),
            ),
            FieldConfig(
                initial = AppSettings.webdavPassword.value,
                placeholder = stringResource(R.string.password),
                keyboardType = KeyboardType.Password,
                isPassword = true,
            ),
        ),
        canSubmit = { it[0].isNotBlank() },
        testFailedRes = R.string.webdav_test_failed,
        onTest = { (url, username, password) ->
            com.music.bitchord.data.webdav.WebDavRepository.testConnection(
                url.trim(),
                username.trim(),
                password,
            )
        },
        onSave = { (url, username, password) ->
            AppSettings.setWebDavUrl(url.trim())
            AppSettings.setWebDavUsername(username.trim())
            AppSettings.setWebDavPassword(password)
            onClose()
        },
        onDismiss = { onClose() },
    )
}

/** The SMB share editor; [onClose] when it is saved or dismissed. */
@Composable
fun ForkSmbEditor(hazeState: HazeState, onClose: () -> Unit) {
    BackHandler { onClose() }
    ServerEditorHost(
        hazeState = hazeState,
        title = stringResource(R.string.smb),
        description = stringResource(R.string.smb_description),
        fields = listOf(
            FieldConfig(
                initial = AppSettings.smbHost.value,
                placeholder = stringResource(R.string.smb_server_hint),
                keyboardType = KeyboardType.Uri,
            ),
            FieldConfig(
                initial = AppSettings.smbShare.value,
                placeholder = stringResource(R.string.smb_share_hint),
            ),
            FieldConfig(
                initial = AppSettings.smbBasePath.value,
                placeholder = stringResource(R.string.smb_folder_hint),
            ),
            FieldConfig(
                initial = AppSettings.smbUsername.value,
                placeholder = stringResource(R.string.username),
            ),
            FieldConfig(
                initial = AppSettings.smbPassword.value,
                placeholder = stringResource(R.string.password),
                keyboardType = KeyboardType.Password,
                isPassword = true,
            ),
        ),
        canSubmit = { it[0].isNotBlank() && it[1].isNotBlank() },
        testFailedRes = R.string.smb_test_failed,
        onTest = { (host, share, folder, username, password) ->
            com.music.bitchord.data.smb.SmbRepository.testConnection(
                host.trim(),
                share.trim(),
                folder.trim(),
                username.trim(),
                password,
            )
        },
        onSave = { (host, share, folder, username, password) ->
            AppSettings.setSmbHost(host.trim())
            AppSettings.setSmbShare(share.trim())
            AppSettings.setSmbBasePath(folder.trim())
            AppSettings.setSmbUsername(username.trim())
            AppSettings.setSmbPassword(password)
            onClose()
        },
        onDismiss = { onClose() },
    )
}
