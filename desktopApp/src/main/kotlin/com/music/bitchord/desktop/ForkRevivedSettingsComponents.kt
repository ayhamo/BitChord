package com.music.bitchord.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.desktop.forkicons.DesktopIcons
import java.util.Locale

/*
 * Fork (restyle phase d): the settings primitives of BitChord Desktop Revived 1.10.0
 * (desktopApp/.../DesktopSettingsComponents.kt, GPL-3.0), on our tokens (ForkTheme.palette through
 * the Desktop* getters) and Revived's icon set (forkicons). Revived's light theme is left out, as in
 * ForkTheme: our window is dark only, so the switch and segment colours are Revived's dark values.
 *
 * Our own settings rows (SettingsGroup, SettingsToggle, SettingsRow, SettingsNavigationRow in
 * DesktopApp.kt) are not rewritten here. Inside [ForkSettingsScreen] they read
 * [LocalForkRevivedSettings] and, by one hook line each, hand their drawing to the composables
 * below, so every row (upstream's and the Fork* ones built on them) keeps its behaviour, its search
 * filter and its "Fork" mark and only changes its look.
 */

private val ForkRevivedCardShape = RoundedCornerShape(14.dp)
private val ForkRevivedRowInset = 16.dp
private val ForkRevivedGlyphSize = 22.dp
private val ForkRevivedGlyphGap = 14.dp

/** True inside [ForkSettingsScreen]: our settings primitives draw themselves in Revived's look. */
internal val LocalForkRevivedSettings = compositionLocalOf { false }

/** The open category's title, so a group of the same name does not repeat it as its heading. */
internal val LocalForkRevivedPageTitle = compositionLocalOf<String?> { null }

/** Set by [ForkSettingsScreen] on a category page: the page title's back arrow. */
internal val LocalForkRevivedSettingsBack = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * DesktopSettingsScreen's outer frame (its hook line): the usual page frame, or, when [embedded] in
 * a [ForkSettingsScreen] page that already holds the width and the title, a plain full column.
 */
@Composable
internal fun ForkRevivedSettingsListFrame(embedded: Boolean, content: @Composable ColumnScope.() -> Unit) {
    if (embedded) Column(Modifier.fillMaxSize(), content = content)
    else DesktopSettingsPageFrame(content = content)
}

/** Revived's `settingsCard()`: the inset card the rows of a group sit on. */
internal fun Modifier.forkRevivedSettingsCard(): Modifier =
    clip(ForkRevivedCardShape).background(DesktopCardInsetFill)

/** Revived's large page title (34 sp, W800), with a back arrow when [LocalForkRevivedSettingsBack] is set. */
@Composable
internal fun ForkRevivedSettingsPageTitle(title: String, onBack: (() -> Unit)? = LocalForkRevivedSettingsBack.current) {
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                Icon(
                    DesktopIcons.Navigation.ArrowBack,
                    contentDescription = DesktopStrings["back", "Back"],
                    tint = DesktopForeground,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Text(
            title,
            color = DesktopForeground,
            style = MaterialTheme.typography.displayLarge.copy(
                fontSize = 34.sp,
                lineHeight = 40.sp,
                fontWeight = FontWeight.W800,
                letterSpacing = (-0.5).sp,
            ),
            modifier = Modifier.padding(start = 4.dp).semantics { heading() },
        )
    }
}

/** Revived's small all-caps group heading, above a card. */
@Composable
internal fun ForkRevivedSettingsHeader(title: String) {
    Text(
        title.uppercase(Locale.getDefault()),
        color = DesktopSecondary,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() },
    )
}

/**
 * Revived's `DesktopSettingsGroup`: optional heading, the rows on one inset card, optional footer.
 * [padContent] insets the content by Revived's row inset; our own rows (and the Fork* rows built by
 * hand) carry no horizontal padding of their own, so the card gives it to them.
 */
@Composable
internal fun ForkRevivedSettingsSection(
    title: String? = null,
    footer: String? = null,
    padContent: Boolean = false,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) ForkRevivedSettingsHeader(title)
        Column(
            Modifier.fillMaxWidth().forkRevivedSettingsCard()
                .then(if (padContent) Modifier.padding(horizontal = ForkRevivedRowInset, vertical = 4.dp) else Modifier),
        ) { content() }
        if (footer != null) {
            Text(
                footer,
                color = DesktopSecondary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
            )
        }
    }
}

/**
 * The frame our `SettingsGroup` draws inside [ForkSettingsScreen] (its hook line): Revived's card,
 * the heading hidden when it repeats the page's own title, and the gap below a visible group (the
 * gap belongs to the group for the reason SettingsGroup's comment records: filtered-out groups
 * must not leave their spacing behind).
 */
@Composable
internal fun ForkRevivedSettingsGroupFrame(title: String, visible: Boolean, content: @Composable () -> Unit) {
    val pageTitle = LocalForkRevivedPageTitle.current
    Column(if (visible) Modifier.fillMaxWidth().padding(bottom = 26.dp) else Modifier) {
        if (visible && !title.equals(pageTitle, ignoreCase = true)) ForkRevivedSettingsHeader(title)
        // A filtered-out group still composes its rows (they register their matches), but draws no card.
        Column(
            if (visible) {
                Modifier.fillMaxWidth().forkRevivedSettingsCard()
                    .padding(horizontal = ForkRevivedRowInset, vertical = 4.dp)
            } else {
                Modifier
            },
        ) { content() }
    }
}

/** Revived's hairline between rows; [insetForIcon] starts it after a row's glyph. */
@Composable
internal fun ForkRevivedSettingsDivider(insetForIcon: Boolean = false) {
    HorizontalDivider(
        modifier = Modifier.padding(
            start = if (insetForIcon) ForkRevivedRowInset + ForkRevivedGlyphSize + ForkRevivedGlyphGap else ForkRevivedRowInset,
        ),
        thickness = 0.5.dp,
        color = DesktopCardEdge,
    )
}

@Composable
private fun Modifier.forkRevivedInteraction(source: MutableInteractionSource, enabled: Boolean): Modifier {
    if (!enabled) return this
    val focused by source.collectIsFocusedAsState()
    val pressed by source.collectIsPressedAsState()
    return desktopHoverFill(alpha = 0.06f)
        .background(if (pressed) DesktopForeground.copy(alpha = 0.07f) else Color.Transparent)
        .then(if (focused) Modifier.border(1.dp, DesktopAccent.copy(alpha = 0.8f), RoundedCornerShape(7.dp)) else Modifier)
        .pointerHoverIcon(PointerIcon.Hand)
}

/**
 * Revived's `DesktopSettingsRow`: glyph, title over subtitle, then one trailing element: a custom
 * [trailing], a switch ([checked]), a check mark ([selected]), or a value and chevron ([onClick]).
 * [titleContent] replaces the plain title (our rows pass ForkSettingsTitle for the "Fork" mark).
 * [horizontalInset] is false for a row inside a card that already pads its content.
 */
@Composable
internal fun ForkRevivedSettingsRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    enabled: Boolean = true,
    checked: Boolean? = null,
    selected: Boolean? = null,
    horizontalInset: Boolean = true,
    onClick: (() -> Unit)? = null,
    titleContent: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val input = when {
        checked != null && onClick != null -> Modifier.toggleable(
            value = checked, enabled = enabled, role = Role.Switch,
            interactionSource = interaction, indication = null, onValueChange = { onClick() },
        )
        selected != null && onClick != null -> Modifier.selectable(
            selected = selected, enabled = enabled, role = Role.RadioButton,
            interactionSource = interaction, indication = null, onClick = onClick,
        )
        onClick != null -> Modifier.clickable(
            enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick,
        )
        else -> Modifier
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .forkRevivedInteraction(interaction, enabled && onClick != null)
            .then(input)
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 52.dp)
            .padding(horizontal = if (horizontalInset) ForkRevivedRowInset else 0.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = DesktopForeground, modifier = Modifier.size(ForkRevivedGlyphSize))
            Spacer(Modifier.width(ForkRevivedGlyphGap))
        }
        Column(Modifier.weight(1f)) {
            if (titleContent != null) titleContent()
            else Text(title, color = DesktopForeground, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = DesktopSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
            }
        }
        when {
            trailing != null -> {
                Spacer(Modifier.width(12.dp))
                trailing()
            }
            checked != null -> {
                Spacer(Modifier.width(12.dp))
                ForkRevivedSettingsSwitch(checked, interaction = interaction, enabled = enabled)
            }
            selected != null -> if (selected) {
                Spacer(Modifier.width(12.dp))
                Icon(DesktopIcons.Actions.Check, null, tint = DesktopAccent, modifier = Modifier.size(18.dp))
            }
            onClick != null -> {
                Spacer(Modifier.width(12.dp))
                if (value != null) {
                    Text(
                        value,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DesktopSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Icon(DesktopIcons.Navigation.ChevronRight, null, tint = DesktopSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Revived's switch row: the whole row toggles, the switch follows the row's press. */
@Composable
internal fun ForkRevivedSettingsSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    horizontalInset: Boolean = true,
    titleContent: (@Composable () -> Unit)? = null,
) = ForkRevivedSettingsRow(
    title, subtitle, icon = icon, enabled = enabled, checked = checked, horizontalInset = horizontalInset,
    titleContent = titleContent, onClick = { onCheckedChange(!checked) },
)

/** Revived's navigation row: opens a page, with an optional current [value] before the chevron. */
@Composable
internal fun ForkRevivedSettingsNavRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    horizontalInset: Boolean = true,
    titleContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) = ForkRevivedSettingsRow(
    title, subtitle, icon = icon, value = value, horizontalInset = horizontalInset,
    titleContent = titleContent, onClick = onClick,
)

/** Revived's choice list: one card of radio rows with a check mark on the chosen one. */
@Composable
internal fun <T> ForkRevivedSettingsChoiceRows(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    detail: ((T) -> String)? = null,
    onSelect: (T) -> Unit,
) {
    Column(Modifier.selectableGroup()) {
        options.forEachIndexed { index, option ->
            if (index > 0) ForkRevivedSettingsDivider()
            ForkRevivedSettingsRow(
                label(option),
                subtitle = detail?.invoke(option),
                selected = option == selected,
                onClick = { onSelect(option) },
            )
        }
    }
}

/** Revived's `DesktopSettingsControl`: a title block with a control (slider, segments) under it. */
@Composable
internal fun ForkRevivedSettingsControl(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    horizontalInset: Boolean = true,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = if (horizontalInset) ForkRevivedRowInset else 0.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, tint = DesktopForeground, modifier = Modifier.size(ForkRevivedGlyphSize))
                Spacer(Modifier.width(ForkRevivedGlyphGap))
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = DesktopForeground, style = MaterialTheme.typography.bodyLarge)
                if (subtitle != null) Text(subtitle, color = DesktopSecondary, style = MaterialTheme.typography.bodyMedium)
            }
            if (value != null) {
                Spacer(Modifier.width(12.dp))
                Text(value, color = DesktopSecondary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        content()
    }
}

/** A slider row: [ForkRevivedSettingsControl] over our [DesktopBareSlider], value read out beside the title. */
@Composable
internal fun ForkRevivedSettingsSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueLabel: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    horizontalInset: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    ForkRevivedSettingsControl(title, subtitle, icon, value = valueLabel, horizontalInset = horizontalInset) {
        DesktopBareSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
        )
    }
}

/** A segmented choice row: [ForkRevivedSettingsControl] over [ForkRevivedSettingsSegmentedControl]. */
@Composable
internal fun <T> ForkRevivedSettingsSegmentedRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    subtitle: String? = null,
    icon: ImageVector? = null,
    horizontalInset: Boolean = true,
) {
    ForkRevivedSettingsControl(title, subtitle, icon, horizontalInset = horizontalInset) {
        ForkRevivedSettingsSegmentedControl(options, selected, label, onSelect)
    }
}

/** Revived's adaptation of the v1.10 iOS switch; a row may pass its interaction and own the toggle. */
@Composable
internal fun ForkRevivedSettingsSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    enabled: Boolean = true,
    label: String? = null,
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val reduceMotion by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val pressed by interaction.collectIsPressedAsState()
    val position by animateFloatAsState(
        if (checked) 1f else 0f,
        if (reduceMotion) snap() else spring(dampingRatio = 0.78f, stiffness = 700f),
        label = "Settings switch position",
    )
    val stretch by animateFloatAsState(
        if (pressed && !reduceMotion) 1.18f else 1f,
        spring(dampingRatio = 0.7f, stiffness = 900f),
        label = "Settings switch thumb",
    )
    val track by animateColorAsState(
        if (checked) Color(0xFF30D158) else Color(0xFF8E8E93).copy(alpha = 0.36f),
        animationSpec = if (reduceMotion) snap() else spring(),
        label = "Settings switch track",
    )
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val input = if (onCheckedChange == null) Modifier else Modifier
        .forkRevivedInteraction(interaction, enabled)
        .toggleable(
            value = checked, enabled = enabled, role = Role.Switch,
            interactionSource = interaction, indication = null, onValueChange = onCheckedChange,
        )
        .semantics { if (label != null) contentDescription = label }
    Box(
        Modifier.then(input).alpha(if (enabled) 1f else 0.45f).size(64.dp, 28.dp)
            .clip(CircleShape).background(track),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier.graphicsLayer {
                translationX = (2.dp.toPx() + 20.dp.toPx() * position) * if (ltr) 1f else -1f
                transformOrigin = TransformOrigin(if (checked == ltr) 1f else 0f, 0.5f)
                scaleX = stretch
            }.size(40.dp, 24.dp).background(Color.White, CircleShape),
        )
    }
}

/** Revived's segmented control: equal segments whose labels may wrap in a narrow window. */
@Composable
internal fun <T> ForkRevivedSettingsSegmentedControl(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val reduceMotion by DesktopAppearanceSettings.reduceAnimation.collectAsState()
    val position by animateFloatAsState(
        options.indexOf(selected).coerceAtLeast(0).toFloat(),
        if (reduceMotion) snap() else spring(dampingRatio = 0.8f),
        label = "Settings selected segment",
    )
    val shape = RoundedCornerShape(12.dp)
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(shape)
            .background(Color(0xFF767680).copy(alpha = 0.32f))
            .padding(3.dp).selectableGroup(),
    ) {
        val cellWidth = maxWidth / options.size.coerceAtLeast(1)
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier.offset(x = cellWidth * position).width(cellWidth)
                    .fillMaxHeight()
                    .background(Color(0xFF636366), RoundedCornerShape(9.dp)),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            options.forEach { option ->
                val source = remember { MutableInteractionSource() }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).forkRevivedInteraction(source, true)
                        .selectable(
                            selected = option == selected, role = Role.RadioButton,
                            interactionSource = source, indication = null,
                            onClick = { if (option != selected) onSelect(option) },
                        )
                        .heightIn(min = 36.dp).padding(horizontal = 4.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(option),
                        color = DesktopForeground,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
