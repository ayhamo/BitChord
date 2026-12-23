package com.music.bitchord.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.bitchord.data.settings.MixDeck
import java.util.Locale
import kotlin.math.roundToInt

/*
 * Fork: the Automix overview's card in Spotify's look (spec/automix/editor.md §14, asked for 2026-11-28: "can we
 * change automix overview to be like spotify? in terms of theme, but keep the legend below?"). The pieces the card
 * is made of; [forkEditorCard] in ForkTransitionEditor.kt lays them out and feeds them the plan. Only the look:
 * every control and rule of §1-§13 is where ForkTransitionEditor.kt keeps it.
 */

/** §14 rule 1: the card's background (Spotify's editor screen, #121212 since spec c519759; #181818 before) and its secondary text. */
private val CardColor = EditorCardColor
private val CardGrey = Color(0xFFB3B3B3)

/** §14 rule 8: the key pill's teal. */
private val KeyTeal = Color(0xFF1ED7B5)

/** §14 rule 6 (revised): Spotify's rounded-rectangle play button, 44 x 30 with 12 dp corners on #464646. */
internal val PlayButtonWidth = 44.dp
internal val PlayButtonHeight = 30.dp
private val PlayButtonColor = Color(0xFF464646)

/** §14 rule 7 (revised): the length pill's background. */
private val PillColor = Color(0xFF393838)

/** §14 rule 1: one dark rounded card (16 dp corners, no border) holding the songs' rows and the drawing. */
@Composable
internal fun EditorCardBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardColor)
            .padding(vertical = 12.dp),
        content = content,
    )
}

/**
 * §14 rule 2: a song's row: the cover (40 dp, 4 dp corners), the title (white, one line, cut with an ellipsis) over
 * the artist, and at the row's end the BPM, the key pill and the duration. A song with no tempo shows no BPM, one
 * with no key no pill; no song (a blank title) is "Nothing queued".
 */
@Composable
internal fun EditorSongRow(deck: MixDeck, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (deck.title.isEmpty()) {
            Text("Nothing queued", color = CardGrey, fontSize = 13.sp)
            return@Row
        }
        AsyncImage(
            model = deck.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.White.copy(alpha = 0.08f)),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                deck.title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(deck.artist, color = CardGrey, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        if (deck.bpm > 0) {
            Text("${deck.bpm.roundToInt()} BPM", color = CardGrey, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.width(8.dp))
        }
        keyPillCode(deck)?.let { code ->
            KeyPill(code, deck.key.trim())
            Spacer(Modifier.width(8.dp))
        }
        val duration = songDuration(deck.durationMs)
        if (duration.isNotEmpty()) Text(duration, color = CardGrey, fontSize = 12.sp, maxLines = 1)
    }
}

/** §14 rule 2: m:ss ("3:07"), blank for an unknown length. */
internal fun songDuration(ms: Long): String {
    if (ms <= 0L) return ""
    val s = ms / 1000
    return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

/** §14 rule 19: no pill under a key confidence of 0.5. */
internal const val KEY_PILL_MIN_CONFIDENCE = 0.5

/**
 * The Camelot code [deck]'s pill shows, or null for no pill: no key (MixDeck.key is blank when the analysis isn't
 * usable), a name with no Camelot code, or (§14 rule 19, extension b2c2cca) a key confidence under
 * [KEY_PILL_MIN_CONFIDENCE]. The confidence is the native analyser's r, the winning key table's correlation with the
 * song's pitch profile (fork_key_strength.h, 2026-11-28), on the extension's scale; before that it was a 0.001-0.035
 * score gap and the floor was left out because it hid every key.
 */
internal fun keyPillCode(deck: MixDeck): String? =
    if (deck.keyConfidence >= KEY_PILL_MIN_CONFIDENCE) ForkCamelot.code(deck.key) else null

/**
 * §14 rule 8: the Camelot code in a teal pill; the key's name ("F# major") is its tooltip on the PC (hover) and its
 * content description on the phone (a long-press shows the same tooltip there). Which keys get one: [keyPillCode].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyPill(code: String, name: String) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            PlainTooltip(containerColor = Color(0xFF282828), contentColor = Color.White) {
                Text(name, color = Color.White)
            }
        },
        state = rememberTooltipState(),
        focusable = false,
    ) {
        Text(
            code,
            color = KeyTeal,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .semantics { contentDescription = name }
                .clip(RoundedCornerShape(50))
                .background(KeyTeal.copy(alpha = 0.2f))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

/**
 * §14 rule 6 (revised in spec c519759; extension plus.css `.vivi-amx-ov-play`): Spotify's play button, a #464646
 * rounded rectangle (44 x 30, 12 dp corners) with a white ▶ (Preview) or ■ (pause). Drawn shapes, not the ▶ / ■
 * characters, which Android draws as colour emoji.
 */
@Composable
internal fun EditorPlayButton(stop: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(PlayButtonWidth, PlayButtonHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(12.dp))
            .background(PlayButtonColor)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = if (stop) "Pause" else "Preview the mix" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(13.dp)) {
            if (stop) {
                val side = size.minDimension * 0.82f
                drawRect(Color.White, Offset((size.width - side) / 2, (size.height - side) / 2), Size(side, side))
            } else {
                // the triangle's centre of mass a little right of the box's, so it reads as centred
                val h = size.height
                val w = h * 0.9f
                val left = (size.width - w) / 2 + w * 0.12f
                val p = Path().apply {
                    moveTo(left, 0f)
                    lineTo(left + w, h / 2)
                    lineTo(left, h)
                    close()
                }
                drawPath(p, Color.White)
            }
        }
    }
}

/**
 * §14 rule 7 (revised in spec c519759; extension plus.css `.vivi-amx-ov-pill`): the "N bars ⌄" pill, white text on
 * #393838 with Spotify's thin chevron drawn beside it (a drawn stroke: the ⌄ character is missing from many fonts),
 * that opens the length choices of §6 as a list. A pick is the same edit the Length chips made.
 */
@Composable
internal fun LengthPill(
    text: String,
    options: List<Int>,
    label: (Int) -> String,
    selected: Int,
    enabled: (Int) -> Boolean,
    pillEnabled: Boolean,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .alpha(if (pillEnabled) 1f else 0.4f)
                .clip(RoundedCornerShape(50))
                .background(PillColor)
                .clickable(enabled = pillEnabled) { open = true }
                .padding(start = 14.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            // the extension's chevron: M2.5 4.5 6 8l3.5-3.5 in a 12 x 12 box, stroke 1.3, round caps
            Canvas(Modifier.size(12.dp)) {
                val u = size.width / 12f
                val chevron = Path().apply {
                    moveTo(2.5f * u, 4.5f * u)
                    lineTo(6f * u, 8f * u)
                    lineTo(9.5f * u, 4.5f * u)
                }
                drawPath(chevron, Color.White, style = Stroke(1.3f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (o in options) {
                DropdownMenuItem(
                    text = { Text(label(o), fontWeight = if (o == selected) FontWeight.SemiBold else FontWeight.Normal) },
                    enabled = enabled(o),
                    onClick = {
                        open = false
                        onPick(o)
                    },
                )
            }
        }
    }
}

/**
 * §14 rule 10 (revised): the legend under the card: Low, Mid, High as squares in rule 3's colours (Mid in its orange
 * edge colour, the one that reads at swatch size), Volume, EQ, Filter, Effects as Spotify's short vertical bars in
 * rule 5's, then the clock. It wraps on a narrow phone rather than cutting the clock off.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorLegend(clock: String, textColor: Color, modifier: Modifier = Modifier) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((label, color, band) in listOf(
            Triple("Low", WaveLow, true), Triple("Mid", WaveMidEdge, true), Triple("High", WaveHigh, true),
            Triple("Volume", VolumeColor, false), Triple("EQ", EqColor, false),
            Triple("Filter", EffectColor, false), Triple("Effects", FxColor, false),
        )) {
            Row(Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (band) Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(color)) else LaneBar(color)
                Spacer(Modifier.width(5.dp))
                Text(label, color = textColor, fontSize = 11.sp)
            }
        }
        Row(Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(clock, color = textColor, fontSize = 11.sp, maxLines = 1)
        }
    }
}

/** §14 rule 10: a lane's swatch, Spotify's short vertical bar (3 x 12, rounded), in the legend and Customize's rows. */
@Composable
internal fun LaneBar(color: Color) {
    Box(Modifier.size(3.dp, 12.dp).clip(RoundedCornerShape(2.dp)).background(color))
}
