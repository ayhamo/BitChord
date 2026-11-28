package com.music.bitchord.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.music.bitchord.desktop.forkicons.DesktopIcons
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/*
 * Revived's modal and dropdown shells (fork, restyle phase b; ported from BitChord Desktop Revived
 * 1.10.0's `DesktopSurfaces.kt`: DesktopFlyoutCard, DesktopFlyoutBackdrop, desktopSearchGlass,
 * DesktopDropdownMenu/Item, DesktopDialogFrame and the dialog heading, field, buttons and error).
 * Renamed Fork* so they cannot clash with our file-private helpers of the same names
 * (DesktopPlaylistUi.kt has its own private DesktopDialogFrame). Colours come from ForkTheme.palette.
 */

/** The glass modal card that Audio Output, Quick Search and the dialogs share. */
@Composable
internal fun ForkFlyoutCard(
    modifier: Modifier = Modifier,
    onBackgroundClick: () -> Unit = {},
    /** The frosted pane (Quick Search, dialogs); false gives the opaque card our dialogs had. */
    glass: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val decoration = if (glass) modifier.clip(shape).desktopBarGlass(shape) else modifier.desktopCard(shape)
    Box(decoration) {
        // A separate pointer-only sibling: clicking content cannot dismiss the backdrop or leave
        // keyboard focus on a decorative panel that will be removed when the flyout closes.
        Box(
            Modifier.matchParentSize().focusProperties { canFocus = false }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onBackgroundClick,
                ),
        )
        content()
    }
}

/** The scrim under a modal flyout; a click on it dismisses. [blockScroll] keeps the page still. */
@Composable
internal fun ForkFlyoutBackdrop(onDismiss: () -> Unit, blockScroll: Boolean = false) {
    Box(
        Modifier.fillMaxSize().background(DesktopScrim)
            .focusProperties { canFocus = false }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .pointerInput(blockScroll) {
                if (blockScroll) awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        if (event.type == PointerEventType.Scroll) event.changes.forEach { it.consume() }
                    }
                }
            },
    )
}

/**
 * The card [DesktopDialogPanel] draws when it is not a page of Settings: Revived's glass shell in
 * place of our opaque card. Same scrim-click dismissal, same click swallowing on the card, and no
 * Escape registration, so Escape over a dialog does what it did.
 */
@Composable
internal fun ForkDialogPanelCard(
    onDismiss: () -> Unit,
    maxWidth: Int,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        ForkFlyoutBackdrop(onDismiss = onDismiss)
        ForkFlyoutCard(Modifier.padding(16.dp).widthIn(max = maxWidth.dp).fillMaxWidth()) {
            Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.Top) {
                // A prompt opened from a page is a card, and so is anything it opens in turn.
                CompositionLocalProvider(LocalDesktopPanelIsPage provides false) {
                    content()
                }
            }
        }
    }
}

/** Revived's search-field glass: the field blurs the landing behind it, over its own fill. */
@Composable
internal fun Modifier.forkSearchGlass(haze: HazeState?, shape: Shape, reduceBlur: Boolean): Modifier {
    val fill = ForkTheme.palette.searchSurface
    val surface = if (reduceBlur || haze == null) {
        Modifier.background(fill)
    } else {
        // Paint underneath the effect, so an unattached/unsupported source cannot flash clear.
        Modifier.background(fill).hazeEffect(state = haze) {
            blurEnabled = true
            backgroundColor = fill
            blurRadius = 32.dp
            tints = listOf(HazeTint(fill.copy(alpha = 0.82f)))
            fallbackTint = HazeTint(fill)
            noiseFactor = 0.02f
        }
    }
    return clip(shape).then(surface).border(0.5.dp, ForkTheme.palette.barEdge, shape)
}

/**
 * Revived's dropdown look for a Material DropdownMenu: the menu glass, 12 dp corners, no tonal
 * tint. It stays a native Popup (positioning and focus unchanged), so the glass is drawn opaque:
 * a Popup is its own root and cannot sample the page.
 */
@Composable
internal fun ForkDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.forkMenuGlass(shape, haze = null, withShadow = false),
        shape = shape,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        content = content,
    )
}

/** Compact rows for desktop dropdowns (sort, language, group menus). */
@Composable
internal fun ForkDropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
) {
    DropdownMenuItem(
        text = text,
        onClick = onClick,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        enabled = enabled,
        modifier = Modifier.height(40.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
    )
}

/**
 * Revived's modal frame, the "New playlist" style: glass, 20 dp corners, a click-to-dismiss scrim.
 * [dismissOnEscape] puts it on the window's Escape stack; off, it is an Escape barrier, as Revived's.
 */
@Composable
internal fun ForkDialogFrame(
    onDismiss: () -> Unit,
    maxWidth: Dp = 480.dp,
    dismissOnEscape: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    ForkRegisterFlyout(
        layer = ForkFlyoutLayer.DIALOG,
        onDismiss = if (dismissOnEscape) onDismiss else null,
    )
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .focusProperties { canFocus = false }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        ForkFlyoutCard(Modifier.padding(16.dp).widthIn(max = maxWidth).fillMaxWidth()) {
            Column(Modifier.padding(bottom = 8.dp), content = content)
        }
    }
}

@Composable
internal fun ForkDialogHeading(title: String, subtitle: String = "") {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = DesktopForeground,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 20.dp),
    )
    if (subtitle.isNotBlank()) {
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = DesktopSecondary,
            modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 6.dp),
        )
    }
}

@Composable
internal fun ForkDialogSectionHeading(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = DesktopSecondary,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 4.dp),
    )
}

@Composable
internal fun ForkDialogError(message: String) {
    Text(
        message,
        style = MaterialTheme.typography.bodySmall,
        color = DesktopAccent,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 10.dp),
    )
}

/** The filled rounded field of the "New playlist" dialog, with a clear button. */
@Composable
internal fun ForkDialogField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 22.dp,
    enabled: Boolean = true,
    isPassword: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    onSubmit: () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .clip(RoundedCornerShape(11.dp))
            .background(DesktopForeground.copy(alpha = if (enabled) 0.08f else 0.04f))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = DesktopSecondary)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = DesktopForeground),
                cursorBrush = SolidColor(DesktopAccent),
                visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = imeAction),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                modifier = modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty() && enabled) {
            Box(
                Modifier.size(28.dp).clip(CircleShape).clickable { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    DesktopIcons.Actions.Close,
                    DesktopStrings["clear", "Clear"],
                    tint = DesktopSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun ForkDialogButtons(
    busy: Boolean = false,
    confirmLabel: String,
    confirmEnabled: Boolean = true,
    dismissLabel: String = DesktopStrings["cancel", "Cancel"],
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            CircularProgressIndicator(color = DesktopAccent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(12.dp))
        }
        TextButton(onClick = onDismiss, enabled = !busy) { Text(dismissLabel, color = DesktopSecondary) }
        TextButton(onClick = onConfirm, enabled = confirmEnabled && !busy) {
            Text(confirmLabel, color = if (confirmEnabled && !busy) DesktopAccent else DesktopSecondary)
        }
    }
}
