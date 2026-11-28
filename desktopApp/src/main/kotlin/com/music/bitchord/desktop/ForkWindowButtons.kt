package com.music.bitchord.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font as platformFont
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.prefs.Preferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Fork: Windows-style caption buttons as an Appearance choice, after BitChord Desktop Revived
 * v1.10.1 (`DesktopWindowsCaptionButtons`, DesktopWindowsNativeCaption.kt :269-470, placed at the
 * frame's top end in DesktopApp.kt :6915).
 *
 * Revived swapped its traffic lights for Windows 11's Minimize / Maximize / Close at the top right
 * outright. This fork keeps its Mac dots at the head of the sidebar as the default and offers
 * Revived's buttons beside them as "Window buttons: Mac dots / Windows", because the dots are the
 * fork's look and some like Windows' own furniture better. Saved in the fork switches' node.
 *
 * Where the Windows buttons go ([place]): there is no frame-wide overlay as in Revived (which needs
 * `captionInsetEnd` padding on every bar under it); they are the last thing in whatever bar is at
 * the top right, so nothing has to make room for them:
 * - the slim title bar, when "Title bar" is on (DesktopTitleBar, at its end instead of its start);
 * - the 34 dp title strip over the page with the floating bottom player (ForkTitleStrip);
 * - the 64 dp strip with "Enable old top music player style", top-aligned and 32 dp tall as
 *   Windows draws a tall caption, after the account button (ForkMiniPlayer).
 * The side panel (lyrics / queue) sits under those bars and its toggles are in the capsule, so
 * neither is covered. With the player sheet open no buttons show, as with the Mac dots; the
 * sheet's own ForkPlayerCaption still moves the window.
 *
 * Snap layouts: the Maximize button carries `.forkNativeCaption(label, interaction)` exactly like
 * the green dot, so fork_native_caption.cpp answers HTMAXBUTTON over it and Windows 11 shows its
 * layouts flyout. No native change: the hook already takes any rectangle Compose hands it, and
 * only one Maximize button is ever composed (the dots are hidden in this mode).
 */
internal enum class ForkCaptionStyle(val label: String) {
    MAC("Mac dots"),
    WINDOWS("Windows"),
}

/** The bars that can hold the caption buttons. */
internal enum class ForkCaptionPlace { SIDEBAR_HEAD, TITLE_BAR, TITLE_STRIP, TOP_PLAYER }

/** One Windows caption button, in the order Windows draws them. */
internal enum class ForkWindowsCaptionButton { MINIMIZE, MAXIMIZE, CLOSE }

internal object ForkWindowButtons {
    internal const val KEY = "window_buttons_style"

    const val TITLE = "Window buttons"
    const val SUBTITLE = "Mac-style dots in the sidebar, or Windows' minimize, maximize and close at the top right"

    /** Revived's DesktopWindowsCaptionMetrics.BUTTON_WIDTH, Windows 11's own caption button. */
    val BUTTON_WIDTH: Dp = 46.dp

    /** Revived's INTEGRATED_TITLE_BAR_HEIGHT: how tall the buttons are on the 64 dp top strip. */
    val TALL_STRIP_BUTTON_HEIGHT: Dp = 32.dp

    /** Windows 11's close hover and press, with a white glyph (Revived's values). */
    val CLOSE_HOVER = Color(0xFFC42B1C)
    val CLOSE_PRESSED = Color(0xFFB22719)

    private val prefs = Preferences.userRoot().node("com/music/bitchord/navidrome_fork")

    private val _style = MutableStateFlow(parse(prefs.get(KEY, null)))

    /** MAC (default): the traffic lights. WINDOWS: Revived's caption buttons at the top right. */
    val style: StateFlow<ForkCaptionStyle> = _style

    fun set(value: ForkCaptionStyle) {
        _style.value = value
        prefs.put(KEY, value.name)
        runCatching { prefs.flush() }
    }

    /** An unknown or missing value is the default, the dots. */
    internal fun parse(raw: String?): ForkCaptionStyle =
        ForkCaptionStyle.entries.firstOrNull { it.name == raw } ?: ForkCaptionStyle.MAC

    /**
     * Which bar holds the buttons. The dots keep today's places (the title bar's start when there
     * is one, else the sidebar's head); the Windows buttons go to the top right bar of the layout.
     */
    internal fun place(style: ForkCaptionStyle, titleBar: Boolean, oldTop: Boolean): ForkCaptionPlace = when {
        titleBar -> ForkCaptionPlace.TITLE_BAR
        style == ForkCaptionStyle.MAC -> ForkCaptionPlace.SIDEBAR_HEAD
        oldTop -> ForkCaptionPlace.TOP_PLAYER
        else -> ForkCaptionPlace.TITLE_STRIP
    }

    /** The accessible label, which is also what [forkNativeCaption] keys the snap layouts on. */
    internal fun label(button: ForkWindowsCaptionButton, maximized: Boolean): String = when (button) {
        ForkWindowsCaptionButton.MINIMIZE -> "Minimize"
        ForkWindowsCaptionButton.MAXIMIZE -> if (maximized) "Restore" else "Maximize"
        ForkWindowsCaptionButton.CLOSE -> "Close"
    }

    /** The button's fill: Windows 11's faint wash on Minimize / Maximize, red on Close. */
    internal fun fill(button: ForkWindowsCaptionButton, hovered: Boolean, pressed: Boolean, foreground: Color): Color = when {
        button == ForkWindowsCaptionButton.CLOSE && pressed -> CLOSE_PRESSED
        button == ForkWindowsCaptionButton.CLOSE && hovered -> CLOSE_HOVER
        pressed -> foreground.copy(alpha = 0.13f)
        hovered -> foreground.copy(alpha = 0.09f)
        else -> Color.Transparent
    }

    /** The glyph: white on the red Close, else the foreground, dimmed while the window is inactive. */
    internal fun glyph(button: ForkWindowsCaptionButton, hovered: Boolean, pressed: Boolean, foreground: Color, focused: Boolean): Color = when {
        button == ForkWindowsCaptionButton.CLOSE && (hovered || pressed) -> Color.White
        focused -> foreground
        else -> foreground.copy(alpha = 0.45f)
    }
}

/** Whether the buttons belong in [place] now; false where the app does not draw its own frame. */
@Composable
internal fun forkCaptionAt(place: ForkCaptionPlace): Boolean {
    if (!DesktopPlatform.drawsOwnWindowFrame) return false
    val style by ForkWindowButtons.style.collectAsState()
    val titleBar by DesktopTitleBarSetting.enabled.collectAsState()
    val oldTop by ForkPlayerPlacement.oldTop.collectAsState()
    return ForkWindowButtons.place(style, titleBar, oldTop) == place
}

/** DesktopWindowButtons' hook: false while the Windows buttons stand in for the dots. */
@Composable
internal fun forkMacDotsShown(): Boolean {
    val style by ForkWindowButtons.style.collectAsState()
    return style == ForkCaptionStyle.MAC
}

/**
 * Revived's `DesktopWindowsCaptionButtons`, drawn only when [place] is where they belong now
 * ([forkCaptionAt]). They fill the height [modifier] gives them.
 */
@Composable
internal fun ForkWindowsCaptionButtons(place: ForkCaptionPlace, modifier: Modifier = Modifier) {
    if (!forkCaptionAt(place)) return
    val actions = LocalDesktopWindowActions.current ?: return
    val maximized by DesktopWindowMode.maximized.collectAsState()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ForkWindowsCaptionButton.entries.forEach { button ->
            val onClick = when (button) {
                ForkWindowsCaptionButton.MINIMIZE -> actions.minimize
                ForkWindowsCaptionButton.MAXIMIZE -> actions.toggleMaximize
                ForkWindowsCaptionButton.CLOSE -> actions.close
            }
            ForkWindowsCaptionButtonBox(button, maximized, onClick)
        }
    }
}

@Composable
private fun ForkWindowsCaptionButtonBox(button: ForkWindowsCaptionButton, maximized: Boolean, onClick: () -> Unit) {
    val label = ForkWindowButtons.label(button, maximized)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused = LocalWindowInfo.current.isWindowFocused
    val foreground = DesktopForeground
    val glyph = ForkWindowButtons.glyph(button, hovered, pressed, foreground, focused)
    Box(
        Modifier
            .width(ForkWindowButtons.BUTTON_WIDTH)
            .fillMaxHeight()
            .background(ForkWindowButtons.fill(button, hovered, pressed, foreground))
            .hoverable(interaction)
            // Snap layouts on Maximize, as on the green dot; the other two pass through unchanged.
            .forkNativeCaption(label, interaction)
            .pointerHoverIcon(PointerIcon.Default)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        ForkCaptionGlyph(button, maximized, glyph)
    }
}

/**
 * The system's own glyphs from Segoe Fluent Icons (Windows 11) or Segoe MDL2 Assets (Windows 10),
 * read from the Windows font folder as Revived's `WindowsCaptionIconFont` does; drawn by hand
 * when neither is there.
 */
@Composable
private fun ForkCaptionGlyph(button: ForkWindowsCaptionButton, maximized: Boolean, color: Color) {
    val family = ForkCaptionIconFont.family
    if (family != null) {
        val text = when (button) {
            ForkWindowsCaptionButton.MINIMIZE -> "\uE921"
            ForkWindowsCaptionButton.MAXIMIZE -> if (maximized) "\uE923" else "\uE922"
            ForkWindowsCaptionButton.CLOSE -> "\uE8BB"
        }
        Text(
            text,
            color = color,
            style = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 10.sp, lineHeight = 10.sp),
            maxLines = 1,
        )
        return
    }
    Canvas(Modifier.size(10.dp)) {
        val stroke = 1.dp.toPx()
        val half = stroke / 2f
        when (button) {
            ForkWindowsCaptionButton.MINIMIZE ->
                drawLine(color, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), stroke)
            ForkWindowsCaptionButton.MAXIMIZE -> if (maximized) {
                val back = 2.dp.toPx()
                val box = size.width - back - stroke
                drawRect(color, Offset(half, back + half), Size(box, box), style = Stroke(stroke))
                drawLine(color, Offset(back, half), Offset(size.width - half, half), stroke)
                drawLine(color, Offset(size.width - half, half), Offset(size.width - half, back + box), stroke)
            } else {
                drawRect(color, Offset(half, half), Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
            }
            ForkWindowsCaptionButton.CLOSE -> {
                drawLine(color, Offset.Zero, Offset(size.width, size.height), stroke)
                drawLine(color, Offset(size.width, 0f), Offset(0f, size.height), stroke)
            }
        }
    }
}

private object ForkCaptionIconFont {
    val family: FontFamily? by lazy {
        if (!DesktopPlatform.isWindows) return@lazy null
        val windir = System.getenv("WINDIR")?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
        listOf("SegoeIcons.ttf", "segmdl2.ttf").firstNotNullOfOrNull { name ->
            val file = File(File(windir, "Fonts"), name)
            if (!file.isFile) return@firstNotNullOfOrNull null
            runCatching { FontFamily(platformFont("fork-windows-caption-$name", file.readBytes(), FontWeight.Normal)) }.getOrNull()
        }
    }
}

/** Appearance: "Window buttons", beside "Enable old top music player style". */
@Composable
internal fun ForkWindowButtonsRow() {
    if (!DesktopPlatform.drawsOwnWindowFrame) return
    val words = ForkCaptionStyle.entries.joinToString(" ") { it.label }
    if (!settingsRowVisible(ForkWindowButtons.TITLE, "${ForkWindowButtons.SUBTITLE} $words")) return
    val style by ForkWindowButtons.style.collectAsState()
    ForkRevivedSettingsSegmentedRow(
        title = ForkWindowButtons.TITLE,
        options = ForkCaptionStyle.entries.toList(),
        selected = style,
        label = { it.label },
        onSelect = ForkWindowButtons::set,
        subtitle = ForkWindowButtons.SUBTITLE,
        horizontalInset = false, // as SettingsToggle's Revived row: the group frame insets it
    )
}
