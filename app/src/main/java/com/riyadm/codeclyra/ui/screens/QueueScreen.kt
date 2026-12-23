package com.riyadm.codeclyra.ui.screens

import android.content.ClipData
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobError
import com.riyadm.codeclyra.data.JobProgress
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.engine.Phase
import com.riyadm.codeclyra.media.EncoderPref
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.Confirm
import com.riyadm.codeclyra.ui.components.EmptyState
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.NavigationBarSpacer
import com.riyadm.codeclyra.ui.components.Note
import com.riyadm.codeclyra.ui.components.ScreenBar
import com.riyadm.codeclyra.ui.components.Sheet
import com.riyadm.codeclyra.ui.components.SizeStrip
import com.riyadm.codeclyra.ui.components.Thumb
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.components.localized
import com.riyadm.codeclyra.ui.components.largeText
import com.riyadm.codeclyra.ui.openBatterySettings
import com.riyadm.codeclyra.ui.canDelete
import com.riyadm.codeclyra.ui.exists
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.formatEta
import com.riyadm.codeclyra.ui.info
import com.riyadm.codeclyra.ui.rememberDeleter
import com.riyadm.codeclyra.ui.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val JobError.messageRes: Int
    get() = when (this) {
        JobError.UNKNOWN -> R.string.err_unknown
        JobError.NO_SPACE -> R.string.err_space
        JobError.NO_VIDEO -> R.string.err_no_video
        JobError.NO_AUDIO -> R.string.err_no_audio
        JobError.UNREADABLE -> R.string.err_unreadable
        JobError.CORRUPT -> R.string.err_corrupt
        JobError.UNSUPPORTED -> R.string.err_unsupported
        JobError.TARGET_TOO_SMALL -> R.string.err_target
        JobError.NOTHING_TO_DO -> R.string.err_nothing
        JobError.NEED_TWO_FILES -> R.string.err_two_files
        JobError.BAD_COMMAND -> R.string.err_command
        JobError.CANNOT_SAVE -> R.string.err_save
    }

@Composable
fun QueueScreen(onResult: (String) -> Unit, onTools: () -> Unit, onEdit: (Job) -> Unit) {
    val graph = LocalGraph.current
    val ctx = LocalContext.current
    val all by graph.store.jobs.collectAsStateWithLifecycle()
    val jobs = remember(all) { all.filterNot { it.cleared } }
    val progress by graph.queue.progress.collectAsStateWithLifecycle()
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    var askCancel by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf<String?>(null) }
    val running = jobs.filter { it.state == JobState.RUNNING || it.state == JobState.PAUSED }
    val waiting = jobs.filter { it.state == JobState.QUEUED }
    val finished = jobs.filter { !it.state.isActive }.sortedByDescending { it.finishedAt }
    var freeing by rememberSaveable { mutableStateOf(false) }
    // Compressed videos whose original is still there and may be deleted. The result is checked too, so nothing is ever lost.
    val originals by produceState(emptyList<Job>(), finished.map { it.id to it.originalDeleted }) {
        value = withContext(Dispatchers.IO) { finished.filter { j -> j.state == JobState.DONE && j.spec.tool == Tool.COMPRESS && !j.originalDeleted && j.outputBytes < j.inputBytes && canDelete(j.spec.inputs[0].uri) && exists(ctx, j.spec.inputs[0].uri) && j.outputs.isNotEmpty() && j.outputs.all { exists(ctx, it.uri) } }.distinctBy { it.spec.inputs[0].uri } }
    }
    val deleteOriginals = rememberDeleter { gone -> all.filter { j -> j.spec.inputs.singleOrNull()?.uri in gone }.forEach { j -> graph.store.update(j.id) { it.copy(originalDeleted = true) } } }
    val restricted = remember { ctx.getSystemService<PowerManager>()?.isIgnoringBatteryOptimizations(ctx.packageName) == false }

    Scaffold(containerColor = MaterialTheme.colorScheme.surface, contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0), topBar = {
        ScreenBar(stringResource(R.string.tab_queue), null) {
            if (running.size + waiting.size > 1) TextButton({ askCancel = true }) { Text(stringResource(R.string.cancel_all)) }
            // Finished files stay in the library, so emptying this list never loses anything.
            if (running.isEmpty() && waiting.isEmpty() && finished.isNotEmpty()) TextButton({ graph.queue.clear(finished.map { it.id }.toSet()) }) { Text(stringResource(R.string.clear_failed)) }
        }
    }) { pad ->
        if (jobs.isEmpty()) {
            EmptyState(R.drawable.ic_stacks, stringResource(R.string.queue_empty), stringResource(R.string.queue_empty_text), Modifier.padding(pad).navigationBarsPadding()) { FilledTonalButton(onTools) { Text(stringResource(R.string.choose_tool)) } }
            return@Scaffold
        }
        val list = rememberLazyListState()
        val offer = running.isEmpty() && waiting.isEmpty() && originals.isNotEmpty()
        // The list holds on to the row it showed first, which would leave a card that appears on top above the screen.
        LaunchedEffect(running.firstOrNull()?.id, offer) { if (running.isNotEmpty() || (offer && list.firstVisibleItemIndex <= 2)) list.requestScrollToItem(0) }
        val drag = remember { DragState(list) }
        LazyColumn(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val w = Modifier.widthIn(max = 720.dp)
            if ((running.isNotEmpty() || waiting.isNotEmpty()) && restricted && !settings.backgroundTipSeen) item(key = "tip") {
                Note(stringResource(R.string.battery_tip), w, R.drawable.ic_battery_saver, action = stringResource(R.string.battery_allow),
                    dismiss = stringResource(R.string.not_now), onDismiss = { graph.settings.update { it.copy(backgroundTipSeen = true) } }) {
                    graph.settings.update { it.copy(backgroundTipSeen = true) }
                    openBatterySettings(ctx)
                }
            }
            items(running, key = { it.id }) { RunningCard(it, progress?.takeIf { p -> p.first == it.id }?.second ?: JobProgress(), w.animateItem()) }
            if (waiting.isNotEmpty()) {
                item(key = "h1") { Title(stringResource(R.string.up_next), w) }
                items(waiting, key = { it.id }, contentType = { WAITING }) { j ->
                    val dragged = drag.id == j.id
                    fun moveBy(steps: Int) { waiting.getOrNull(waiting.indexOfFirst { it.id == j.id } + steps)?.let { other -> graph.store.move(j.id, all.indexOfFirst { it.id == other.id }) } }
                    val up = stringResource(R.string.move_up); val down = stringResource(R.string.move_down)
                    // The held row follows the finger; the others glide out of its way.
                    val mod = if (dragged) w.zIndex(1f).graphicsLayer { translationY = drag.offset } else w.animateItem()
                    JobRow(j, mod, stringResource(if (j.interrupted) R.string.will_continue else j.spec.tool.info.title), {}, lifted = dragged) {
                        if (waiting.size > 1) Box(
                            Modifier.size(48.dp).semantics { customActions = listOf(CustomAccessibilityAction(up) { moveBy(-1); true }, CustomAccessibilityAction(down) { moveBy(1); true }) }.pointerInput(j.id) {
                                detectDragGestures({ drag.start(j.id) }, { drag.stop() }, { drag.stop() }) { ch, d ->
                                    ch.consume()
                                    drag.by(d.y) { other -> graph.store.move(j.id, graph.store.jobs.value.indexOfFirst { it.id == other }) }
                                }
                            }, Alignment.Center,
                        ) { Glyph(R.drawable.ic_drag_indicator, label = stringResource(R.string.drag_to_reorder), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        GlyphButton(R.drawable.ic_close, stringResource(R.string.remove)) { graph.queue.clear(setOf(j.id)) }
                    }
                }
            }
            if (offer) item(key = "free") {
                Note(pluralStringResource(R.plurals.originals_left, originals.size, originals.size, formatBytes(originals.sumOf { it.inputBytes }).isolated()), w.animateItem(), R.drawable.ic_delete, action = stringResource(R.string.delete_originals)) { freeing = true }
            }
            if (finished.isNotEmpty()) {
                item(key = "h2") { Title(stringResource(R.string.finished), w) }
                items(finished, key = { it.id }) { j ->
                    val open = { if (j.state == JobState.DONE) onResult(j.id) else details = j.id }
                    JobRow(j, w.animateItem(), if (j.state == JobState.FAILED) stringResource((j.error ?: JobError.UNKNOWN).messageRes) else null, open) {
                        if (j.state == JobState.FAILED || j.state == JobState.CANCELLED) GlyphButton(R.drawable.ic_refresh, stringResource(R.string.retry)) { graph.queue.retry(j.id) }
                        GlyphButton(R.drawable.ic_close, stringResource(R.string.remove_from_list)) { graph.queue.clear(setOf(j.id)) }
                    }
                }
            }
            item(key = "end") { NavigationBarSpacer() }
        }
    }
    if (freeing && originals.isNotEmpty()) Confirm(stringResource(R.string.delete_originals), pluralStringResource(R.plurals.delete_originals_text, originals.size, originals.size), stringResource(R.string.delete), { freeing = false }, danger = true) { deleteOriginals(originals.map { it.spec.inputs[0].uri }) }
    if (askCancel) Confirm(stringResource(R.string.cancel_all_title), stringResource(R.string.cancel_all_text), stringResource(R.string.cancel_all), { askCancel = false }, danger = true, dismiss = stringResource(R.string.keep_going)) { graph.queue.cancelAll() }
    jobs.firstOrNull { it.id == details && !it.state.isActive }?.let { j -> FailureSheet(j, { details = null }) { details = null; onEdit(j) } }
}

/** Moves one row of the list with the finger and reports which row it has reached. */
private class DragState(private val list: LazyListState) {
    var id by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set

    fun start(which: String) { id = which; offset = 0f }
    fun stop() { id = null; offset = 0f }

    fun by(delta: Float, onReach: (String) -> Unit) {
        offset += delta
        val rows = list.layoutInfo.visibleItemsInfo
        val me = rows.firstOrNull { it.key == id } ?: return stop()
        val middle = me.offset + offset + me.size / 2f
        // Only other waiting files count; headings and running files have no place in this order.
        val other = rows.firstOrNull { it.contentType == WAITING && it.key != id && (if (it.index < me.index) middle < it.offset + it.size / 2f else middle > it.offset + it.size / 2f) && kotlin.math.abs(it.index - me.index) == 1 } ?: return
        onReach(other.key as String)
        // The row now sits in the other slot, so the distance to the finger shrinks by one row.
        offset += me.offset - other.offset
    }
}

private const val WAITING = "waiting"

@Composable
private fun Title(text: String, modifier: Modifier) = Text(text, modifier.fillMaxWidth().padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunningCard(j: Job, p: JobProgress, modifier: Modifier) {
    val q = LocalGraph.current.queue
    val ctx = LocalContext.current
    val paused = j.state == JobState.PAUSED
    var confirm by rememberSaveable { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.surfaceContainer) {
        Column(Modifier.animateContentSize(tween(180)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val percent: @Composable () -> Unit = { Text(localized("%d%%", (p.fraction * 100).toInt()), style = MaterialTheme.typography.headlineMedium, maxLines = 1) }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!largeText()) j.spec.inputs.firstOrNull()?.let { Thumb(it, Modifier.size(64.dp).clip(MaterialTheme.shapes.small), 64.dp) }
                Column(Modifier.weight(1f)) {
                    Text(j.title.isolated(), style = MaterialTheme.typography.titleMedium, maxLines = if (largeText()) 2 else 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(when { paused -> R.string.state_paused; p.phase == Phase.ANALYSING -> R.string.phase_analysing; p.phase == Phase.FINISHING -> R.string.phase_finishing; p.phase == Phase.PREPARING -> R.string.preparing; else -> j.spec.tool.info.title }),
                        style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
                if (!largeText()) percent()
            }
            if (largeText()) percent()
            LinearProgressIndicator({ p.fraction }, Modifier.fillMaxWidth(), color = if (paused) c.outline else c.primary, trackColor = c.surfaceContainerHighest, drawStopIndicator = {})
            val facts = listOfNotNull(
                p.etaMs.takeIf { it > 0 && !paused }?.let { stringResource(R.string.time_left, formatEta(ctx, it)) },
                p.speed.takeIf { it >= 0.05f }?.let { localized("%.1f×", it) },
                p.fps.takeIf { it > 1 }?.let { localized("%d fps", it.toInt()) },
                p.bytesSoFar.takeIf { it > 100_000 }?.let(::formatBytes),
            ).joinToString("  ·  ") { it.isolated() }
            if (facts.isNotEmpty()) Text(facts, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ if (paused) q.resume() else q.pause() }) { Glyph(if (paused) R.drawable.ic_play_arrow else R.drawable.ic_pause, size = 18.dp); Text(stringResource(if (paused) R.string.resume else R.string.pause), Modifier.padding(start = 8.dp)) }
                OutlinedButton({ confirm = true }) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
    if (confirm) Confirm(stringResource(R.string.cancel_one_title), stringResource(R.string.cancel_one_text), stringResource(R.string.stop), { confirm = false }, danger = true, dismiss = stringResource(R.string.keep_going)) { q.cancel(j.id) }
}

@Composable
private fun JobRow(j: Job, modifier: Modifier, note: String?, onClick: () -> Unit, lifted: Boolean = false, actions: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = if (lifted) c.surfaceContainerHigh else c.surfaceContainerLow, shadowElevation = if (lifted) 6.dp else 0.dp) {
        Row((if (j.state.isActive) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!largeText()) j.spec.inputs.firstOrNull()?.let { Thumb(it, Modifier.size(52.dp).clip(MaterialTheme.shapes.small)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text((j.outputs.firstOrNull()?.name ?: j.title).isolated(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when {
                    j.state == JobState.DONE && j.spec.tool in SHRINKS -> SizeStrip(j.inputBytes, j.outputBytes, compact = true)
                    j.state == JobState.KEPT_ORIGINAL -> Text(stringResource(R.string.kept_original_short), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    j.state == JobState.DONE && j.outputs.isNotEmpty() -> Text(meta(j), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    else -> Text(note ?: stringResource(R.string.state_cancelled), style = MaterialTheme.typography.bodySmall.copy(hyphens = Hyphens.Auto), color = if (j.state == JobState.FAILED) c.error else c.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
            Row { actions() }
        }
    }
}

val SHRINKS = setOf(Tool.COMPRESS, Tool.CONVERT, Tool.CONVERT_AUDIO)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FailureSheet(j: Job, onClose: () -> Unit, onEdit: () -> Unit) {
    val graph = LocalGraph.current
    val ctx = LocalContext.current
    var log by rememberSaveable { mutableStateOf(false) }
    Sheet(j.title.isolated(), onClose) {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (j.state == JobState.KEPT_ORIGINAL) Text(stringResource(R.string.kept_original_text, formatBytes(j.outputBytes).isolated(), formatBytes(j.inputBytes).isolated()), style = MaterialTheme.typography.bodyMedium)
            else Text(stringResource(if (j.state == JobState.CANCELLED) R.string.state_cancelled else (j.error ?: JobError.UNKNOWN).messageRes), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Another encoder only helps when encoding a picture was what failed.
                val software = j.state == JobState.FAILED && (j.error ?: JobError.UNKNOWN) in setOf(JobError.UNKNOWN, JobError.UNSUPPORTED) && j.spec.container.kind == Kind.VIDEO && j.spec.tool != Tool.COMMAND && j.spec.video.encoder != EncoderPref.SOFTWARE
                when {
                    j.state == JobState.KEPT_ORIGINAL -> FilledTonalButton({ graph.queue.retry(j.id) { it.copy(keepIfLarger = false) }; onClose() }) { Text(stringResource(R.string.compress_anyway)) }
                    software -> FilledTonalButton({ graph.queue.retry(j.id) { it.copy(video = it.video.copy(encoder = EncoderPref.SOFTWARE)) }; onClose() }) { Text(stringResource(R.string.retry_software)) }
                    else -> FilledTonalButton({ graph.queue.retry(j.id); onClose() }) { Text(stringResource(R.string.retry)) }
                }
                OutlinedButton(onEdit) { Text(stringResource(R.string.change_options)) }
            }
            if (j.log.isNotBlank()) {
                FlowRow {
                    TextButton({ log = !log }) { Text(stringResource(R.string.technical_details)) }
                    TextButton({
                        ctx.getSystemService<android.content.ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("log", j.log))
                        if (Build.VERSION.SDK_INT < 33) toast(ctx, R.string.copied) // Newer versions confirm it themselves.
                    }) { Text(stringResource(R.string.copy)) }
                }
                if (log) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small) { Text(j.log.takeLast(3000), Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        }
    }
}
