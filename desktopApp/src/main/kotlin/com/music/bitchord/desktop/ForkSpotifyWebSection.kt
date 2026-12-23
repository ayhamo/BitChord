package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.data.spotify.ForkSpotifyFeature
import com.music.bitchord.data.spotify.ForkSpotifyFeatureStatus
import com.music.bitchord.data.spotify.ForkSpotifyGuard
import com.music.bitchord.data.spotify.ForkSpotifyLikesPlan
import com.music.bitchord.data.spotify.ForkSpotifyMatchStatus
import com.music.bitchord.data.spotify.ForkSpotifyOAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.Locale

/**
 * Fork: the Spotify Web API features in the Integrations dialog, under upstream's Spotify (`sp_dc`) group, in the
 * same panel look (its row helpers are private there, so the few needed are repeated here).
 *
 * The listener brings their own developer app: Spotify's Development Mode (February 2026) allows its owner plus 5
 * hand-added users and needs the owner to have Premium, so one shared app can't serve everyone. The section walks
 * through it: the dashboard, the redirect to register, the Client ID, Connect.
 */
@Composable
internal fun ForkSpotifyWebSection() {
    val pc = ForkSpotifyWebPc
    val status by pc.status.collectAsState()
    val connecting by pc.connecting.collectAsState()
    val busy by pc.busy.collectAsState()
    val message by pc.message.collectAsState()
    var clientId by remember { mutableStateOf(ForkSpotifyWebStore.draftClientId) }
    var connectError by remember { mutableStateOf<String?>(null) }
    var askLikes by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { pc.refresh() }

    val connected = status?.connected == true
    val revoked = status?.revoked == true
    val validId = ForkSpotifyOAuth.validClientId(clientId)

    fun connect() {
        connectError = null
        runCatching { pc.connect(clientId.trim()) }.onFailure { connectError = "Could not start: ${it.message}" }
    }

    WebGroup(
        header = "Spotify Web API",
        footer = connectError ?: message ?: when {
            revoked -> "Spotify took the access back (removed in your account, or the developer app is gone). Connect again."
            connected -> null
            else -> "Uses your own Spotify developer app: create one, add ${ForkSpotifyOAuth.REDIRECT_URI} as its " +
                "redirect URI, tick Web API, and paste its Client ID. Development Mode needs Premium on the app's owner " +
                "and allows 5 added users."
        },
    ) {
        if (!connected || revoked) {
            ClientIdField(clientId, enabled = !connecting) { clientId = it.trim(); ForkSpotifyWebStore.draftClientId = it }
            if (clientId.isNotEmpty() && !validId) {
                Text(
                    "A Client ID is 32 characters, 0-9 and a-f",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesktopDestructive,
                    modifier = Modifier.padding(horizontal = panelInset(14.dp)).padding(bottom = 6.dp),
                )
            }
            DesktopCardRule()
            WebActionRow("Open the developer dashboard", "developer.spotify.com, to create the app and copy its Client ID") {
                DesktopExternalLinks.open("https://developer.spotify.com/dashboard")
            }
            DesktopCardRule()
            WebActionRow("Copy the redirect URI", ForkSpotifyOAuth.REDIRECT_URI) {
                runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(ForkSpotifyOAuth.REDIRECT_URI), null) }
            }
            DesktopCardRule()
            WebActionRow(
                title = when {
                    connecting -> "Waiting for Spotify…"
                    revoked -> "Reconnect"
                    else -> "Connect"
                },
                subtitle = when {
                    connecting -> "Finish in the browser tab. Click to cancel"
                    validId -> "Opens Spotify's sign-in in your browser"
                    else -> "Paste the Client ID first"
                },
                enabled = connecting || validId,
            ) { if (connecting) pc.cancelConnect() else connect() }
        } else {
            WebActionRow(
                title = "Connected as ${status?.userName ?: "your account"}",
                subtitle = if (ForkSpotifyWebStore.Tokens.sessionOnly) "Windows could not protect the sign-in, so it is kept until BitChord closes"
                else "Reconnect with the same or another Client ID",
            ) { connect() }
            DesktopCardRule()
            WebActionRow("Disconnect", "Forgets the sign-in; what the features kept stays for this account, copies on YouTube Music stay", destructive = true) {
                pc.disconnect()
            }
        }
    }

    val s = status
    ForkDisabledWhen(!connected || revoked) {
        WebGroup(
            header = "Spotify sync",
            footer = "Runs every 3 hours while BitChord is open. Playlists you follow but don't own can only be listed (Spotify refuses their songs in Development Mode).",
        ) {
            WebSwitchRow(
                "Liked songs both ways",
                s?.let { "${it.likedHere} here, ${it.likedOnSpotify} on Spotify" + if (it.likesWaiting > 0) ", ${it.likesWaiting} waiting for a match" else "" },
                checked = s.on(ForkSpotifyFeature.LIKES),
                enabled = connected,
            ) { on ->
                if (on) {
                    askLikes = true
                } else {
                    pc.setOn(ForkSpotifyFeature.LIKES, false)
                }
            }
            FeatureLine(s?.features?.get(ForkSpotifyFeature.LIKES))
            DesktopCardRule()
            WebSwitchRow(
                "Mirror my playlists",
                s?.let { "${it.mirrored} copied to YouTube Music (private)" + if (it.followed.isNotEmpty()) ", ${it.followed.size} followed (listed only)" else "" },
                checked = s.on(ForkSpotifyFeature.PLAYLISTS),
                enabled = connected,
            ) { pc.setOn(ForkSpotifyFeature.PLAYLISTS, it) }
            FeatureLine(s?.features?.get(ForkSpotifyFeature.PLAYLISTS))
            DesktopCardRule()
            WebSwitchRow(
                "Recent plays into Replay",
                "Spotify's last 50 plays, each counted once",
                checked = s.on(ForkSpotifyFeature.RECENT),
                enabled = connected,
            ) { pc.setOn(ForkSpotifyFeature.RECENT, it) }
            FeatureLine(s?.features?.get(ForkSpotifyFeature.RECENT))
            DesktopCardRule()
            WebSwitchRow(
                "Top songs and artists",
                s?.topFetchedAt?.takeIf { it > 0 }?.let { "Read ${ago(it)}; weekly" } ?: "Read weekly",
                checked = s.on(ForkSpotifyFeature.TOP),
                enabled = connected,
            ) { pc.setOn(ForkSpotifyFeature.TOP, it) }
            FeatureLine(s?.features?.get(ForkSpotifyFeature.TOP))
            DesktopCardRule()
            WebActionRow(
                title = if (busy) "Syncing…" else "Sync now",
                subtitle = s?.let { st ->
                    val m = st.matches
                    val last = if (st.lastRun > 0) "Last scheduled run ${ago(st.lastRun)}" else "No scheduled run yet"
                    if (m.isEmpty()) last
                    else "$last · matches: ${m[ForkSpotifyMatchStatus.SURE] ?: 0} sure, ${m[ForkSpotifyMatchStatus.REVIEW] ?: 0} to review, " +
                        "${m[ForkSpotifyMatchStatus.NONE] ?: 0} not found, ${m[ForkSpotifyMatchStatus.PENDING] ?: 0} pending"
                } ?: "",
                enabled = connected && !busy && ForkSpotifyFeature.entries.any { s.on(it) },
            ) { pc.syncNow() }
        }
    }

    WebGroup(header = "Spotify history", footer = null) {
        WebActionRow(
            "Import Spotify data download",
            "The zip (or a StreamingHistory JSON) from Spotify's Privacy page, folded into Replay; a play already there counts once",
            enabled = !busy,
        ) {
            chooseDownload()?.let(pc::importDownload)
        }
    }

    if (askLikes) LikesConfirmDialog(
        onConfirm = { askLikes = false; pc.setOn(ForkSpotifyFeature.LIKES, true) },
        onDismiss = { askLikes = false },
    )
}

private fun com.music.bitchord.data.spotify.ForkSpotifyStatus?.on(f: ForkSpotifyFeature): Boolean = this?.features?.get(f)?.on == true

/** Swing's chooser, as [DesktopLocalMusic.chooseFolder] uses: the platform's own file dialog. */
private fun chooseDownload(): java.io.File? = runCatching {
    val chooser = javax.swing.JFileChooser(java.io.File(ForkPortable.userHome, "Downloads").takeIf { it.isDirectory } ?: java.io.File(ForkPortable.userHome))
    chooser.dialogTitle = "Spotify data download"
    chooser.fileFilter = javax.swing.filechooser.FileNameExtensionFilter("Spotify data (zip, json)", "zip", "json")
    if (chooser.showOpenDialog(null) != javax.swing.JFileChooser.APPROVE_OPTION) return null
    chooser.selectedFile
}.getOrNull()

/** The counts first: turning likes on likes songs on both accounts, which isn't undone by turning it off. */
@Composable
private fun LikesConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var counts by remember { mutableStateOf<ForkSpotifyLikesPlan.Counts?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        scope.launch {
            try {
                counts = ForkSpotifyWebPc.dryRunLikes()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }
    DesktopDialogPanel(onDismiss = onDismiss, maxWidth = 400, popup = true) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp)) {
            Text("Liked songs both ways", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(
                when {
                    error != null -> "Couldn't count: $error"
                    counts == null -> "Counting your likes on both sides…"
                    else -> "${counts!!.toLikeHere} songs would be liked on YouTube Music and ${counts!!.toLikeOnSpotify} on Spotify. " +
                        "New likes on either side follow from then on. Turning this off later doesn't take likes back."
                },
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) DesktopDestructive else DesktopSecondary,
            )
        }
        DesktopCardRule()
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDismiss) { Text(DesktopStrings["cancel", "Cancel"], color = DesktopSecondary) }
            TextButton(onClick = onConfirm, enabled = counts != null) {
                Text("Turn on", color = if (counts != null) DesktopAccent else DesktopSecondary)
            }
        }
    }
}

@Composable
private fun FeatureLine(f: ForkSpotifyFeatureStatus?) {
    if (f == null || !f.on) return
    val text = when {
        f.state == ForkSpotifyGuard.State.PAUSED -> "Paused until ${clock(f.pausedUntil)}" + (f.lastError?.let { " · $it" } ?: "")
        f.lastError != null -> f.lastError
        f.state == ForkSpotifyGuard.State.NOT_ANSWERING -> "Spotify isn't answering; trying again later"
        f.lastRunAt > 0 -> "Last ran ${ago(f.lastRunAt)}"
        else -> "Not run yet"
    }
    Text(
        text.orEmpty(),
        style = MaterialTheme.typography.bodySmall,
        color = if (f.lastError != null || f.state != ForkSpotifyGuard.State.OK) DesktopDestructive else DesktopSecondary,
        modifier = Modifier.padding(start = panelInset(14.dp), end = panelInset(14.dp), bottom = 9.dp),
    )
}

private fun ago(at: Long): String {
    val min = (System.currentTimeMillis() - at).coerceAtLeast(0) / 60_000
    return when {
        min < 1 -> "just now"
        min < 60 -> "$min min ago"
        min < 48 * 60 -> "${min / 60} h ago"
        else -> "${min / (24 * 60)} days ago"
    }
}

private fun clock(at: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm", Locale.getDefault())
        .format(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()))

// ── The panel look of DesktopIntegrationsDialog (private there) ────────────────────────────────

@Composable
private fun WebGroup(header: String, footer: String?, content: @Composable () -> Unit) {
    val page = LocalDesktopPanelIsPage.current
    Column(Modifier.fillMaxWidth().padding(horizontal = panelInset(16.dp))) {
        Text(
            header.uppercase(Locale.ROOT),
            style = MaterialTheme.typography.labelSmall,
            color = DesktopSecondary,
            modifier = Modifier.padding(start = panelInset(6.dp), top = 14.dp, bottom = 6.dp),
        )
        Column(if (page) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().desktopCardInset(RoundedCornerShape(12.dp))) { content() }
        footer?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = DesktopSecondary,
                modifier = Modifier.padding(start = panelInset(6.dp), end = panelInset(6.dp), top = 6.dp),
            )
        }
    }
}

@Composable
private fun WebActionRow(title: String, subtitle: String, destructive: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().desktopRowClickable(enabled = enabled, onClick = onClick).padding(horizontal = panelInset(14.dp), vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = when { !enabled -> DesktopSecondary; destructive -> DesktopDestructive; else -> Color.White })
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = DesktopSecondary)
        }
    }
}

@Composable
private fun WebSwitchRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .desktopRowClickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = panelInset(14.dp), vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Color.White else DesktopSecondary)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = DesktopSecondary) }
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled, colors = desktopSwitchColors())
    }
}

@Composable
private fun ClientIdField(value: String, enabled: Boolean, onChange: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = panelInset(14.dp), vertical = 10.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(Color.White.copy(alpha = if (enabled) 0.08f else 0.04f))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Client ID", style = MaterialTheme.typography.bodyLarge, color = DesktopSecondary)
            BasicTextField(
                value = value,
                onValueChange = { onChange(it.filterNot(Char::isWhitespace).take(64)) },
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                cursorBrush = SolidColor(DesktopAccent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
