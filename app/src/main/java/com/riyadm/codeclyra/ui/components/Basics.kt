package com.riyadm.codeclyra.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.ui.inDigits
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.savedPercent
import kotlin.math.roundToInt

@Composable
fun Glyph(@DrawableRes id: Int, modifier: Modifier = Modifier, label: String? = null, size: Dp = 24.dp, tint: Color = androidx.compose.material3.LocalContentColor.current) =
    Icon(painterResource(id), label, modifier.size(size), tint)

@Composable
fun GlyphButton(@DrawableRes id: Int, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = androidx.compose.material3.LocalContentColor.current, onClick: () -> Unit) =
    IconButton(onClick, modifier, enabled) { Icon(painterResource(id), label, tint = if (enabled) tint else tint.copy(alpha = 0.38f)) }

/**
 * Keeps a file name, size or number in one piece inside text that runs the other way. Without this,
 * "700 KB" reads "KB 700" and "clip.mp4" can fall apart in Arabic and Persian.
 */
fun String.isolated() = "\u2068$this\u2069"

/** True when the reader uses large text, so rows have to stack instead of sharing one line. */
@Composable
@ReadOnlyComposable
fun largeText() = LocalDensity.current.fontScale >= 1.45f

/** Keeps a screen clear of a camera cutout or of navigation buttons at the side of a turned phone. */
@Composable
fun Modifier.sideInsets() = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))

/** Room at the end of a list for the navigation bar; nothing where a bar of the app already covers it. */
@Composable
fun NavigationBarSpacer() = Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    title = { Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
    navigationIcon = { if (onBack != null) GlyphButton(R.drawable.ic_arrow_back, stringResource(R.string.back), onClick = onBack) },
    actions = actions,
    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
)

/** A titled group of settings that share one surface. */
@Composable
fun Group(title: String? = null, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth()) {
    if (title != null) Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        trailing?.invoke()
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) { Column(Modifier.fillMaxWidth().animateContentSize(tween(180)), content = content) }
}

@Composable
fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

/** Base of every settings row: title, optional explanation, something on the right. */
@Composable
fun BaseRow(title: String, modifier: Modifier = Modifier, hint: String? = null, @DrawableRes icon: Int? = null, enabled: Boolean = true, trailing: @Composable (RowScope.() -> Unit)? = null) = Row(
    modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    val c = MaterialTheme.colorScheme
    val a = if (enabled) 1f else 0.45f
    if (icon != null) Glyph(icon, tint = c.onSurfaceVariant.copy(alpha = a))
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = c.onSurface.copy(alpha = a))
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant.copy(alpha = a))
    }
    trailing?.invoke(this)
}

@Composable
fun SwitchRow(title: String, checked: Boolean, hint: String? = null, @DrawableRes icon: Int? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = BaseRow(
    title, Modifier.toggleable(checked, enabled, Role.Switch, onValueChange = onChange), hint, icon, enabled,
) { Switch(checked, null, enabled = enabled) }

@Composable
fun NavRow(title: String, value: String = "", hint: String? = null, @DrawableRes icon: Int? = null, enabled: Boolean = true, onClick: () -> Unit) {
    // With large text there is no room for two columns, so the value moves below the title.
    val below = largeText() && value.isNotEmpty()
    BaseRow(title, Modifier.clickable(enabled, role = Role.Button, onClick = onClick), if (below) listOfNotNull(value, hint).joinToString("\n") else hint, icon, enabled) {
        if (value.isNotEmpty() && !below) Text(value, Modifier.atMost(0.5f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
        Glyph(R.drawable.ic_chevron_right, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Takes the width it needs, up to a share of what is left in the row. */
private fun Modifier.atMost(share: Float) = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, maxWidth = (c.maxWidth * share).roundToInt()))
    layout(p.width, p.height) { p.place(0, 0) }
}

data class Choice<T>(val value: T, val label: String, val hint: String? = null, val tag: String? = null)

/** Shows the current value; tapping opens a list with explanations. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> ChoiceRow(title: String, options: List<Choice<T>>, selected: T, hint: String? = null, enabled: Boolean = true, footer: @Composable (() -> Unit)? = null, onPick: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    NavRow(title, options.firstOrNull { it.value == selected }?.label.orEmpty(), hint, enabled = enabled) { open = true }
    if (open) Sheet(title, { open = false }) {
        options.forEach { o ->
            Row(
                Modifier.fillMaxWidth().selectable(o.value == selected, role = Role.RadioButton) { onPick(o.value); open = false }.heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                RadioButton(o.value == selected, null)
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(o.label, style = MaterialTheme.typography.bodyLarge)
                        if (o.tag != null) Tag(o.tag)
                    }
                    if (o.hint != null) Text(o.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        footer?.invoke()
    }
}

@Composable
fun Tag(text: String, color: Color = MaterialTheme.colorScheme.primaryContainer, on: Color = MaterialTheme.colorScheme.onPrimaryContainer) =
    Text(text, Modifier.clip(MaterialTheme.shapes.extraSmall).background(color).padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = on, maxLines = 1)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String?, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
        if (title != null) Text(title, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        content()
    }
}

/** A few short choices that are worth seeing side by side. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipsRow(title: String?, options: List<Choice<T>>, selected: T?, hint: String? = null, onPick: (T) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
    if (title != null) Text(title, style = MaterialTheme.typography.bodyLarge)
    if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(Modifier.padding(top = if (title != null || hint != null) 4.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(o.value == selected, { onPick(o.value) }, { Text(o.label, style = MaterialTheme.typography.labelMedium) }) }
    }
}

@Composable
fun SliderRow(title: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, hint: String? = null, ends: Pair<String, String>? = null, onChange: (Float) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
    // Dragging stays local until release, so expensive estimates are not recomputed for every pixel.
    var live by remember(value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(valueText.inDigits(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
    if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Slider(live, { live = it; onChange(it) }, Modifier.semantics { contentDescription = title }, valueRange = range, steps = steps)
    if (ends != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(ends.first, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(ends.second, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun FieldRow(label: String, value: String, modifier: Modifier = Modifier, placeholder: String = "", number: Boolean = false, suffix: String? = null, error: String? = null, singleLine: Boolean = true, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = singleLine,
    isError = error != null, supportingText = error?.let { { Text(it) } }, suffix = suffix?.let { { Text(it) } }, shape = MaterialTheme.shapes.small,
    keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(),
)

/** Extra options that most people never need, closed until asked for. */
@Composable
fun Expander(title: String, open: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Column {
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(180), label = "turn")
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(role = Role.Button, onClick = onToggle).heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Glyph(R.drawable.ic_expand_more, Modifier.rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    androidx.compose.animation.AnimatedVisibility(open) { Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(20.dp), content = content) }
}

/**
 * The app's signature: the full track is the original, the filled part is what remains. Shown wherever a
 * file changes size.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SizeStrip(before: Long, after: Long?, modifier: Modifier = Modifier, approximate: Boolean = false, compact: Boolean = false) {
    val c = MaterialTheme.colorScheme
    val share = if (before > 0 && after != null) (after.toFloat() / before).coerceIn(0.02f, 1f) else 1f
    val w by animateFloatAsState(share, tween(420), label = "strip")
    val pct = if (after != null) savedPercent(before, after) else 0
    val mark = if (approximate) "≈ " else ""
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                if (before > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatBytes(before).isolated(), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, maxLines = 1)
                    if (after != null) Glyph(R.drawable.ic_arrow_forward, Modifier.padding(horizontal = 6.dp), size = 14.dp, tint = c.onSurfaceVariant)
                }
                if (after != null) Text((mark + formatBytes(after)).isolated(), style = MaterialTheme.typography.titleSmall, maxLines = 1)
            }
            if (after != null && before > 0 && pct != 0) Text(
                if (pct > 0) stringResource(R.string.percent_smaller, pct) else stringResource(R.string.percent_larger, -pct),
                style = MaterialTheme.typography.titleSmall, color = if (pct > 0) c.primary else c.tertiary,
            )
        }
        Box(Modifier.fillMaxWidth().height(if (compact) 4.dp else 6.dp).clip(RoundedCornerShape(3.dp)).background(c.surfaceContainerHighest)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(w).clip(RoundedCornerShape(3.dp)).background(if (pct < 0) c.tertiary else c.primary))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Note(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int = R.drawable.ic_info, warn: Boolean = false, action: String? = null, dismiss: String? = null, onDismiss: () -> Unit = {}, onAction: () -> Unit = {}) {
    val c = MaterialTheme.colorScheme
    val on = if (warn) c.onTertiaryContainer else c.onSecondaryContainer
    Column(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(if (warn) c.tertiaryContainer else c.secondaryContainer).padding(top = 12.dp, bottom = if (action == null) 12.dp else 4.dp)) {
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Glyph(icon, size = 20.dp, tint = on)
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = on)
        }
        // The buttons line up with the text above them, not with their own padding.
        if (action != null) FlowRow(Modifier.padding(start = 34.dp)) {
            TextButton(onAction) { Text(action, color = on) }
            if (dismiss != null) TextButton(onDismiss) { Text(dismiss, color = on) }
        }
    }
}

/** Fills the space it is given and scrolls when that is not enough, such as on a phone lying on its side. */
@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, text: String, modifier: Modifier = Modifier, action: @Composable (() -> Unit)? = null) = BoxWithConstraints(modifier.fillMaxWidth(), Alignment.TopCenter) {
    val inside = if (constraints.hasBoundedHeight) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier
    Column(
        inside.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, BiasAlignment.Vertical(-0.3f)),
    ) {
        Glyph(icon, Modifier.padding(bottom = 8.dp), size = 40.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (text.isNotEmpty()) Text(text, Modifier.widthIn(max = 420.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(8.dp)); action() }
    }
}

@Composable
fun Confirm(title: String, text: String, confirm: String, onDismiss: () -> Unit, danger: Boolean = false, dismiss: String = stringResource(R.string.cancel), onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text(title, style = MaterialTheme.typography.titleLarge) }, text = { Text(text) },
    confirmButton = { TextButton({ onConfirm(); onDismiss() }) { Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) } },
    dismissButton = { TextButton(onDismiss) { Text(dismiss) } },
)

@Composable
fun PromptDialog(title: String, initial: String, label: String, confirm: String, onDismiss: () -> Unit, validate: (String) -> Boolean = { it.isNotBlank() }, number: Boolean = false, onConfirm: (String) -> Unit) {
    // Opens ready to type: one keystroke replaces the old text, and a tap places the cursor inside it.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val text = field.text.trim()
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(field, { field = it }, Modifier.focusRequester(focus), label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.small,
                keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { if (validate(text)) { onConfirm(text); onDismiss() } })
        },
        confirmButton = { TextButton({ onConfirm(text); onDismiss() }, enabled = validate(text)) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

fun Float.pct() = "${(this * 100).roundToInt()}%".inDigits()

/** One thing to do from a bottom sheet. */
@Composable
fun SheetAction(@DrawableRes icon: Int, title: String, hint: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Glyph(icon, tint = MaterialTheme.colorScheme.primary)
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Formats numbers in the language of the screen, and again when that changes. */
@Composable
fun localized(format: String, vararg args: Any): String = String.format(androidx.compose.ui.platform.LocalConfiguration.current.locales[0], format, *args)
