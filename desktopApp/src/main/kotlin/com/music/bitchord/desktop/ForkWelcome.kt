package com.music.bitchord.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bitchord.desktopapp.generated.resources.Res
import bitchord.desktopapp.generated.resources.bitchord_logo_original
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

/**
 * Fork: the PC's first-run welcome, now Revived v1.10.1's intro (`DesktopWelcomeScreen.kt`) in
 * place of the phone's welcome pages we drew before (a Listen Together name, then the YouTube
 * sign-in, over the phone's mesh): one card over the window, the BitChord mark alone first, then
 * shrinking and rising in one motion, the title, and "Connect YouTube Music", "Connect Spotify"
 * and "Skip For Now" / "Start Listening" in turn. Its only way out is that last button: no click
 * outside and no Escape, as in Revived. "Reduce animation" shows it at once.
 *
 * When it shows is ours, not Revived's: Revived keys its marker to the launcher file
 * (`DesktopWelcomeOnboarding.kt`), so every update or new portable copy greets again. Ours stays
 * the one flag [KEY] (the phone's `onboarding_complete`) that the earlier welcome set, so a PC
 * that has been through it never sees this one; a new install, or "Reset all app data", does.
 * The flag is this machine's, as the phone keeps its own out of a backup (`AppSettings.DEVICE_LOCAL`):
 * [ForkBackup] neither exports nor overwrites it, and importing a backup counts as having been
 * through it ([markDone]).
 *
 * The buttons reuse what Settings uses: YouTube opens the PC's own sign-in dialog, drawn over this
 * card ([Host]'s onSignIn); Spotify starts the same `sp_dc` sign-in window as Settings > Account.
 * A connected account turns its button green, as Revived's does.
 *
 * `BITCHORD_SHOW_WELCOME=1` in the environment shows it once more without resetting anything
 * (Revived's developer preview switch, [forceRequested]).
 */
internal object ForkWelcome {

    const val KEY = "onboarding_complete"

    private const val FORCE_ENV = "BITCHORD_SHOW_WELCOME"

    private val _done = MutableStateFlow(
        !forceRequested(System.getenv(FORCE_ENV)) &&
            runCatching { DesktopPersistence().boolean(KEY, false) }.getOrDefault(false),
    )
    val done: StateFlow<Boolean> = _done

    fun markDone() {
        runCatching { DesktopPersistence().saveBoolean(KEY, true) }
        _done.value = true
    }

    /** Revived's `DesktopWelcomeOnboarding.forceRequested`. */
    internal fun forceRequested(value: String?): Boolean = when (value?.trim()?.lowercase(Locale.ROOT)) {
        "1", "true", "yes" -> true
        else -> false
    }

    /** The welcome card; nothing once it has been through. Call last but the dialogs it opens. */
    @Composable
    fun Host(
        signedIn: Boolean,
        onSignIn: () -> Unit,
        spotifyConnected: Boolean = false,
        spotifyBusy: Boolean = false,
        spotifyError: String? = null,
        onSpotify: () -> Unit = {},
    ) {
        val finished by done.collectAsState()
        if (finished) return
        ForkWelcomeIntro(
            youtubeConnected = signedIn,
            spotifyConnected = spotifyConnected,
            busy = if (spotifyBusy) "spotify" else null,
            error = spotifyError,
            onYouTube = onSignIn,
            onSpotify = onSpotify,
            onFinish = ::markDone,
        )
    }
}

/** Revived's `DesktopWelcomeScreen`, over our dialog card and palette (the PC is dark only). */
@Composable
private fun ForkWelcomeIntro(
    youtubeConnected: Boolean,
    spotifyConnected: Boolean,
    busy: String?,
    error: String?,
    onYouTube: () -> Unit,
    onSpotify: () -> Unit,
    onFinish: () -> Unit,
) {
    val reduceMotion by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val start = if (reduceMotion) 1f else 0f
    val logoMotion = remember { Animatable(start) }
    val titleMotion = remember { Animatable(start) }
    val subtitleMotion = remember { Animatable(start) }
    val youtubeMotion = remember { Animatable(start) }
    val spotifyMotion = remember { Animatable(start) }
    val finishMotion = remember { Animatable(start) }
    val ease = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            listOf(logoMotion, titleMotion, subtitleMotion, youtubeMotion, spotifyMotion, finishMotion)
                .forEach { it.snapTo(1f) }
        } else {
            // The mark stands alone first, then shrinks and rises in *one* motion.
            delay(1200)
            launch { logoMotion.animateTo(1f, tween(1550, easing = ease)) }
            delay(1220)
            launch { titleMotion.animateTo(1f, tween(740, easing = ease)) }
            delay(170)
            launch { subtitleMotion.animateTo(1f, tween(740, easing = ease)) }
            delay(160)
            launch { youtubeMotion.animateTo(1f, tween(740, easing = ease)) }
            delay(130)
            launch { spotifyMotion.animateTo(1f, tween(740, easing = ease)) }
            delay(130)
            launch { finishMotion.animateTo(1f, tween(740, easing = ease)) }
        }
    }

    // Dismissed only through its own button, never by a click outside.
    DesktopDialogPanel(onDismiss = {}, maxWidth = 460) {
        Box(Modifier.fillMaxWidth().heightIn(min = 445.dp), contentAlignment = Alignment.TopCenter) {
            Image(
                painter = painterResource(Res.drawable.bitchord_logo_original),
                contentDescription = "BitChord",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 22.dp)
                    .size(width = 130.dp, height = 95.dp)
                    .graphicsLayer {
                        val progress = logoMotion.value
                        val scale = 1f - 0.57f * progress
                        scaleX = scale
                        scaleY = scale
                        translationY = (1f - progress) * 155.dp.toPx()
                    },
            )
            Column(
                Modifier.fillMaxWidth().padding(start = 26.dp, end = 26.dp, top = 113.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Welcome to BitChord",
                    style = MaterialTheme.typography.headlineMedium,
                    color = DesktopForeground,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .alpha(titleMotion.value)
                        .graphicsLayer { translationY = (1f - titleMotion.value) * 17.dp.toPx() },
                )
                Spacer(Modifier.height(7.dp))
                Text(
                    "Your music, your way. Let's get you connected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = DesktopSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .alpha(subtitleMotion.value)
                        .graphicsLayer { translationY = (1f - subtitleMotion.value) * 14.dp.toPx() },
                )
                Spacer(Modifier.height(33.dp))
                WelcomeAction(
                    text = if (youtubeConnected) "✓  YouTube Music Connected" else "Connect YouTube Music",
                    connected = youtubeConnected,
                    enabled = busy == null && !youtubeConnected && youtubeMotion.value >= 0.99f,
                    progress = youtubeMotion.value,
                    onClick = onYouTube,
                )
                Spacer(Modifier.height(12.dp))
                WelcomeAction(
                    text = when {
                        spotifyConnected -> "✓  Spotify Connected"
                        busy == "spotify" -> "Connecting Spotify…"
                        else -> "Connect Spotify"
                    },
                    connected = spotifyConnected,
                    enabled = busy == null && !spotifyConnected && spotifyMotion.value >= 0.99f,
                    progress = spotifyMotion.value,
                    onClick = onSpotify,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth()
                        .alpha(finishMotion.value)
                        .graphicsLayer { translationY = (1f - finishMotion.value) * 16.dp.toPx() },
                ) {
                    OutlinedButton(
                        onClick = onFinish,
                        enabled = busy == null && finishMotion.value >= 0.99f,
                        modifier = Modifier.fillMaxWidth().height(49.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(
                            if (youtubeConnected || spotifyConnected) "Start Listening" else "Skip For Now",
                            color = DesktopForeground,
                        )
                    }
                }
                Spacer(Modifier.height(13.dp))
                when {
                    busy != null -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = DesktopForeground,
                        )
                        Text(
                            "Finish signing in in the browser window",
                            color = DesktopSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    error != null -> Text(
                        error,
                        color = DesktopDestructive,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                    else -> Text(
                        "You can connect both accounts later in Settings.",
                        color = DesktopSecondary,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.alpha(finishMotion.value),
                    )
                }
            }
        }
    }
}

/** Revived's `WelcomeAction`: an accent button that turns green once its account is connected. */
@Composable
private fun WelcomeAction(
    text: String,
    connected: Boolean,
    enabled: Boolean,
    progress: Float,
    onClick: () -> Unit,
) {
    val connectedBackground = Color(0xFF254A37)
    val connectedForeground = Color(0xFFB8F4CF)
    Box(
        Modifier.fillMaxWidth()
            .alpha(progress)
            .graphicsLayer { translationY = (1f - progress) * 20.dp.toPx() },
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(49.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (connected) connectedBackground else DesktopAccent,
                contentColor = if (connected) connectedForeground else ForkTheme.palette.onAccent,
                disabledContainerColor = if (connected) connectedBackground else ForkTheme.palette.surfaceRaised,
                disabledContentColor = if (connected) connectedForeground else DesktopSecondary,
            ),
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}
