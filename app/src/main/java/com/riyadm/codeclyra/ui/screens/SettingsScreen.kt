package com.riyadm.codeclyra.ui.screens

import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.BuildConfig
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.AppSettings
import com.riyadm.codeclyra.data.Publisher
import com.riyadm.codeclyra.data.SaveTo
import com.riyadm.codeclyra.data.ThemeMode
import com.riyadm.codeclyra.engine.DeviceCaps
import com.riyadm.codeclyra.media.EncoderPref
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.VCodec
import com.riyadm.codeclyra.ui.openBatterySettings
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.BaseRow
import com.riyadm.codeclyra.ui.components.ChipsRow
import com.riyadm.codeclyra.ui.components.Choice
import com.riyadm.codeclyra.ui.components.ChoiceRow
import com.riyadm.codeclyra.ui.components.Confirm
import com.riyadm.codeclyra.ui.components.EmptyState
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.Group
import com.riyadm.codeclyra.ui.components.NavRow
import com.riyadm.codeclyra.ui.components.PromptDialog
import com.riyadm.codeclyra.ui.components.RowDivider
import com.riyadm.codeclyra.ui.components.ScreenBar
import com.riyadm.codeclyra.ui.components.SwitchRow
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.components.sideInsets
import java.util.Locale

val LANGUAGES = listOf("en", "ar", "bn", "de", "es", "fa", "fr", "hi", "in", "it", "pt", "ru", "tr")

@Composable
internal fun Page(title: String, onBack: () -> Unit, maxWidth: Int = 640, content: @Composable ColumnScope.(wide: Boolean) -> Unit) = Scaffold(Modifier.sideInsets(), containerColor = MaterialTheme.colorScheme.surface, topBar = { ScreenBar(title, onBack) }) { pad ->
    BoxWithConstraints(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
        val wide = this.maxWidth >= 840.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = (if (wide) maxWidth else minOf(maxWidth, 640)).dp).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) { content(wide) }
        }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onProfiles: () -> Unit, onHelp: () -> Unit, onAbout: () -> Unit) {
    val g = LocalGraph.current
    val ctx = LocalContext.current
    val s by g.settings.state.collectAsStateWithLifecycle()
    fun set(f: (AppSettings) -> AppSettings) = g.settings.update(f)
    var naming by rememberSaveable { mutableStateOf(false) }
    var free by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) { free = ctx.getSystemService<PowerManager>()?.isIgnoringBatteryOptimizations(ctx.packageName) != false; onPauseOrDispose { } }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            set { it.copy(saveTo = SaveTo.FOLDER, folderUri = u.toString()) }
        }
    }
    val folder = remember(s.folderUri) { if (s.folderUri.isEmpty()) null else runCatching { DocumentFile.fromTreeUri(ctx, s.folderUri.toUri())?.name }.getOrNull() }

    val saving: @Composable () -> Unit = {
        Group(stringResource(R.string.saving)) {
            ChoiceRow(stringResource(R.string.save_to), listOf(
                Choice(SaveTo.DEFAULT, stringResource(R.string.save_default), stringResource(R.string.save_default_hint)), Choice(SaveTo.NEXT_TO_ORIGINAL, stringResource(R.string.save_next), stringResource(R.string.save_next_hint)),
                Choice(SaveTo.FOLDER, if (s.saveTo == SaveTo.FOLDER && folder != null) folder else stringResource(R.string.save_folder), stringResource(R.string.save_folder_hint)),
            ), s.saveTo) { v -> if (v == SaveTo.FOLDER) runCatching { tree.launch(null) } else set { it.copy(saveTo = v) } }
            RowDivider()
            NavRow(stringResource(R.string.name_pattern), hint = s.namePattern.isolated()) { naming = true }
            RowDivider()
            SwitchRow(stringResource(R.string.keep_dates), s.keepDates, stringResource(R.string.keep_dates_hint)) { on -> set { it.copy(keepDates = on) } }
            SwitchRow(stringResource(R.string.keep_metadata), s.keepMetadata, stringResource(R.string.keep_metadata_hint)) { on -> set { it.copy(keepMetadata = on) } }
            SwitchRow(stringResource(R.string.remove_location), s.removeLocation, stringResource(R.string.remove_location_hint)) { on -> set { it.copy(removeLocation = on) } }
        }
    }
    val converting: @Composable () -> Unit = {
        Group(stringResource(R.string.converting)) {
            NavRow(stringResource(R.string.profiles), if (s.profiles.isEmpty()) "" else "${s.profiles.size}", onClick = onProfiles)
            RowDivider()
            ChoiceRow(stringResource(R.string.encoder), listOf(Choice(EncoderPref.AUTO, stringResource(R.string.encoder_auto), stringResource(R.string.encoder_auto_hint)), Choice(EncoderPref.HARDWARE, stringResource(R.string.encoder_hw), stringResource(R.string.encoder_hw_hint)), Choice(EncoderPref.SOFTWARE, stringResource(R.string.encoder_sw), stringResource(R.string.encoder_sw_hint))), s.encoder) { e -> set { it.copy(encoder = e) } }
            RowDivider()
            SwitchRow(stringResource(R.string.remember_options), s.rememberLast, stringResource(R.string.remember_options_hint)) { on -> set { it.copy(rememberLast = on) } }
            SwitchRow(stringResource(R.string.keep_screen_on), s.keepScreenOn) { on -> set { it.copy(keepScreenOn = on) } }
            SwitchRow(stringResource(R.string.result_sound), s.resultSound) { on -> set { it.copy(resultSound = on) } }
            RowDivider()
            NavRow(stringResource(R.string.background_work), stringResource(if (free) R.string.allowed else R.string.restricted), stringResource(R.string.background_work_hint)) {
                openBatterySettings(ctx)
            }
        }
    }
    val appearance: @Composable () -> Unit = {
        Group(stringResource(R.string.appearance)) {
            ChipsRow(stringResource(R.string.theme), listOf(Choice(ThemeMode.SYSTEM, stringResource(R.string.theme_system)), Choice(ThemeMode.LIGHT, stringResource(R.string.theme_light)), Choice(ThemeMode.DARK, stringResource(R.string.theme_dark))), s.theme) { t -> set { it.copy(theme = t) } }
            if (Build.VERSION.SDK_INT >= 31) SwitchRow(stringResource(R.string.dynamic_colour), s.dynamicColor, stringResource(R.string.dynamic_colour_hint)) { on -> set { it.copy(dynamicColor = on) } }
            RowDivider()
            val now = AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',').substringBefore('-')
            LocalConfiguration.current // recompose after the language changes
            ChoiceRow(stringResource(R.string.language), listOf(Choice("", stringResource(R.string.theme_system))) + LANGUAGES.map { l -> val loc = Locale.forLanguageTag(if (l == "in") "id" else l); Choice(loc.language, loc.getDisplayName(loc).replaceFirstChar { it.titlecase(loc) }) }, Locale.forLanguageTag(now).language) { l ->
                AppCompatDelegate.setApplicationLocales(if (l.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(l))
            }
        }
    }
    val about: @Composable () -> Unit = {
        Group(stringResource(R.string.help)) {
            NavRow(stringResource(R.string.help), onClick = onHelp); RowDivider()
            NavRow(stringResource(R.string.about), BuildConfig.VERSION_NAME.isolated(), stringResource(R.string.about_hint), onClick = onAbout)
        }
    }
    Page(stringResource(R.string.settings), onBack, maxWidth = 1100) { wide ->
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(24.dp)) { saving(); converting() }
            Column(Modifier.weight(1f), Arrangement.spacedBy(24.dp)) { appearance(); about() }
        } else { saving(); converting(); appearance(); about() }
    }
    if (naming) NamePatternDialog(s.namePattern, { naming = false }) { p -> set { it.copy(namePattern = p) } }
}

/** The pattern is easier to build by tapping its parts, with the outcome shown as it changes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NamePatternDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val pattern = field.text.trim()
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.name_pattern), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(field, { field = it }, Modifier.fillMaxWidth(), singleLine = true, shape = MaterialTheme.shapes.small, supportingText = { Text(Publisher.sanitize(Publisher.fromPattern(pattern, "video", "compressed", "1080p", "h264")).plus(".mp4").isolated()) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("{name}", "{tool}", "{date}", "{time}", "{res}", "{codec}").forEach { part ->
                        AssistChip({
                            val at = field.selection.max
                            val glue = if (at > 0 && field.text[at - 1] !in " _-") "_" else ""
                            field = TextFieldValue(field.text.replaceRange(field.selection.min, at, glue + part), TextRange(field.selection.min + glue.length + part.length))
                        }, { Text(part.isolated(), style = MaterialTheme.typography.labelMedium) })
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(pattern); onDismiss() }, enabled = pattern.isNotEmpty()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun hardwareLine(): String {
    val hw = DeviceCaps.caps.hardware.keys
    return if (hw.isEmpty()) stringResource(R.string.no_hw) else stringResource(R.string.hw_codecs, VCodec.entries.filter { it in hw }.joinToString { it.label })
}

@Composable
fun ProfilesScreen(onBack: () -> Unit) {
    val g = LocalGraph.current
    val s by g.settings.state.collectAsStateWithLifecycle()
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    Page(stringResource(R.string.profiles), onBack) {
        if (s.profiles.isEmpty()) EmptyState(R.drawable.ic_star, stringResource(R.string.no_profiles), stringResource(R.string.no_profiles_text))
        s.profiles.forEach { p ->
            Group {
                BaseRow(p.name.isolated(), hint = listOfNotNull(p.container.label, if (p.container.kind == Kind.VIDEO) (p.video.codec ?: p.container.video.first()).label else null, p.video.shortSide.takeIf { it > 0 && p.container.kind == Kind.VIDEO }?.let { "${it}p" }, (p.audio.codec ?: p.container.audio.firstOrNull())?.label).joinToString("  ·  ") { it.isolated() }) {
                    GlyphButton(R.drawable.ic_edit, stringResource(R.string.rename)) { renaming = p.id }
                    GlyphButton(R.drawable.ic_delete, stringResource(R.string.delete)) { deleting = p.id }
                }
                SwitchRow(stringResource(R.string.use_by_default), s.defaultProfile == p.id, stringResource(R.string.use_by_default_hint)) { on -> g.settings.update { it.copy(defaultProfile = if (on) p.id else "") } }
            }
        }
    }
    renaming?.let { id -> PromptDialog(stringResource(R.string.rename), s.profiles.firstOrNull { it.id == id }?.name.orEmpty(), stringResource(R.string.profile_name), stringResource(R.string.save), { renaming = null }) { n -> g.settings.update { x -> x.copy(profiles = x.profiles.map { if (it.id == id) it.copy(name = n) else it }) } } }
    deleting?.let { id -> Confirm(stringResource(R.string.delete_profile), s.profiles.firstOrNull { it.id == id }?.name.orEmpty(), stringResource(R.string.delete), { deleting = null }, danger = true) { g.settings.update { x -> x.copy(profiles = x.profiles.filterNot { it.id == id }) } } }
}

@Composable
fun HelpScreen(onBack: () -> Unit) {
    val q = stringArrayResource(R.array.help_questions)
    val a = stringArrayResource(R.array.help_answers)
    var open by rememberSaveable { mutableStateOf(-1) }
    Page(stringResource(R.string.help), onBack) {
        Group {
            q.forEachIndexed { i, t ->
                if (i > 0) RowDivider()
                val on = open == i
                val turn by animateFloatAsState(if (on) 180f else 0f, tween(180), label = "turn")
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = if (on) -1 else i }.semantics { if (on) collapse { open = -1; true } else expand { open = i; true } }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Text(t, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Glyph(R.drawable.ic_expand_more, Modifier.rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (on) Text(a.getOrElse(i) { "" }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val LIBS = listOf("FFmpeg 9.1" to "GPL-2.0-or-later", "x264" to "GPL-2.0-or-later", "x265 4.2" to "GPL-2.0-or-later", "SVT-AV1 4.3.0" to "BSD-3-Clause-Clear", "dav1d 1.5.5" to "BSD-2-Clause", "libvpx 1.17.0" to "BSD-3-Clause", "Opus 1.6.1" to "BSD-3-Clause", "LAME 4.1" to "LGPL-2.0-or-later",
    "libvorbis 1.3.7, libogg 1.3.6" to "BSD-3-Clause", "libwebp 1.6.0" to "BSD-3-Clause", "VMAF 3.2.1" to "BSD-2-Clause-Patent", "zimg 3.0.6" to "WTFPL", "vid.stab 1.1.2" to "GPL-2.0-or-later", "libass 0.17.5" to "ISC", "FreeType 2.15.0" to "FTL", "HarfBuzz 15.2.0" to "MIT", "FriBidi 1.0.18" to "LGPL-2.1-or-later", "Fontconfig 2.18.4" to "MIT", "Expat 2.11.0" to "MIT",
    "AndroidX, Jetpack Compose, Media3" to "Apache-2.0", "Kotlin, kotlinx" to "Apache-2.0", "Material Symbols" to "Apache-2.0", "Hanken Grotesk" to "OFL-1.1")

@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var full by rememberSaveable { mutableStateOf(false) }
    Page(stringResource(R.string.licences), onBack) {
        Text(stringResource(R.string.licences_own), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.licences_text), style = MaterialTheme.typography.bodyMedium)
        Group { LIBS.forEachIndexed { i, (n, l) -> if (i > 0) RowDivider(); BaseRow(n.isolated(), hint = l.isolated()) } }
        FilledTonalButton({ full = !full }) { Text(stringResource(R.string.show_gpl)) }
        if (full) {
            val text by produceState("") { value = runCatching { ctx.assets.open("licenses/GPL-2.0.txt").bufferedReader().readText() }.getOrDefault("") }
            Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}
