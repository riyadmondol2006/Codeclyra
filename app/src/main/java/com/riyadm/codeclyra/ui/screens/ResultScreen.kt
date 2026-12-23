package com.riyadm.codeclyra.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.OutputFile
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.canDelete
import com.riyadm.codeclyra.ui.components.BaseRow
import com.riyadm.codeclyra.ui.components.BeforeAfter
import com.riyadm.codeclyra.ui.components.Confirm
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.Group
import com.riyadm.codeclyra.ui.components.MediaPreview
import com.riyadm.codeclyra.ui.components.NavRow
import com.riyadm.codeclyra.ui.components.Note
import com.riyadm.codeclyra.ui.components.PromptDialog
import com.riyadm.codeclyra.ui.components.RowDivider
import com.riyadm.codeclyra.ui.components.ScreenBar
import com.riyadm.codeclyra.ui.components.Sheet
import com.riyadm.codeclyra.ui.components.SizeStrip
import com.riyadm.codeclyra.ui.components.Thumb
import com.riyadm.codeclyra.ui.components.TransportBar
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.components.largeText
import com.riyadm.codeclyra.ui.components.rememberPreview
import com.riyadm.codeclyra.ui.components.sideInsets
import com.riyadm.codeclyra.ui.exists
import com.riyadm.codeclyra.ui.formatDuration
import com.riyadm.codeclyra.ui.openFile
import com.riyadm.codeclyra.ui.rememberDeleter
import com.riyadm.codeclyra.ui.renameFile
import com.riyadm.codeclyra.ui.shareFiles
import com.riyadm.codeclyra.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ResultScreen(jobId: String, onBack: () -> Unit, onInfo: (InputRef) -> Unit, onTool: (Tool, InputRef) -> Unit) {
    val graph = LocalGraph.current
    val ctx = LocalContext.current
    val jobs by graph.store.jobs.collectAsStateWithLifecycle()
    val job = jobs.firstOrNull { it.id == jobId }
    if (job == null || job.outputs.isEmpty()) { LaunchedEffect(Unit) { onBack() }; return }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val file: OutputFile = job.outputs[index.coerceIn(0, job.outputs.lastIndex)]
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var deletingOriginal by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var pair by remember { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    val original = job.spec.inputs.singleOrNull()
    val picture = file.mime.startsWith("image/")
    var originalThere by remember { mutableStateOf(false) }
    LaunchedEffect(jobId, job.originalDeleted) { originalThere = !job.originalDeleted && original != null && withContext(Dispatchers.IO) { exists(ctx, original.uri) } }
    val delete = rememberDeleter { gone ->
        if (original?.uri in gone) graph.store.update(jobId) { it.copy(originalDeleted = true) }
        if (file.uri in gone) { val rest = job.outputs.filter { it.uri != file.uri }; if (rest.isEmpty()) graph.store.remove(setOf(jobId)) else graph.store.update(jobId) { it.copy(outputs = rest, outputBytes = rest.sumOf { o -> o.size }) }; if (rest.isNotEmpty()) index = 0 }
    }
    val top = rememberScrollState()
    // The button sits below the picture, so bring the picture back into view once there is something to compare.
    LaunchedEffect(comparing, pair != null) { if (comparing && pair != null) top.animateScrollTo(0) }
    LaunchedEffect(comparing) {
        if (!comparing || pair != null || original == null) return@LaunchedEffect
        val at = file.durationMs / 3
        val after = graph.previews.frame(file.toRef(), at, 1600)
        val before = graph.previews.frame(original, at, 1600)
        if (before != null && after != null) pair = before to after else { comparing = false; toast(ctx, R.string.compare_failed) }
    }

    Scaffold(Modifier.sideInsets(), containerColor = MaterialTheme.colorScheme.surface, topBar = {
        ScreenBar(file.name.isolated(), onBack) {
            GlyphButton(R.drawable.ic_info, stringResource(R.string.tool_info)) { onInfo(file.toRef()) }
            GlyphButton(R.drawable.ic_delete, stringResource(R.string.delete)) { deleting = true }
        }
    }) { pad ->
        val picturePane: @Composable ColumnScope.(Dp) -> Unit = { room ->
            val p = pair
            when {
                comparing && p != null -> BeforeAfter(p.first, p.second)
                picture -> PictureView(file.toRef())
                else -> {
                    // An upright video on a low screen gets narrower, so the controls below it stay in view.
                    val preview = rememberPreview(file.toRef())
                    val shape = preview.aspect.takeIf { it > 0 } ?: (16f / 9)
                    if (file.kind == Kind.AUDIO) Thumb(file.toRef(), Modifier.align(Alignment.CenterHorizontally).size(144.dp).clip(MaterialTheme.shapes.medium), 144.dp)
                    else MediaPreview(preview, file.toRef(), Modifier.align(Alignment.CenterHorizontally).widthIn(max = room.coerceAtLeast(160.dp) * shape), controls = false)
                    TransportBar(preview, showButton = true)
                }
            }
            if (job.outputs.size > 1) Box(Modifier.padding(top = 8.dp)) { PartPicker(job.outputs, index) { index = it; comparing = false; pair = null } }
        }
        val details: @Composable ColumnScope.() -> Unit = {
            val tight = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            val share: @Composable (Modifier) -> Unit = { m -> Button({ shareFiles(ctx, job.outputs) }, m, contentPadding = tight) { Glyph(R.drawable.ic_share, size = 18.dp); Text(stringResource(R.string.share), Modifier.padding(start = 8.dp)) } }
            val open: @Composable (Modifier) -> Unit = { m -> FilledTonalButton({ openFile(ctx, file) }, m, contentPadding = tight) { Glyph(R.drawable.ic_open_in_new, size = 18.dp); Text(stringResource(R.string.open_with), Modifier.padding(start = 8.dp)) } }
            if (largeText()) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { share(Modifier.fillMaxWidth()); open(Modifier.fillMaxWidth()) }
            else Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) { share(Modifier.weight(1f).fillMaxHeight()); open(Modifier.weight(1f).fillMaxHeight()) }

            if (job.spec.tool in SHRINKS && job.inputBytes > 0) Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp)) {
                    SizeStrip(job.inputBytes, job.outputBytes)
                    job.score?.let { Text(stringResource(R.string.quality_score, it.toInt(), scoreWord(it)), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            if (job.fellBack) Note(stringResource(R.string.fell_back))
            if (file.elsewhere) Note(stringResource(R.string.saved_elsewhere, file.location.isolated()), icon = R.drawable.ic_folder)

            Group {
                if (originalThere && file.kind == Kind.VIDEO && !picture && job.outputs.size == 1 && job.spec.tool in setOf(Tool.COMPRESS, Tool.CONVERT)) {
                    if (comparing && pair == null) BaseRow(stringResource(R.string.compare), icon = R.drawable.ic_compare) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                    else NavRow(stringResource(if (comparing) R.string.show_video else R.string.compare), icon = R.drawable.ic_compare) { comparing = !comparing }
                    RowDivider()
                }
                NavRow(stringResource(R.string.rename), hint = file.name.isolated(), icon = R.drawable.ic_edit) { renaming = true }; RowDivider()
                if (!picture) { NavRow(stringResource(R.string.use_in_tool), icon = R.drawable.ic_tune) { more = true }; RowDivider() }
                if (originalThere && canDelete(original!!.uri)) { NavRow(stringResource(R.string.delete_original), hint = stringResource(R.string.delete_original_hint), icon = R.drawable.ic_delete) { deletingOriginal = true }; RowDivider() }
                BaseRow(stringResource(R.string.saved_in), hint = file.location.isolated(), icon = R.drawable.ic_folder)
                if (job.tookMs > 0) { RowDivider(); BaseRow(stringResource(R.string.took), hint = formatDuration(job.tookMs), icon = R.drawable.ic_schedule) }
            }
        }
        BoxWithConstraints(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
            // Side by side on tablets and on a phone lying on its side, so the picture stays in view.
            if (maxWidth >= 840.dp || (maxWidth > maxHeight && maxWidth >= 600.dp)) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)) {
                Column(Modifier.weight(1.1f).fillMaxHeight().verticalScroll(top).padding(top = 8.dp, bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(4.dp)) { picturePane(this@BoxWithConstraints.maxHeight - 88.dp) }
                Column(Modifier.weight(1f).widthIn(max = 520.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(20.dp), content = details)
            } else Column(Modifier.fillMaxSize().verticalScroll(top).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp), Arrangement.spacedBy(20.dp)) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { picturePane(1000.dp) }; details() }
            }
        }
    }
    if (renaming) PromptDialog(stringResource(R.string.rename), file.name.substringBeforeLast('.'), stringResource(R.string.file_name), stringResource(R.string.save), { renaming = false }) { n ->
        val r = renameFile(ctx, file, n)
        if (r == null) toast(ctx, R.string.rename_failed) else graph.store.update(jobId) { j -> j.copy(outputs = j.outputs.map { if (it.uri == file.uri) r else it }) }
    }
    if (deleting) Confirm(stringResource(R.string.delete_title), pluralStringResource(R.plurals.delete_text, 1, 1), stringResource(R.string.delete), { deleting = false }, danger = true) { delete(listOf(file.uri)) }
    if (deletingOriginal) Confirm(stringResource(R.string.delete_original), stringResource(R.string.delete_original_text, original?.name.orEmpty().isolated()), stringResource(R.string.delete), { deletingOriginal = false }, danger = true) { delete(listOf(original!!.uri)) }
    if (more) Sheet(stringResource(R.string.use_in_tool), { more = false }) {
        ToolSheetCells(toolsFor(file.kind, 1), null) { t -> more = false; onTool(t, file.toRef()) }
    }
}

@Composable
fun scoreWord(s: Double) = stringResource(when { s >= 94 -> R.string.score_identical; s >= 88 -> R.string.score_great; s >= 78 -> R.string.score_good; s >= 65 -> R.string.score_soft; else -> R.string.score_poor })
