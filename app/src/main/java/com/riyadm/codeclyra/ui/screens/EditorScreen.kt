package com.riyadm.codeclyra.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.media.Corner
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.RateMode
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.media.Watermark
import com.riyadm.codeclyra.ui.EditorState
import com.riyadm.codeclyra.ui.EditorViewModel
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.CropFrame
import com.riyadm.codeclyra.ui.components.EmptyState
import com.riyadm.codeclyra.ui.components.Expander
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.MediaPreview
import com.riyadm.codeclyra.ui.components.Note
import com.riyadm.codeclyra.ui.components.PreviewState
import com.riyadm.codeclyra.ui.components.ScreenBar
import com.riyadm.codeclyra.ui.components.SizeStrip
import com.riyadm.codeclyra.ui.components.Thumb
import com.riyadm.codeclyra.ui.components.rememberPreview
import com.riyadm.codeclyra.ui.components.setSpeed
import com.riyadm.codeclyra.ui.components.setVolume
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.formatDuration
import com.riyadm.codeclyra.ui.info

@Composable
fun EditorScreen(vm: EditorViewModel, onBack: () -> Unit, onAddFiles: (Tool) -> Unit, onInfo: (InputRef) -> Unit, onProfiles: () -> Unit, onStarted: (List<String>) -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val spec = s.spec
    if (spec == null) { LaunchedEffect(Unit) { onBack() }; return }
    val tool = spec.tool
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Files that arrive by sharing never pass the picker, so Android 7 to 9 may not have been asked yet.
    val askWrite = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { if (it) onStarted(vm.start()) }
    var setups by rememberSaveable { mutableStateOf(false) }
    if (setups) SetupSheet(vm, { setups = false }, onProfiles)
    val allBad = !s.loading && spec.inputs.all { it.uri in s.unreadable }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            ScreenBar(stringResource(tool.info.title), onBack) {
                if (tool == Tool.CONVERT || tool == Tool.COMPRESS || tool == Tool.CONVERT_AUDIO || tool == Tool.EXTRACT_AUDIO) GlyphButton(R.drawable.ic_star, stringResource(R.string.ready_setups)) { setups = true }
                if (spec.inputs.size == 1) GlyphButton(R.drawable.ic_info, stringResource(R.string.tool_info)) { onInfo(spec.inputs[0]) }
            }
        },
        bottomBar = { if (!allBad) StartBar(s) { if (mayWrite(ctx)) onStarted(vm.start()) else askWrite.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) } },
    ) { pad ->
        if (allBad) {
            EmptyState(R.drawable.ic_error, stringResource(R.string.cannot_open), stringResource(R.string.cannot_open_text), Modifier.padding(pad)) { Button(onBack) { Text(stringResource(R.string.back)) } }
            return@Scaffold
        }
        var part by rememberSaveable { mutableIntStateOf(0) }
        var cropRatio by rememberSaveable { mutableFloatStateOf(0f) }
        // One player for the whole screen; switching the layout must not restart it.
        val single = spec.inputs.firstOrNull()?.takeIf { !s.isBatch && !tool.multiInput && tool != Tool.COMMAND }
        val preview = single?.let { rememberPreview(it, s.durationMs) }
        if (preview != null) PreviewFollowsOptions(preview, spec)

        val stage: @Composable ColumnScope.() -> Unit = {
            if (preview != null && single != null) Stage(vm, s, spec, single, preview, part, { part = it }, cropRatio)
            else FileList(vm, s, spec) { onAddFiles(tool) }
        }
        val options: @Composable ColumnScope.() -> Unit = {
            if (s.unreadable.isNotEmpty()) Note(pluralStringResource(R.plurals.skipping_files, s.unreadable.size, s.unreadable.size), icon = R.drawable.ic_error, warn = true)
            ToolOptions(vm, s, spec, preview, part, { part = it }, cropRatio, { cropRatio = it }) { setups = true }
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad).imePadding()) {
            if (maxWidth >= 840.dp || (maxWidth > maxHeight && maxWidth >= 640.dp)) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = stage)
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp), content = options)
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = stage)
                    options()
                }
            }
        }
    }
}

private fun mayWrite(c: android.content.Context) = android.os.Build.VERSION.SDK_INT >= 29 ||
    androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

/** Speed, pitch, volume and the chosen range are audible and visible while editing. */
@Composable
private fun PreviewFollowsOptions(p: PreviewState, spec: JobSpec) {
    LaunchedEffect(p, spec.video.playbackSpeed, spec.audio.keepPitch) { p.setSpeed(spec.video.playbackSpeed, spec.audio.keepPitch) }
    LaunchedEffect(p, spec.audio.volume, spec.audio.originalVolume) { p.setVolume(spec.audio.volume * spec.audio.originalVolume / 100) }
    LaunchedEffect(p, spec.trim) { p.range = if (spec.trim.segments.size == 1 && !spec.trim.remove) spec.trim.segments[0].let { it.startMs..it.endMs } else null }
}

@Composable
private fun Stage(vm: EditorViewModel, s: EditorState, spec: JobSpec, ref: InputRef, preview: PreviewState, part: Int, onPart: (Int) -> Unit, cropRatio: Float) {
    val v = s.info?.video
    val aspect = if (v != null && v.displayHeight > 0) v.displayWidth.toFloat() / v.displayHeight else 0f
    val trims = spec.tool in setOf(Tool.TRIM_VIDEO, Tool.TRIM_AUDIO, Tool.GIF)
    val crop = spec.video.crop.takeIf { spec.tool == Tool.CROP }
    MediaPreview(preview, ref, aspect = aspect, rotate = spec.video.rotate, flipH = spec.video.flipH, flipV = spec.video.flipV, controls = !trims, bigButton = spec.tool != Tool.CROP) {
        spec.video.watermark?.takeIf { spec.tool == Tool.WATERMARK }?.let { WatermarkPreview(it) }
        if (spec.tool == Tool.CROP && aspect > 0) CropFrame(crop ?: com.riyadm.codeclyra.media.CropRect(0f, 0f, 1f, 1f), cropRatio, aspect) { r -> vm.update { it.copy(video = it.video.copy(crop = r)) } }
    }
    if (trims) TrimStage(vm, s, spec, ref, preview, part, onPart)
    else Text(listOfNotNull(ref.name, formatBytes(s.info?.sizeBytes ?: ref.size)).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
}

/** The mark where it will end up, in the same proportions the encoder uses. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.WatermarkPreview(w: Watermark) = BoxWithConstraints(Modifier.matchParentSize().alpha(w.opacity)) {
    val mod = Modifier.align(when (w.corner) {
        Corner.TOP_LEFT -> Alignment.TopStart; Corner.TOP_RIGHT -> Alignment.TopEnd; Corner.CENTER -> Alignment.Center
        Corner.BOTTOM_LEFT -> Alignment.BottomStart; Corner.BOTTOM_RIGHT -> Alignment.BottomEnd
    }).padding(minOf(maxWidth, maxHeight) * 0.03f)
    if (w.imageUri != null) {
        val previews = LocalGraph.current.previews
        val bmp by produceState<android.graphics.Bitmap?>(null, w.imageUri) { value = previews.thumbnail(InputRef(w.imageUri, "logo"), 640) }
        bmp?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, mod.width(maxWidth * w.size)) }
    } else if (w.text.isNotBlank()) {
        val size = with(androidx.compose.ui.platform.LocalDensity.current) { (maxHeight * w.size * 0.27f).toSp() }
        Text(w.text.trim(), mod, color = androidx.compose.ui.graphics.Color.White, fontFamily = androidx.compose.ui.text.font.FontFamily.Default, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = size, lineHeight = size * 1.15f)
    }
}

/** Estimate on the left, one clear action on the right. */
@Composable
private fun StartBar(s: EditorState, onStart: () -> Unit) {
    val spec = s.spec ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        // Lying down, a phone has little height, so both share one line.
        val window = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.let { it.width.toDp() to it.height.toDp() } }
        val low = window.second < 480.dp && window.first >= 640.dp
        val bar = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = if (low) 20.dp else 16.dp, vertical = if (low) 8.dp else 12.dp)
        val estimate: @Composable (Modifier) -> Unit = { mod ->
            val measured = (s.test as? com.riyadm.codeclyra.ui.QualityTest.Done)?.result?.takeIf { !s.isBatch }
            val smart = spec.video.rate == RateMode.SMART && !s.copiesVideo && spec.container.kind == Kind.VIDEO && spec.container.video.isNotEmpty()
            when {
                measured != null -> SizeStrip(if (s.sourceBytes > 0) measured.sourceBytes else 0, measured.predictedTotalBytes, mod, approximate = true)
                s.estimate != null && !smart && s.sourceBytes <= 0 -> Text(stringResource(R.string.about_size, formatBytes(s.estimate)), mod, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.estimate != null && !smart -> SizeStrip(s.sourceBytes, s.estimate, mod, approximate = !s.copiesVideo)
                s.loading && s.infos.isEmpty() -> Text(stringResource(R.string.reading_file), mod, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                smart -> Text(stringResource(R.string.smart_footer, formatBytes(s.sourceBytes)), mod, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val action: @Composable (Modifier) -> Unit = { mod ->
            val ready = s.infos.isNotEmpty() && (!spec.tool.multiInput || spec.inputs.count { it.uri !in s.unreadable } >= 2) && problem(s, spec) == null
            Button(onStart, mod, enabled = ready, contentPadding = PaddingValues(vertical = 14.dp),
                // The disabled label says what is missing, so it has to stay readable.
                colors = ButtonDefaults.buttonColors(disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                if (s.infos.isEmpty()) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(problem(s, spec) ?: if (s.isBatch) pluralStringResource(R.plurals.start_many, spec.inputs.size, spec.inputs.size) else stringResource(actionLabel(spec.tool)), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (low) Row(bar, horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { estimate(Modifier.fillMaxWidth()) }; action(Modifier.weight(1f)) }
        else Column(bar, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) { val mod = Modifier.widthIn(max = 640.dp).fillMaxWidth(); estimate(mod); action(mod) }
    }
}

/** Why the job cannot start yet, or null. */
@Composable
private fun problem(s: EditorState, spec: JobSpec): String? {
    val i = s.info ?: return null
    return when {
        spec.tool == Tool.REPLACE_AUDIO && spec.tracks.externalAudio.isEmpty() -> stringResource(R.string.need_audio_file)
        spec.tool == Tool.SUBTITLES && spec.tracks.externalSubtitles.isEmpty() && spec.tracks.subtitles.isEmpty() && spec.video.burnSubtitle == -1 -> stringResource(R.string.need_subtitle_file)
        spec.tool == Tool.WATERMARK && spec.video.watermark?.let { it.text.isBlank() && it.imageUri == null } == true -> stringResource(R.string.need_watermark)
        spec.tool == Tool.COMMAND && ("{in}" !in spec.command && "{in1}" !in spec.command || "{out}" !in spec.command) -> stringResource(R.string.need_command)
        spec.container.kind == Kind.AUDIO && spec.tool != Tool.TAGS && i.audio == null -> stringResource(R.string.err_no_audio)
        spec.tool.kind == Kind.VIDEO && !spec.tool.info.anyKind && spec.tool != Tool.EXTRACT_AUDIO && spec.container.kind == Kind.VIDEO && i.video == null -> stringResource(R.string.err_no_video)
        spec.video.rate == RateMode.TARGET_SIZE && spec.video.targetBytes <= 0 && spec.container.video.isNotEmpty() -> stringResource(R.string.need_target)
        else -> null
    }
}

private fun actionLabel(t: Tool) = when (t) {
    Tool.COMPRESS -> R.string.tool_compress
    Tool.CONVERT, Tool.CONVERT_AUDIO -> R.string.tool_convert
    Tool.EXTRACT_AUDIO -> R.string.action_extract
    Tool.TRIM_VIDEO, Tool.TRIM_AUDIO -> R.string.action_cut
    Tool.MERGE_VIDEO, Tool.MERGE_AUDIO -> R.string.action_merge
    Tool.CROP -> R.string.action_crop
    Tool.SPLIT -> R.string.action_split
    Tool.GIF -> R.string.action_create
    Tool.FRAMES -> R.string.action_save_pictures
    Tool.REPAIR -> R.string.action_repair
    Tool.COMMAND -> R.string.action_run
    else -> R.string.save
}

/** Files for a batch or a merge. */
@Composable
private fun FileList(vm: EditorViewModel, s: EditorState, spec: JobSpec, onAdd: () -> Unit) {
    val total = spec.inputs.sumOf { it.part(s.infos[it.uri]?.durationMs ?: it.durationMs).lengthMs }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(pluralStringResource(R.plurals.files, spec.inputs.size, spec.inputs.size), style = MaterialTheme.typography.titleMedium)
            Text(listOf(formatDuration(total), formatBytes(spec.inputs.sumOf { it.size })).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.FilledTonalButton(onAdd, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
            com.riyadm.codeclyra.ui.components.Glyph(R.drawable.ic_add, size = 18.dp); Text(stringResource(R.string.add_files), Modifier.padding(start = 8.dp))
        }
    }
    if (spec.tool.multiInput) MergeList(vm, s, spec)
    else LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(spec.inputs, key = { i, f -> "$i${f.uri}" }) { i, f ->
            Box {
                Thumb(f, Modifier.size(84.dp).clip(MaterialTheme.shapes.medium), 84.dp)
                if (spec.inputs.size > 1) androidx.compose.material3.FilledIconButton({ vm.update { it.copy(inputs = it.inputs.filterIndexed { k, _ -> k != i }) } }, Modifier.align(Alignment.TopEnd).padding(4.dp).size(28.dp),
                    colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f), contentColor = MaterialTheme.colorScheme.onSurface)) {
                    com.riyadm.codeclyra.ui.components.Glyph(R.drawable.ic_close, size = 16.dp, label = stringResource(R.string.remove))
                }
            }
        }
    }
}
