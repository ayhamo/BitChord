package com.music.bitchord.fork

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.spotify.ForkSpotifyFeature
import com.music.bitchord.data.spotify.ForkSpotifyFeatureStatus
import com.music.bitchord.data.spotify.ForkSpotifyGuard
import com.music.bitchord.data.spotify.ForkSpotifyLikesPlan
import com.music.bitchord.data.spotify.ForkSpotifyMatchStatus
import com.music.bitchord.data.spotify.ForkSpotifyOAuth
import com.music.bitchord.data.spotify.ForkSpotifyStatus
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.spotify_logo
import com.music.bitchord.ui.components.IosSwitch
import com.music.bitchord.ui.components.PillTextField
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.screens.DestructiveRow
import com.music.bitchord.ui.screens.RowDivider
import com.music.bitchord.ui.screens.SettingsGroup
import com.music.bitchord.ui.screens.SettingsRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

/**
 * Fork: "Spotify (your own app)" on the Account page, Prism's connect sheet and Spotify page
 * (`ui/screens/settings/AccountsSharingPage.kt:129-211, 342-531`) in BitChord's settings look, plus Prism's
 * "Bring your history" picker (`ui/screens/BringHistoryScreen.kt`) for Spotify's data download.
 *
 * Separate from upstream's Spotify row above it (the web-player cookie, for canvases and mixes): this one signs in
 * with the listener's own developer app over the official Web API. Every switch starts off.
 */
@Composable
fun ForkSpotifySettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by ForkSpotifyPhone.status.collectAsStateWithLifecycle()
    val connect by ForkSpotifyPhone.connect.collectAsStateWithLifecycle()
    val busy by ForkSpotifyPhone.busy.collectAsStateWithLifecycle()
    var clientId by rememberSaveable { mutableStateOf(ForkSpotifyPhone.clientId) }
    var fieldError by remember { mutableStateOf<String?>(null) }
    var askDisconnect by remember { mutableStateOf(false) }
    var likesDryRun by remember { mutableStateOf<DryRun?>(null) }
    var importState by remember { mutableStateOf<ImportState?>(null) }

    LaunchedEffect(connect) { ForkSpotifyPhone.refreshAsync() }

    val s = status
    val connected = s?.connected == true
    val revoked = s?.revoked == true

    fun begin() {
        fieldError = ForkSpotifyPhone.startConnect(context, clientId)
    }

    SettingsGroup(
        header = "Spotify (your own app)",
        footer = "Uses a Spotify developer app you create yourself (Development Mode: you plus up to 5 users you add, " +
            "and the app's owner needs Premium since February 2026). Liked songs, playlist copies, recent plays and " +
            "your top lists, each behind its own switch. Copies on YouTube Music are private playlists.",
    ) {
        if (!connected) {
            if (revoked) {
                SettingsRow(
                    icon = SfIcons.Warning,
                    title = "Access was taken back",
                    subtitle = "Spotify no longer accepts this connection (removed in your account, or the app was deleted). Connect again.",
                )
                RowDivider()
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                PillTextField(
                    value = clientId,
                    onValueChange = { clientId = it.trim(); fieldError = null },
                    placeholder = "Client ID (32 characters)",
                    enabled = connect != ForkSpotifyPhone.Connect.Waiting,
                    container = MaterialTheme.colorScheme.background,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                )
                val shown = fieldError ?: (connect as? ForkSpotifyPhone.Connect.Failed)?.message
                    ?: if (clientId.isNotEmpty() && !CLIENT_ID.matches(clientId)) "A Client ID is 32 characters, 0-9 and a-f." else null
                if (shown != null) {
                    Text(
                        text = shown,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                    )
                }
            }
            RowDivider()
            SettingsRow(
                icon = SfIcons.Open,
                title = "Open the Spotify dashboard",
                subtitle = "Create an app, tick Web API, add the redirect URI below, then copy its Client ID here.",
                onClick = { openUrl(context, DASHBOARD) },
            )
            RowDivider()
            SettingsRow(
                icon = SfIcons.ContentCopy,
                title = "Copy redirect URI",
                subtitle = ForkSpotifyOAuth.REDIRECT_URI,
                onClick = { copy(context, ForkSpotifyOAuth.REDIRECT_URI) },
            )
            RowDivider()
            val waiting = connect == ForkSpotifyPhone.Connect.Waiting
            SettingsRow(
                iconPainter = painterResource(Res.drawable.spotify_logo),
                title = when {
                    waiting -> "Waiting for Spotify…"
                    revoked -> "Reconnect"
                    else -> "Connect"
                },
                subtitle = if (waiting) "Approve in the browser tab, then come back. Tap to cancel." else null,
                enabled = waiting || CLIENT_ID.matches(clientId),
                onClick = { if (waiting) ForkSpotifyPhone.cancelConnect() else begin() },
            )
        } else {
            SettingsRow(
                iconPainter = painterResource(Res.drawable.spotify_logo),
                title = s?.userName?.let { "Connected as $it" } ?: "Connected",
                subtitle = s?.lastRun?.takeIf { it > 0 }?.let { "Last background run ${ago(it)}" } ?: "No background run yet",
            )
            RowDivider()
            FeatureRow(
                title = "Liked songs both ways",
                line = likesLine(s!!),
                feature = s.features[ForkSpotifyFeature.LIKES],
                onToggle = { on ->
                    if (!on) ForkSpotifyPhone.setOn(ForkSpotifyFeature.LIKES, false)
                    else {
                        likesDryRun = DryRun.Loading
                        scope.launch {
                            likesDryRun = try {
                                DryRun.Ready(ForkSpotifyPhone.dryRunLikes())
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                DryRun.Failed(e.message ?: e.javaClass.simpleName)
                            }
                        }
                    }
                },
            )
            RowDivider()
            FeatureRow(
                title = "Mirror playlists to YouTube Music",
                line = playlistsLine(s),
                feature = s.features[ForkSpotifyFeature.PLAYLISTS],
                onToggle = { ForkSpotifyPhone.setOn(ForkSpotifyFeature.PLAYLISTS, it) },
            )
            RowDivider()
            FeatureRow(
                title = "Recent plays into Replay",
                line = "Spotify's last 50 plays, read every few hours; each counts as a whole play of the song.",
                feature = s.features[ForkSpotifyFeature.RECENT],
                onToggle = { ForkSpotifyPhone.setOn(ForkSpotifyFeature.RECENT, it) },
            )
            RowDivider()
            FeatureRow(
                title = "Top songs and artists",
                line = if (s.topFetchedAt > 0) "Read ${ago(s.topFetchedAt)}; read again weekly." else "Four weeks, six months and a year, read weekly.",
                feature = s.features[ForkSpotifyFeature.TOP],
                onToggle = { ForkSpotifyPhone.setOn(ForkSpotifyFeature.TOP, it) },
            )
            RowDivider()
            SettingsRow(
                icon = SfIcons.Cached,
                title = if (busy) "Syncing…" else "Sync now",
                subtitle = matchesLine(s),
                enabled = !busy && s.features.values.any { it.on },
                onClick = { ForkSpotifyPhone.syncNow() },
            )
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
            DestructiveRow(label = "Disconnect", onClick = { askDisconnect = true })
        }
    }

    // The data download works with or without a connection.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importState = ImportState.Running
        scope.launch {
            importState = try {
                ImportState.Done(ForkSpotifyHistoryImport.import(context, uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
    SettingsGroup(
        footer = "Spotify's own download of your data (Account privacy on spotify.com): the zip, or one of its " +
            "StreamingHistory JSON files. Plays from the last 36 months go into Replay; importing the same plays again counts them once.",
    ) {
        SettingsRow(
            icon = SfIcons.FileUpload,
            title = if (importState == ImportState.Running) "Importing…" else "Import Spotify data download",
            enabled = importState != ImportState.Running,
            onClick = { picker.launch(arrayOf("*/*")) },
        )
    }

    if (askDisconnect) {
        AlertDialog(
            onDismissRequest = { askDisconnect = false },
            title = { Text("Disconnect Spotify?") },
            text = { Text("The connection is forgotten here. What the features remembered is kept for this Spotify account and forgotten if another one connects. Copies on YouTube Music, likes already made and plays in Replay stay.") },
            confirmButton = { TextButton(onClick = { askDisconnect = false; ForkSpotifyPhone.disconnect() }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { askDisconnect = false }) { Text("Cancel") } },
        )
    }

    likesDryRun?.let { dr ->
        AlertDialog(
            onDismissRequest = { likesDryRun = null },
            title = { Text("Liked songs both ways") },
            text = {
                Text(
                    when (dr) {
                        DryRun.Loading -> "Comparing your liked songs on both sides…"
                        is DryRun.Failed -> "Couldn't compare: ${dr.message}"
                        is DryRun.Ready ->
                            "${dr.counts.toLikeHere} songs would be liked on YouTube Music and " +
                                "${dr.counts.toLikeOnSpotify} on Spotify. Only sure matches are ever liked; nothing is unliked."
                    },
                )
            },
            confirmButton = {
                if (dr is DryRun.Ready) {
                    TextButton(onClick = { likesDryRun = null; ForkSpotifyPhone.setOn(ForkSpotifyFeature.LIKES, true) }) { Text("Turn on") }
                }
            },
            dismissButton = { TextButton(onClick = { likesDryRun = null }) { Text("Cancel") } },
        )
    }

    when (val st = importState) {
        is ImportState.Done -> AlertDialog(
            onDismissRequest = { importState = null },
            title = { Text("Spotify history imported") },
            text = { Text(importSummary(st.result)) },
            confirmButton = { TextButton(onClick = { importState = null }) { Text("OK") } },
        )
        is ImportState.Failed -> AlertDialog(
            onDismissRequest = { importState = null },
            title = { Text("Import didn't work") },
            text = { Text(st.message) },
            confirmButton = { TextButton(onClick = { importState = null }) { Text("OK") } },
        )
        else -> Unit
    }
}

@Composable
private fun FeatureRow(title: String, line: String, feature: ForkSpotifyFeatureStatus?, onToggle: (Boolean) -> Unit) {
    val on = feature?.on == true
    SettingsRow(
        title = title,
        subtitle = listOfNotNull(line, feature?.let(::stateLine)).joinToString("\n"),
        trailing = { IosSwitch(checked = on, onCheckedChange = onToggle) },
        onClick = { onToggle(!on) },
    )
}

/** Paused, not answering, last error, last run: the parts that apply. */
private fun stateLine(f: ForkSpotifyFeatureStatus): String? {
    if (!f.on) return null
    val parts = ArrayList<String>()
    when (f.state) {
        ForkSpotifyGuard.State.PAUSED -> parts += "Paused until ${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(f.pausedUntil))}"
        ForkSpotifyGuard.State.NOT_ANSWERING -> parts += "Spotify isn't answering"
        ForkSpotifyGuard.State.OK -> Unit
    }
    f.lastError?.let { parts += "Last error: $it" }
    if (f.lastRunAt > 0) parts += "Last run ${ago(f.lastRunAt)}"
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun likesLine(s: ForkSpotifyStatus): String =
    if (s.likedHere == 0 && s.likedOnSpotify == 0 && s.likesWaiting == 0) "New likes on either side are liked on the other."
    else "${s.likedHere} liked here, ${s.likedOnSpotify} on Spotify, ${s.likesWaiting} waiting for a match."

private fun playlistsLine(s: ForkSpotifyStatus): String {
    val base = if (s.mirrored > 0) "${s.mirrored} playlists copied as private YouTube Music playlists." else "Your own Spotify playlists, copied as private YouTube Music playlists."
    if (s.followed.isEmpty()) return base
    val names = s.followed.take(3).joinToString(", ") { it.name } + if (s.followed.size > 3) "…" else ""
    return "$base ${s.followed.size} followed (not mirrorable: since February 2026 Spotify lets an app read only playlists you own or collaborate on): $names"
}

private fun matchesLine(s: ForkSpotifyStatus): String {
    val m = s.matches
    val total = m.values.sum()
    if (total == 0) return "Reads every switched-on feature in full, on any network."
    return "Matches on YouTube Music: ${m[ForkSpotifyMatchStatus.SURE] ?: 0} sure, ${m[ForkSpotifyMatchStatus.REVIEW] ?: 0} unsure, " +
        "${m[ForkSpotifyMatchStatus.NONE] ?: 0} not found, ${m[ForkSpotifyMatchStatus.PENDING] ?: 0} waiting."
}

private fun importSummary(r: ForkSpotifyHistoryImport.Result): String = buildString {
    append("${r.read} plays read, ${r.imported} added to Replay (${r.countedPlays} count as plays, ${r.minutes} minutes) across ${r.months} months.")
    if (r.duplicates > 0) append("\n${r.duplicates} were imported before.")
    if (r.tooOld > 0) append("\n${r.tooOld} are older than the 36 months Replay keeps.")
    if (r.empty > 0) append("\n${r.empty} had no listening time.")
    if (r.droppedAccountPlays > 0) append("\n${r.droppedAccountPlays} account-data plays were left out for the extended history.")
    if (r.skippedFiles > 0) append("\n${r.skippedFiles} files in it weren't listening history.")
    val l = r.library
    if (l.liked + l.albums + l.artists + l.playlists > 0) {
        append("\nAlso in it (not applied): ${l.liked} liked songs, ${l.albums} albums, ${l.artists} artists, ${l.playlists} playlists (${l.playlistTracks} songs).")
    }
}

private fun ago(at: Long): String =
    DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().lowercase()

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun copy(context: Context, text: String) {
    runCatching {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Redirect URI", text))
        Toast.makeText(context, "Redirect URI copied", Toast.LENGTH_SHORT).show()
    }
}

private sealed interface DryRun {
    data object Loading : DryRun
    data class Ready(val counts: ForkSpotifyLikesPlan.Counts) : DryRun
    data class Failed(val message: String) : DryRun
}

private sealed interface ImportState {
    data object Running : ImportState
    data class Done(val result: ForkSpotifyHistoryImport.Result) : ImportState
    data class Failed(val message: String) : ImportState
}

private const val DASHBOARD = "https://developer.spotify.com/dashboard"
private val CLIENT_ID = Regex("[0-9a-fA-F]{32}")
