package com.music.bitchord.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bitchord.desktopapp.generated.resources.Res
import bitchord.desktopapp.generated.resources.bintang_music_black_about
import bitchord.desktopapp.generated.resources.bitchord_logo_original
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.painterResource

/**
 * Fork: Revived v1.10.1's "BitChord <version>" title (`DesktopAboutVersionTitle.kt`), in the
 * Bintang Music Black face it ships for About (`font/bintang_music_black_about.ttf`, copied
 * byte for byte; Revived's test pins its SHA-256), the same face for release and test versions.
 */
@Composable
internal fun ForkAboutVersionTitle(
    version: String,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
    fontSize: TextUnit = 32.sp,
) {
    Text(
        text = "BitChord $version",
        style = MaterialTheme.typography.headlineLarge.copy(
            fontFamily = FontFamily(Font(Res.font.bintang_music_black_about, FontWeight.Black)),
            fontSynthesis = FontSynthesis.None,
            fontSize = fontSize,
            letterSpacing = 0.sp,
        ),
        fontWeight = FontWeight.Black,
        color = color,
        textAlign = textAlign,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Fork: the header card Revived v1.10.1 puts at the top of "About BitChord"
 * (`DesktopAboutHeaderCard` in its DesktopSettingsScreen.kt): the white waveform on a soft
 * gradient, then the version title. Revived's card also carries the GitHub/Discord/Licenses links;
 * ours keeps those in the footer under the page, and puts our build number under the title
 * instead (the fork's updater offers by build, [ForkUpdater.currentBuild]). Our PC is dark only,
 * so it is always Revived's dark-mode logo (`bitchord_logo_original.svg`).
 *
 * Only on About's own page: in Settings search results ([LocalSettingsQuery] set) it would be a
 * banner over unrelated rows.
 */
@Composable
internal fun ForkAboutHeaderCard() {
    if (LocalSettingsQuery.current.isNotBlank()) return
    val version = DesktopUpdateChecker.currentVersion
    val build = ForkUpdater.currentBuild
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp)
            .height(IntrinsicSize.Min)
            .heightIn(min = 112.dp)
            .forkRevivedSettingsCard(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(136.dp)
                .fillMaxHeight()
                .background(Brush.horizontalGradient(listOf(DesktopForeground.copy(alpha = 0.06f), Color.Transparent))),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(Res.drawable.bitchord_logo_original),
                contentDescription = "BitChord",
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 56.dp, height = 38.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f).padding(start = 12.dp, end = 24.dp, top = 22.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            ForkAboutVersionTitle(version = version, color = DesktopForeground, textAlign = TextAlign.Start, fontSize = 28.sp)
            Text(
                if (build > 0) "Build $build" else "Local build",
                style = MaterialTheme.typography.labelSmall,
                color = DesktopSecondary,
            )
        }
    }
}
