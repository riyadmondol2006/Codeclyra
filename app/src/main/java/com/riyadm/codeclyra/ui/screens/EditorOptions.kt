package com.riyadm.codeclyra.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.engine.DeviceCaps
import com.riyadm.codeclyra.engine.Planner
import com.riyadm.codeclyra.engine.Source
import com.riyadm.codeclyra.media.ACodec
import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.Corner
import com.riyadm.codeclyra.media.EncoderPref
import com.riyadm.codeclyra.media.ExternalTrack
import com.riyadm.codeclyra.media.FitMode
import com.riyadm.codeclyra.media.H264Profile
import com.riyadm.codeclyra.media.Hdr
import com.riyadm.codeclyra.media.HdrMode
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.MediaInfo
import com.riyadm.codeclyra.media.MergeMode
import com.riyadm.codeclyra.media.RateMode
import com.riyadm.codeclyra.media.Segment
import com.riyadm.codeclyra.media.SpeedPreset
import com.riyadm.codeclyra.media.SubMode
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.media.VCodec
import com.riyadm.codeclyra.media.Watermark
import com.riyadm.codeclyra.ui.EditorState
import com.riyadm.codeclyra.ui.EditorViewModel
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.Preset
import com.riyadm.codeclyra.ui.QualityTest
import com.riyadm.codeclyra.ui.components.BaseRow
import com.riyadm.codeclyra.ui.components.BeforeAfter
import com.riyadm.codeclyra.ui.components.ChipsRow
import com.riyadm.codeclyra.ui.components.Choice
import com.riyadm.codeclyra.ui.components.ChoiceRow
import com.riyadm.codeclyra.ui.components.Expander
import com.riyadm.codeclyra.ui.components.FieldRow
import com.riyadm.codeclyra.ui.components.Glyph
import com.riyadm.codeclyra.ui.components.GlyphButton
import com.riyadm.codeclyra.ui.components.Group
import com.riyadm.codeclyra.ui.components.MediaPreview
import com.riyadm.codeclyra.ui.components.NavRow
import com.riyadm.codeclyra.ui.components.Note
import com.riyadm.codeclyra.ui.components.PreviewState
import com.riyadm.codeclyra.ui.components.PromptDialog
import com.riyadm.codeclyra.ui.components.RowDivider
import com.riyadm.codeclyra.ui.components.Sheet
import com.riyadm.codeclyra.ui.components.SheetAction
import com.riyadm.codeclyra.ui.components.SliderRow
import com.riyadm.codeclyra.ui.components.SwitchRow
import com.riyadm.codeclyra.ui.components.Thumb
import com.riyadm.codeclyra.ui.components.TimeField
import com.riyadm.codeclyra.ui.components.Timeline
import com.riyadm.codeclyra.ui.components.centredCrop
import com.riyadm.codeclyra.ui.components.localized
import com.riyadm.codeclyra.ui.components.rememberPreview
import com.riyadm.codeclyra.ui.components.setVolume
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.formatDuration
import com.riyadm.codeclyra.ui.formatSize
import com.riyadm.codeclyra.ui.formatFps
import com.riyadm.codeclyra.ui.savedPercent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

// region ---- which sections each tool shows ----

@Composable
fun ColumnScope.ToolOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec, preview: PreviewState?, part: Int, onPart: (Int) -> Unit, cropRatio: Float, onRatio: (Float) -> Unit, onSetups: () -> Unit) {
    val t = spec.tool
    val audioOut = spec.container.kind == Kind.AUDIO
    when (t) {
        Tool.COMPRESS -> { RateGroup(vm, s, spec); PriorityGroup(vm, spec); SizeGroup(vm, s, spec) }
        Tool.CONVERT -> { SetupRow(s, onSetups); FormatGroup(vm, spec); VideoCodecGroup(vm, s, spec) }
        Tool.EXTRACT_AUDIO, Tool.CONVERT_AUDIO -> { SetupRow(s, onSetups); FormatGroup(vm, spec); AudioGroup(vm, s, spec) }
        Tool.TRIM_VIDEO, Tool.TRIM_AUDIO -> TrimOptions(vm, s, spec)
        Tool.MERGE_VIDEO -> { MergeOptions(vm, s, spec); FormatGroup(vm, spec) }
        Tool.MERGE_AUDIO -> { MergeOptions(vm, s, spec); FormatGroup(vm, spec); AudioGroup(vm, s, spec) }
        Tool.CROP -> { CropOptions(vm, s, spec, cropRatio, onRatio); ShapeGroup(vm, spec) }
        Tool.SPEED -> SpeedOptions(vm, spec)
        Tool.SPLIT -> SplitOptions(vm, s, spec)
        Tool.GIF -> GifOptions(vm, spec)
        Tool.FRAMES -> FrameOptions(vm, spec, preview)
        Tool.STABILIZE -> StabilizeOptions(vm, spec)
        Tool.SUBTITLES -> SubtitleOptions(vm, s, spec)
        Tool.WATERMARK -> WatermarkOptions(vm, spec)
        Tool.REPLACE_AUDIO -> MusicOptions(vm, s, spec)
        Tool.CLEAN_AUDIO -> { CleanOptions(vm, spec); FormatGroup(vm, spec) }
        Tool.TAGS -> TagOptions(vm, s, spec)
        Tool.REPAIR -> { Note(stringResource(R.string.repair_note)); FormatGroup(vm, spec) }
        Tool.COMMAND -> CommandOptions(vm, spec)
    }
    if (t in setOf(Tool.TAGS, Tool.REPAIR, Tool.COMMAND, Tool.FRAMES, Tool.GIF)) { OutputGroup(vm, s, spec); return }

    var more by rememberSaveable(t) { mutableStateOf(false) }
    Expander(stringResource(R.string.more_options), more, { more = !more }) {
        if (!audioOut) {
            if (t == Tool.COMPRESS) FormatGroup(vm, spec)
            if (t !in setOf(Tool.CONVERT, Tool.REPLACE_AUDIO, Tool.SUBTITLES) || (t == Tool.SUBTITLES && spec.video.burnSubtitle != -1)) VideoCodecGroup(vm, s, spec, withRate = t != Tool.COMPRESS)
            if (t !in setOf(Tool.COMPRESS, Tool.REPLACE_AUDIO, Tool.SUBTITLES)) SizeGroup(vm, s, spec)
            if (t !in setOf(Tool.CROP, Tool.REPLACE_AUDIO, Tool.SUBTITLES, Tool.MERGE_VIDEO)) ShapeGroup(vm, spec)
            if (t !in setOf(Tool.REPLACE_AUDIO, Tool.SUBTITLES, Tool.MERGE_VIDEO)) PictureGroup(vm, s, spec)
            if (t != Tool.REPLACE_AUDIO) AudioGroup(vm, s, spec)
            if (t == Tool.MERGE_VIDEO) MusicOptions(vm, s, spec)
            if (t in setOf(Tool.COMPRESS, Tool.CONVERT, Tool.CROP, Tool.SPEED, Tool.STABILIZE, Tool.WATERMARK) && (!s.isBatch || spec.container.multiAudio || spec.container.subs != SubMode.NONE)) { if (s.isBatch) ManyTracksGroup(vm, spec) else TrackGroup(vm, s, spec) }
        }
        if (audioOut && t !in setOf(Tool.EXTRACT_AUDIO, Tool.CONVERT_AUDIO, Tool.MERGE_AUDIO)) { if (t != Tool.CLEAN_AUDIO) FormatGroup(vm, spec); AudioGroup(vm, s, spec) }
        if (audioOut) SoundGroup(vm, spec)
        if (t == Tool.EXTRACT_AUDIO && (s.info?.audios?.size ?: 0) > 1) AudioTrackPick(vm, s, spec)
        MetaGroup(vm, s, spec)
        OutputGroup(vm, s, spec)
    }
}

// endregion

// region ---- quality ----

@Composable
private fun RateGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val v = spec.video
    Group(stringResource(R.string.how_small)) {
        ChipsRow(null, listOf(Choice(RateMode.SMART, stringResource(R.string.rate_smart)), Choice(RateMode.TARGET_SIZE, stringResource(R.string.rate_target)), Choice(RateMode.QUALITY, stringResource(R.string.rate_quality)), Choice(RateMode.BITRATE, stringResource(R.string.rate_bitrate))), v.rate) { r ->
            vm.update {
                // One limit in megabytes rarely suits several files, so those start with half of each.
                if (r != RateMode.TARGET_SIZE || it.video.targetBytes > 0) it.copy(video = it.video.copy(rate = r))
                else it.copy(video = it.video.copy(rate = r, targetShare = if (s.isBatch) 0.5f else 0f, targetBytes = (s.sourceBytes / maxOf(1, it.inputs.size) / 2).let { b -> if (s.isBatch) maxOf(1, b) else b.coerceIn(2_000_000, 100_000_000) }))
            }
        }
        RateControls(vm, s, spec)
    }
}

/** Codec and encoder as one plain decision. The separate settings stay available under More options. */
@Composable
private fun PriorityGroup(vm: EditorViewModel, spec: JobSpec) {
    val hw = DeviceCaps.caps.hardware
    val v = spec.video
    val codec = v.codec ?: spec.container.video.first()
    val software = v.encoder == EncoderPref.SOFTWARE
    val options = listOfNotNull(
        Triple(VCodec.HEVC, EncoderPref.AUTO, R.string.prio_fast to R.string.prio_fast_hint).takeIf { VCodec.HEVC in hw },
        Triple(VCodec.AV1, EncoderPref.SOFTWARE, R.string.prio_small to R.string.prio_small_hint),
        Triple(VCodec.H264, EncoderPref.AUTO, R.string.prio_compatible to R.string.prio_compatible_hint),
    ).filter { it.first in spec.container.video }
    if (options.size < 2) return
    Group(stringResource(R.string.priority)) {
        options.forEach { (c, e, t) ->
            val on = codec == c && software == (e == EncoderPref.SOFTWARE)
            BaseRow(stringResource(t.first), Modifier.selectable(on, role = Role.RadioButton) { vm.update { it.copy(video = it.video.copy(codec = c, encoder = e)) } }, stringResource(t.second)) { androidx.compose.material3.RadioButton(on, null) }
        }
    }
}

@Composable
private fun RateControls(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val v = spec.video
    when (v.rate) {
        RateMode.SMART -> {
            listOf(95 to (R.string.smart_identical to R.string.smart_identical_hint), 93 to (R.string.smart_great to R.string.smart_great_hint), 86 to (R.string.smart_small to R.string.smart_small_hint), 75 to (R.string.smart_tiny to R.string.smart_tiny_hint)).forEach { (score, t) ->
                BaseRow(stringResource(t.first), Modifier.selectable(v.smartScore == score, role = Role.RadioButton) { vm.update { it.copy(video = it.video.copy(smartScore = score)) } }, stringResource(t.second)) { androidx.compose.material3.RadioButton(v.smartScore == score, null) }
            }
            RowDivider()
            TestRow(vm, s)
        }
        RateMode.QUALITY -> SliderRow(stringResource(R.string.quality), "${v.quality}", v.quality.toFloat(), 0f..100f, ends = stringResource(R.string.smaller_file) to stringResource(R.string.better_picture)) { q -> vm.update { it.copy(video = it.video.copy(quality = q.roundToInt())) } }
        RateMode.BITRATE -> SliderRow(stringResource(R.string.video_bitrate), localized("%.1f Mbps", v.bitrateKbps / 1000f), kotlin.math.log2(v.bitrateKbps / 100f), 0f..9.3f) { x -> vm.update { it.copy(video = it.video.copy(bitrateKbps = (100 * Math.pow(2.0, x.toDouble()) / 50).roundToInt() * 50)) } }
        RateMode.TARGET_SIZE -> {
            var custom by rememberSaveable { mutableStateOf(false) }
            val presets = listOf(8L to "8 MB", 10L to "10 MB", 16L to "16 MB", 25L to "25 MB", 50L to "50 MB", 100L to "100 MB")
            val src = if (spec.tool.multiInput) s.sourceBytes else s.sourceBytes / maxOf(1, spec.inputs.size)
            val shared = v.targetShare > 0 && src > 0
            val bytes = if (shared) (src * v.targetShare).toLong() else v.targetBytes
            val exact = presets.any { it.first * 1_000_000 == bytes } && !shared
            ChipsRow(stringResource(R.string.no_larger_than), presets.map { Choice(it.first * 1_000_000, it.second) } + Choice(-1L, if (exact || shared && s.isBatch) stringResource(R.string.custom) else formatBytes(bytes)),
                if (exact) bytes else if (shared && s.isBatch) null else -1L, stringResource(R.string.target_hint)) { b -> if (b < 0) custom = true else vm.update { it.copy(video = it.video.copy(targetBytes = b, targetShare = 0f)) } }
            // With several files the share counts for each of them, which one size for all cannot show.
            if (src > 0) SliderRow(stringResource(R.string.share_of_original), if (s.isBatch && !shared) stringResource(R.string.off) else "${(bytes * 100.0 / src).roundToInt().coerceIn(1, 100)}%", if (s.isBatch && !shared) 1f else (bytes.toFloat() / src).coerceIn(0.02f, 1f), 0.02f..1f, hint = if (s.isBatch) stringResource(R.string.share_each_hint) else null) { x -> vm.update { it.copy(video = it.video.copy(targetBytes = (src * x).toLong(), targetShare = x)) } }
            if (custom) PromptDialog(stringResource(R.string.no_larger_than), "%.1f".format(Locale.ROOT, bytes / 1e6), "MB", stringResource(R.string.set), { custom = false }, { (it.replace(',', '.').toDoubleOrNull() ?: 0.0) > 0.1 }, true) { t -> vm.update { it.copy(video = it.video.copy(targetBytes = (t.replace(',', '.').toDouble() * 1e6).toLong(), targetShare = 0f)) } }
        }
    }
}

/** Encodes short samples and shows the result before the whole video is processed. */
@Composable
private fun TestRow(vm: EditorViewModel, s: EditorState) = Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    when (val t = s.test) {
        QualityTest.None, QualityTest.Failed -> {
            if (t == QualityTest.Failed) Text(stringResource(R.string.test_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            FilledTonalButton({ vm.testQuality() }, enabled = s.info?.video != null) { Glyph(R.drawable.ic_compare, size = 18.dp); Text(stringResource(R.string.test_quality), Modifier.padding(start = 8.dp)) }
        }
        is QualityTest.Running -> {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.testing), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); TextButton({ vm.cancelTest() }) { Text(stringResource(R.string.cancel)) } }
            LinearProgressIndicator({ t.progress }, Modifier.fillMaxWidth(), drawStopIndicator = {})
        }
        is QualityTest.Done -> {
            if (t.before != null && t.after != null) BeforeAfter(t.before, t.after)
            val r = t.result
            Text(if (r.pointless) stringResource(R.string.already_small) else stringResource(R.string.test_result, savedPercent(r.sourceBytes, r.predictedTotalBytes), r.score.roundToInt(), scoreWord(r.score)), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// endregion

// region ---- format and codecs ----

@Composable
private fun FormatGroup(vm: EditorViewModel, spec: JobSpec) {
    val list = if (spec.container.kind == Kind.AUDIO) Container.audioOutputs else Container.videoOutputs
    var all by rememberSaveable { mutableStateOf(false) }
    val main = if (spec.container.kind == Kind.AUDIO) listOf(Container.MP3, Container.M4A, Container.WAV, Container.FLAC, Container.OPUS, Container.OGG) else listOf(Container.MP4, Container.MKV, Container.MOV, Container.WEBM, Container.AVI, Container.GP3)
    val shown = if (all) list else (main + spec.container).distinct()
    Group(stringResource(R.string.save_as)) {
        ChipsRow<Container?>(null, shown.map { Choice<Container?>(it, it.label) } + if (all) emptyList() else listOf(Choice<Container?>(null, stringResource(R.string.all_formats))), spec.container) { c -> if (c == null) all = true else vm.setContainer(c) }
    }
}

@Composable
private fun codecHint(c: VCodec) = when (c) {
    VCodec.H264 -> R.string.codec_h264; VCodec.HEVC -> R.string.codec_hevc; VCodec.AV1 -> R.string.codec_av1; VCodec.VP9 -> R.string.codec_vp9; VCodec.VP8 -> R.string.codec_vp8
    VCodec.MPEG4 -> R.string.codec_mpeg4; VCodec.XVID, VCodec.DIVX -> R.string.codec_xvid; VCodec.MPEG2 -> R.string.codec_mpeg2; VCodec.MPEG1 -> R.string.codec_mpeg1; VCodec.H263 -> R.string.codec_h263
    VCodec.WMV2, VCodec.WMV1 -> R.string.codec_wmv; VCodec.FLV1 -> R.string.codec_flv1; VCodec.PRORES -> R.string.codec_prores; VCodec.COPY -> R.string.codec_copy
}.let { stringResource(it) }

@Composable
private fun audioHint(c: ACodec) = when (c) {
    ACodec.AAC -> R.string.acodec_aac; ACodec.MP3 -> R.string.acodec_mp3; ACodec.OPUS -> R.string.acodec_opus; ACodec.VORBIS -> R.string.acodec_vorbis; ACodec.AC3, ACodec.EAC3 -> R.string.acodec_ac3; ACodec.MP2 -> R.string.acodec_mp2
    ACodec.FLAC -> R.string.acodec_flac; ACodec.ALAC -> R.string.acodec_alac; ACodec.PCM -> R.string.acodec_pcm; ACodec.WMA2, ACodec.WMA1 -> R.string.acodec_wma; ACodec.COPY -> R.string.codec_copy; ACodec.NONE -> R.string.acodec_none
}.let { stringResource(it) }

@Composable
private fun VideoCodecGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec, withRate: Boolean = true) {
    val v = spec.video
    val src = s.info?.video
    val canCopy = src != null && src.codec in spec.container.copyVideo && spec.tool != Tool.MERGE_VIDEO && spec.tool != Tool.COMPRESS && spec.tool != Tool.SPEED && spec.tool != Tool.CROP
    val rec = stringResource(R.string.recommended)
    val current = v.codec ?: spec.container.video.first()
    Group(stringResource(R.string.video)) {
        ChoiceRow(stringResource(R.string.video_codec), (if (canCopy) listOf(Choice(VCodec.COPY, stringResource(R.string.keep_as_is), codecHint(VCodec.COPY), stringResource(R.string.fastest))) else emptyList()) +
            spec.container.video.mapIndexed { i, c -> Choice(c, c.label, codecHint(c), if (i == 0) rec else null) }, current) { c -> vm.update { it.copy(video = it.video.copy(codec = c)) } }
        if (current == VCodec.COPY && canCopy) return@Group
        if (withRate) {
            RowDivider()
            ChipsRow(stringResource(R.string.quality), listOf(Choice(RateMode.QUALITY, stringResource(R.string.rate_quality)), Choice(RateMode.SMART, stringResource(R.string.rate_smart)), Choice(RateMode.TARGET_SIZE, stringResource(R.string.rate_target)), Choice(RateMode.BITRATE, stringResource(R.string.rate_bitrate)))
                .filter { it.value != RateMode.SMART || (current.scale != null && spec.tool !in setOf(Tool.MERGE_VIDEO, Tool.SPLIT)) }, v.rate) { r -> vm.update { it.copy(video = it.video.copy(rate = r, targetBytes = if (r == RateMode.TARGET_SIZE && it.video.targetBytes <= 0) 25_000_000 else it.video.targetBytes)) } }
            RateControls(vm, s, spec)
        }
        val hw = DeviceCaps.caps.hardware[current]
        if (hw != null) {
            RowDivider()
            ChoiceRow(stringResource(R.string.encoder), listOf(
                Choice(EncoderPref.AUTO, stringResource(R.string.encoder_auto), stringResource(R.string.encoder_auto_hint)),
                Choice(EncoderPref.HARDWARE, stringResource(R.string.encoder_hw), stringResource(R.string.encoder_hw_hint)),
                Choice(EncoderPref.SOFTWARE, stringResource(R.string.encoder_sw), stringResource(R.string.encoder_sw_hint)),
            ), v.encoder) { e -> vm.update { it.copy(video = it.video.copy(encoder = e)) } }
        }
        if (!s.usesHardware && current in setOf(VCodec.H264, VCodec.HEVC, VCodec.AV1, VCodec.VP9, VCodec.VP8)) {
            RowDivider()
            ChoiceRow(stringResource(R.string.effort), listOf(SpeedPreset.ULTRAFAST to R.string.effort_ultrafast, SpeedPreset.VERYFAST to R.string.effort_veryfast, SpeedPreset.FAST to R.string.effort_fast, SpeedPreset.MEDIUM to R.string.effort_medium, SpeedPreset.SLOW to R.string.effort_slow, SpeedPreset.VERYSLOW to R.string.effort_veryslow)
                .map { (p, t) -> Choice(p, stringResource(t)) }, v.speed, stringResource(R.string.effort_hint)) { p -> vm.update { it.copy(video = it.video.copy(speed = p)) } }
        }
        if (current == VCodec.H264) {
            RowDivider()
            ChoiceRow(stringResource(R.string.h264_profile), listOf(
                Choice(H264Profile.HIGH, "High", stringResource(R.string.h264_high_hint), rec), Choice(H264Profile.HIGH_42, "High, level 4.2", stringResource(R.string.h264_high42_hint)),
                Choice(H264Profile.MAIN, "Main", stringResource(R.string.h264_main_hint)), Choice(H264Profile.BASELINE, "Baseline", stringResource(R.string.h264_baseline_hint)),
            ), v.h264, stringResource(R.string.h264_profile_hint)) { p -> vm.update { it.copy(video = it.video.copy(h264 = p)) } }
        }
        if (current in setOf(VCodec.HEVC, VCodec.AV1, VCodec.VP9)) {
            RowDivider()
            SwitchRow(stringResource(R.string.ten_bit), v.tenBit ?: ((src?.bitDepth ?: 8) > 8), stringResource(R.string.ten_bit_hint)) { on -> vm.update { it.copy(video = it.video.copy(tenBit = on)) } }
        }
        if (src != null && src.hdr != Hdr.NONE) {
            RowDivider()
            ChipsRow(stringResource(R.string.hdr_video, src.hdr.label), listOf(Choice(HdrMode.KEEP, stringResource(R.string.hdr_keep)), Choice(HdrMode.TO_SDR, stringResource(R.string.hdr_sdr))), if (current !in setOf(VCodec.HEVC, VCodec.AV1, VCodec.VP9)) HdrMode.TO_SDR else v.hdr, stringResource(R.string.hdr_hint)) { h ->
                vm.update { it.copy(video = it.video.copy(hdr = h)) }
            }
        }
    }
}

// endregion

// region ---- size and picture ----

@Composable
private fun SizeGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val v = spec.video
    val src = s.info?.video
    val short = src?.let { minOf(it.displayWidth, it.displayHeight) } ?: 0
    var custom by rememberSaveable { mutableStateOf(false) }
    var customFps by rememberSaveable { mutableStateOf(false) }
    val original = stringResource(R.string.original)
    val key = when { v.customWidth > 0 || v.customHeight > 0 -> -1; else -> v.shortSide }
    Group(stringResource(R.string.size)) {
        ChoiceRow(stringResource(R.string.resolution), listOf(Choice(0, if (src != null && !s.isBatch) "$original  ·  ${formatSize(src.displayWidth, src.displayHeight)}" else original)) +
            listOf(4320 to "8K", 2160 to "4K", 1440 to "2K", 1080 to "Full HD", 960 to "", 720 to "HD", 640 to "", 540 to "qHD", 480 to "SD", 360 to "", 320 to "", 240 to "", 144 to "").map { (p, n) -> Choice<Int>(p, if (n.isEmpty()) "${p}p" else "${p}p  ·  $n", if (short in 1 until p) stringResource(R.string.upscale_hint) else null) }.sortedBy { c -> if (short > 0 && c.value > short) 1 else 0 } +
            Choice(-1, if (key == -1) formatSize(s.outWidth, s.outHeight) else stringResource(R.string.custom)), key) { p -> if (p == -1) custom = true else vm.update { it.copy(video = it.video.copy(shortSide = p, customWidth = 0, customHeight = 0)) } }
        RowDivider()
        val rates = listOf(300.0, 240.0, 120.0, 72.0, 60.0, 50.0, 30.0, 29.97, 25.0, 24.0, 23.976, 15.0, 10.0)
        ChoiceRow(stringResource(R.string.frame_rate), listOf(Choice(0.0, if (src != null && src.fps > 0 && !s.isBatch) "$original  ·  ${formatFps(src.fps)} fps" else original)) + rates.map { Choice(it, "${formatFps(it)} fps") } + Choice(-1.0, if (v.fps > 0 && v.fps !in rates) "${formatFps(v.fps)} fps" else stringResource(R.string.custom)),
            if (v.fps > 0 && v.fps !in rates) -1.0 else v.fps) { f -> if (f < 0) customFps = true else vm.update { it.copy(video = it.video.copy(fps = f)) } }
    }
    if (custom) CustomSize(s, spec, { custom = false }) { w, h -> vm.update { it.copy(video = it.video.copy(shortSide = 0, customWidth = w, customHeight = h)) } }
    if (customFps) PromptDialog(stringResource(R.string.frame_rate), if (v.fps > 0) formatFps(v.fps) else "", "fps", stringResource(R.string.set), { customFps = false }, { (it.replace(',', '.').toDoubleOrNull() ?: 0.0) in 1.0..300.0 }, true) { t -> vm.update { it.copy(video = it.video.copy(fps = t.replace(',', '.').toDouble())) } }
}

@Composable
private fun CustomSize(s: EditorState, spec: JobSpec, onClose: () -> Unit, onSet: (Int, Int) -> Unit) {
    val r = if (s.outWidth > 0 && s.outHeight > 0) s.outWidth.toDouble() / s.outHeight else 16.0 / 9
    var w by rememberSaveable { mutableStateOf("${s.outWidth.takeIf { it > 0 } ?: 1280}") }
    var h by rememberSaveable { mutableStateOf("${s.outHeight.takeIf { it > 0 } ?: 720}") }
    var lock by rememberSaveable { mutableStateOf(true) }
    val wi = w.toIntOrNull() ?: 0; val hi = h.toIntOrNull() ?: 0
    fun ok(x: Int) = x in 32..8192
    androidx.compose.material3.AlertDialog(onClose, title = { Text(stringResource(R.string.custom_size), style = MaterialTheme.typography.titleLarge) }, text = {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val num = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                androidx.compose.material3.OutlinedTextField(w, { t -> w = t.filter(Char::isDigit).take(4); if (lock) w.toIntOrNull()?.let { h = "${(it / r / 2).roundToInt() * 2}" } }, Modifier.weight(1f), label = { Text(stringResource(R.string.width)) }, singleLine = true, isError = !ok(wi), keyboardOptions = num)
                androidx.compose.material3.OutlinedTextField(h, { t -> h = t.filter(Char::isDigit).take(4); if (lock) h.toIntOrNull()?.let { w = "${(it * r / 2).roundToInt() * 2}" } }, Modifier.weight(1f), label = { Text(stringResource(R.string.height)) }, singleLine = true, isError = !ok(hi), keyboardOptions = num)
            }
            Row(Modifier.toggleable(lock, role = Role.Checkbox) { lock = it }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(lock, null); Text(stringResource(R.string.keep_shape), Modifier.padding(start = 8.dp)) }
        }
    }, confirmButton = { TextButton({ onSet(wi / 2 * 2, hi / 2 * 2); onClose() }, enabled = ok(wi) && ok(hi)) { Text(stringResource(R.string.set)) } }, dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } })
}

private val RATIOS = listOf(0 to 0, 16 to 9, 9 to 16, 1 to 1, 4 to 5, 4 to 3, 3 to 4, 2 to 1, 1 to 2, 21 to 9)

@Composable
private fun ShapeGroup(vm: EditorViewModel, spec: JobSpec) {
    val v = spec.video
    Group(stringResource(R.string.shape)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            ToolKey(R.drawable.ic_rotate_left, stringResource(R.string.rotate_left), false) { vm.update { it.copy(video = it.video.copy(rotate = (it.video.rotate + 270) % 360)) } }
            ToolKey(R.drawable.ic_rotate_right, stringResource(R.string.rotate_right), false) { vm.update { it.copy(video = it.video.copy(rotate = (it.video.rotate + 90) % 360)) } }
            ToolKey(R.drawable.ic_flip, stringResource(R.string.flip_h), v.flipH) { vm.update { it.copy(video = it.video.copy(flipH = !it.video.flipH)) } }
            ToolKey(R.drawable.ic_flip, stringResource(R.string.flip_v), v.flipV, turned = true) { vm.update { it.copy(video = it.video.copy(flipV = !it.video.flipV)) } }
        }
        RowDivider()
        val original = stringResource(R.string.original)
        ChipsRow(stringResource(R.string.aspect_ratio), RATIOS.map { Choice(it, if (it.first == 0) original else "${it.first}:${it.second}") }, v.aspectW to v.aspectH) { (w, h) -> vm.update { it.copy(video = it.video.copy(aspectW = w, aspectH = h)) } }
        if (v.aspectW > 0) ChipsRow(stringResource(R.string.fill_space), listOf(Choice(FitMode.PAD, stringResource(R.string.fit_bars)), Choice(FitMode.BLUR, stringResource(R.string.fit_blur)), Choice(FitMode.CROP, stringResource(R.string.fit_crop)), Choice(FitMode.STRETCH, stringResource(R.string.fit_stretch))), v.fit) { f -> vm.update { it.copy(video = it.video.copy(fit = f)) } }
    }
}

@Composable
private fun ToolKey(icon: Int, label: String, on: Boolean, turned: Boolean = false, onClick: () -> Unit) = androidx.compose.material3.FilledTonalIconToggleButton(on, { onClick() }, Modifier.size(52.dp)) {
    Glyph(icon, if (turned) Modifier.rotate(90f) else Modifier, label)
}

@Composable
private fun PictureGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val v = spec.video
    Group(stringResource(R.string.picture)) {
        SliderRow(stringResource(R.string.brightness), "${(v.brightness * 100).roundToInt()}", v.brightness, -0.4f..0.4f) { x -> vm.update { it.copy(video = it.video.copy(brightness = snap(x, 0f))) } }
        SliderRow(stringResource(R.string.contrast), "${((v.contrast - 1) * 100).roundToInt()}", v.contrast, 0.5f..1.6f) { x -> vm.update { it.copy(video = it.video.copy(contrast = snap(x, 1f))) } }
        SliderRow(stringResource(R.string.saturation), "${((v.saturation - 1) * 100).roundToInt()}", v.saturation, 0f..2f) { x -> vm.update { it.copy(video = it.video.copy(saturation = snap(x, 1f))) } }
        RowDivider()
        SwitchRow(stringResource(R.string.reduce_noise), v.denoise, stringResource(R.string.reduce_noise_hint)) { on -> vm.update { it.copy(video = it.video.copy(denoise = on)) } }
        SwitchRow(stringResource(R.string.sharpen), v.sharpen) { on -> vm.update { it.copy(video = it.video.copy(sharpen = on)) } }
        SwitchRow(stringResource(R.string.deinterlace), v.deinterlace, stringResource(if (s.info?.video?.interlaced == true) R.string.deinterlace_needed else R.string.deinterlace_hint)) { on -> vm.update { it.copy(video = it.video.copy(deinterlace = on)) } }
        RowDivider()
        SliderRow(stringResource(R.string.fade_in), seconds(v.fadeInMs), v.fadeInMs / 1000f, 0f..5f, steps = 9) { x -> vm.update { it.copy(video = it.video.copy(fadeInMs = (x * 1000).roundToInt()), audio = it.audio.copy(fadeInMs = (x * 1000).roundToInt())) } }
        SliderRow(stringResource(R.string.fade_out), seconds(v.fadeOutMs), v.fadeOutMs / 1000f, 0f..5f, steps = 9) { x -> vm.update { it.copy(video = it.video.copy(fadeOutMs = (x * 1000).roundToInt()), audio = it.audio.copy(fadeOutMs = (x * 1000).roundToInt())) } }
    }
}

private fun snap(x: Float, to: Float) = if (kotlin.math.abs(x - to) < 0.02f) to else x
@Composable
private fun seconds(ms: Int) = localized("%.1f s", ms / 1000f)

// endregion

// region ---- audio ----

@Composable
private fun AudioGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val a = spec.audio
    val c = spec.container
    val src = s.info?.audio
    val audioOut = c.kind == Kind.AUDIO
    val canCopy = src != null && src.codec in c.copyAudio && !spec.tool.multiInput
    val current = a.codec ?: if (canCopy && !audioOut) ACodec.COPY else c.audio.first()
    val shown = if (current == ACodec.COPY && !canCopy) c.audio.first() else current
    Group(stringResource(R.string.audio)) {
        ChoiceRow(stringResource(R.string.audio_codec), (if (canCopy) listOf(Choice(ACodec.COPY, stringResource(R.string.keep_as_is), audioHint(ACodec.COPY), stringResource(R.string.fastest))) else emptyList()) +
            c.audio.mapIndexed { i, x -> Choice(x, x.label, audioHint(x), if (i == 0) stringResource(R.string.recommended) else null) } + (if (audioOut) emptyList() else listOf(Choice(ACodec.NONE, stringResource(R.string.no_audio), audioHint(ACodec.NONE)))), shown) { x -> vm.update { it.copy(audio = it.audio.copy(codec = x)) } }
        if (shown == ACodec.NONE || shown == ACodec.COPY) return@Group
        if (!shown.lossless) {
            if (shown.vbr != null || shown == ACodec.OPUS) { RowDivider(); ChipsRow(stringResource(R.string.bitrate_mode), listOf(Choice(false, stringResource(R.string.cbr)), Choice(true, stringResource(R.string.vbr))), a.vbr, stringResource(R.string.bitrate_mode_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(vbr = on)) } } }
            RowDivider()
            if (a.vbr && shown.vbr != null) SliderRow(stringResource(R.string.quality), "${a.vbrQuality}", a.vbrQuality.toFloat(), 0f..100f, ends = stringResource(R.string.smaller_file) to stringResource(R.string.better_sound)) { q -> vm.update { it.copy(audio = it.audio.copy(vbrQuality = q.roundToInt())) } }
            else ChoiceRow(stringResource(R.string.audio_bitrate), listOf(Choice(0, stringResource(R.string.automatic))) + shown.bitrates.reversed().map { Choice(it, "$it kbps") }, a.bitrateKbps.takeIf { it in shown.bitrates } ?: 0) { b -> vm.update { it.copy(audio = it.audio.copy(bitrateKbps = b, codec = it.audio.codec ?: shown)) } }
        }
        RowDivider()
        ChoiceRow(stringResource(R.string.sample_rate), listOf(Choice(0, if (src != null) "${stringResource(R.string.original)}  ·  ${src.sampleRate} Hz" else stringResource(R.string.original))) + shown.sampleRates.map { Choice(it, "$it Hz") }, a.sampleRate.takeIf { it in shown.sampleRates } ?: 0) { r -> vm.update { it.copy(audio = it.audio.copy(sampleRate = r, codec = it.audio.codec ?: shown)) } }
        RowDivider()
        ChoiceRow(stringResource(R.string.channels), listOf(Choice(0, stringResource(R.string.original)), Choice(1, stringResource(R.string.mono)), Choice(2, stringResource(R.string.stereo)), Choice(6, stringResource(R.string.surround51)), Choice(8, stringResource(R.string.surround71))).filter { it.value <= shown.maxChannels }, a.channels.takeIf { it <= shown.maxChannels } ?: 0) { n -> vm.update { it.copy(audio = it.audio.copy(channels = n, codec = it.audio.codec ?: shown)) } }
        if (!audioOut) { RowDivider(); VolumeRow(vm, spec) }
    }
}

@Composable
private fun VolumeRow(vm: EditorViewModel, spec: JobSpec) = SliderRow(stringResource(R.string.volume), "${spec.audio.volume}%", spec.audio.volume.toFloat(), 0f..300f, hint = if (spec.audio.volume > 100) stringResource(R.string.volume_boost) else null) { x -> vm.update { it.copy(audio = it.audio.copy(volume = (x / 5).roundToInt() * 5)) } }

@Composable
private fun SoundGroup(vm: EditorViewModel, spec: JobSpec) {
    val a = spec.audio
    Group(stringResource(R.string.sound)) {
        VolumeRow(vm, spec)
        if (spec.tool != Tool.CLEAN_AUDIO) {
            SwitchRow(stringResource(R.string.even_loudness), a.normalize, stringResource(R.string.even_loudness_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(normalize = on)) } }
            SwitchRow(stringResource(R.string.reduce_noise), a.denoise > 0, stringResource(R.string.audio_noise_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(denoise = if (on) 2 else 0)) } }
        }
        SliderRow(stringResource(R.string.speed), localized("%.2f×", spec.video.playbackSpeed), spec.video.playbackSpeed, 0.5f..3f) { x -> vm.update { it.copy(video = it.video.copy(playbackSpeed = snap((x * 20).roundToInt() / 20f, 1f))) } }
        SliderRow(stringResource(R.string.fade_in), seconds(a.fadeInMs), a.fadeInMs / 1000f, 0f..10f, steps = 19) { x -> vm.update { it.copy(audio = it.audio.copy(fadeInMs = (x * 1000).roundToInt())) } }
        SliderRow(stringResource(R.string.fade_out), seconds(a.fadeOutMs), a.fadeOutMs / 1000f, 0f..10f, steps = 19) { x -> vm.update { it.copy(audio = it.audio.copy(fadeOutMs = (x * 1000).roundToInt())) } }
    }
}

@Composable
private fun CleanOptions(vm: EditorViewModel, spec: JobSpec) {
    val a = spec.audio
    Group(stringResource(R.string.clean_up)) {
        ChipsRow(stringResource(R.string.reduce_noise), listOf(Choice(0, stringResource(R.string.off)), Choice(1, stringResource(R.string.light)), Choice(2, stringResource(R.string.medium)), Choice(3, stringResource(R.string.strong))), a.denoise, stringResource(R.string.audio_noise_hint)) { n -> vm.update { it.copy(audio = it.audio.copy(denoise = n)) } }
        RowDivider()
        SwitchRow(stringResource(R.string.even_loudness), a.normalize, stringResource(R.string.even_loudness_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(normalize = on)) } }
        RowDivider()
        SwitchRow(stringResource(R.string.trim_silence), a.trimSilence, stringResource(R.string.trim_silence_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(trimSilence = on)) } }
    }
}

// endregion

// region ---- tracks, metadata, output ----

@Composable
private fun rememberFilePicker(types: Array<String>, onPick: (InputRef) -> Unit): () -> Unit {
    val g = LocalGraph.current; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val cb by rememberUpdatedState(onPick)
    val l = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch { runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }; cb(g.library.describe(u)) }
    }
    return { l.launch(types) }
}

private fun lang(code: String) = if (code.isBlank()) "" else Locale.forLanguageTag(runCatching { Locale.getAvailableLocales().firstOrNull { it.isO3Language == code }?.language }.getOrNull() ?: code).displayLanguage

@Composable
private fun TrackGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val i = s.info ?: return
    val addAudio = rememberFilePicker(arrayOf("audio/*", "video/*")) { f -> vm.update { it.copy(tracks = it.tracks.copy(externalAudio = it.tracks.externalAudio + ExternalTrack(f.uri, f.name))) } }
    val addSub = rememberFilePicker(arrayOf("*/*")) { f -> vm.update { it.copy(tracks = it.tracks.copy(externalSubtitles = it.tracks.externalSubtitles + ExternalTrack(f.uri, f.name))) } }
    val picked = spec.tracks.audio ?: listOfNotNull(i.audio?.index)
    Group(stringResource(R.string.audio_tracks)) {
        val langs = spec.tracks.languages
        fun setTags(index: Int, title: String, code: String) = vm.update { it.copy(tracks = it.tracks.copy(titles = it.tracks.titles + (index to title), languages = it.tracks.languages + (index to code))) }
        i.audios.forEachIndexed { n, a ->
            val code = langs[a.index] ?: a.language
            val title = spec.tracks.titles[a.index] ?: a.title
            TrackRow(listOfNotNull(title.ifEmpty { null } ?: stringResource(R.string.track_n, n + 1), lang(code).ifEmpty { null }).joinToString("  ·  "), "${a.codec.uppercase()}  ·  ${a.sampleRate} Hz  ·  ${a.channels} ch", a.index in picked, tags = title to code, onTags = { t, l -> setTags(a.index, t, l) }) { on ->
                vm.update { it.copy(tracks = it.tracks.copy(audio = (if (on) if (spec.container.multiAudio) picked + a.index else listOf(a.index) else picked - a.index).sorted())) }
            }
        }
        spec.tracks.externalAudio.forEachIndexed { n, t -> ExternalRow(t, { x -> vm.update { it.copy(tracks = it.tracks.copy(externalAudio = it.tracks.externalAudio.mapIndexed { k, o -> if (k == n) x else o })) } }) { vm.update { it.copy(tracks = it.tracks.copy(externalAudio = it.tracks.externalAudio.filterIndexed { k, _ -> k != n })) } } }
        if (spec.tracks.externalAudio.isNotEmpty()) SwitchRow(stringResource(R.string.loop_music), spec.audio.loopExternal, stringResource(R.string.loop_music_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(loopExternal = on)) } }
        if (spec.container.multiAudio) NavRow(stringResource(R.string.add_audio_file), icon = R.drawable.ic_add, onClick = addAudio)
        else BaseRow(stringResource(R.string.one_audio_only, spec.container.label), enabled = false)
    }
    Group(stringResource(R.string.subtitles)) {
        if (spec.container.subs == SubMode.NONE) { BaseRow(stringResource(R.string.no_subs_in_format, spec.container.label), enabled = false); return@Group }
        i.subtitles.forEachIndexed { n, t ->
            val usable = spec.container.holds(t)
            val code = spec.tracks.languages[t.index] ?: t.language
            val title = spec.tracks.titles[t.index] ?: t.title
            TrackRow(listOfNotNull(title.ifEmpty { null } ?: stringResource(R.string.track_n, n + 1), lang(code).ifEmpty { null }).joinToString("  ·  "), if (usable) t.codec.uppercase() else if (t.bitmapSubtitle) stringResource(R.string.subs_need_mkv) else stringResource(R.string.no_text_subs, spec.container.label), usable && t.index in spec.tracks.subtitles, usable, title to code,
                { x, l -> vm.update { it.copy(tracks = it.tracks.copy(titles = it.tracks.titles + (t.index to x), languages = it.tracks.languages + (t.index to l))) } }) { on -> vm.update { it.copy(tracks = it.tracks.copy(subtitles = (if (on) it.tracks.subtitles + t.index else it.tracks.subtitles - t.index).sorted())) } }
        }
        spec.tracks.externalSubtitles.forEachIndexed { n, t -> ExternalRow(t, { x -> vm.update { it.copy(tracks = it.tracks.copy(externalSubtitles = it.tracks.externalSubtitles.mapIndexed { k, o -> if (k == n) x else o })) } }) { vm.update { it.copy(tracks = it.tracks.copy(externalSubtitles = it.tracks.externalSubtitles.filterIndexed { k, _ -> k != n })) } } }
        if (spec.container.textSubs) NavRow(stringResource(R.string.add_subtitle_file), hint = "SRT, ASS, VTT", icon = R.drawable.ic_add, onClick = addSub)
        else if (i.subtitles.isEmpty() || spec.tracks.externalSubtitles.isNotEmpty()) BaseRow(stringResource(R.string.no_text_subs, spec.container.label), enabled = false)
    }
}

/** Several files rarely have the same tracks, so for them it is all or the usual. */
@Composable
private fun ManyTracksGroup(vm: EditorViewModel, spec: JobSpec) = Group(stringResource(R.string.tracks)) {
    val t = spec.tracks
    if (spec.container.multiAudio) SwitchRow(stringResource(R.string.all_audio), t.allAudio, stringResource(R.string.all_audio_hint)) { on -> vm.update { it.copy(tracks = it.tracks.copy(allAudio = on)) } }
    if (spec.container.subs != SubMode.NONE) SwitchRow(stringResource(R.string.all_subtitles), t.allSubtitles, stringResource(R.string.all_subtitles_hint, spec.container.label)) { on -> vm.update { it.copy(tracks = it.tracks.copy(allSubtitles = on)) } }
}

@Composable
private fun AudioTrackPick(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val i = s.info ?: return
    Group(stringResource(R.string.audio_tracks)) {
        ChoiceRow(stringResource(R.string.audio_track), i.audios.mapIndexed { n, a -> Choice(a.index, listOfNotNull(a.title.ifEmpty { null } ?: stringResource(R.string.track_n, n + 1), lang(a.language).ifEmpty { null }).joinToString("  ·  "), "${a.codec.uppercase()}  ·  ${a.channels} ch") }, spec.tracks.audio?.firstOrNull() ?: i.audio?.index ?: 0) { x -> vm.update { it.copy(tracks = it.tracks.copy(audio = listOf(x))) } }
    }
}

@Composable
private fun TrackRow(title: String, hint: String, on: Boolean, enabled: Boolean = true, tags: Pair<String, String>? = null, onTags: (String, String) -> Unit = { _, _ -> }, onChange: (Boolean) -> Unit) {
    var edit by rememberSaveable { mutableStateOf(false) }
    BaseRow(title, Modifier.toggleable(on, enabled, Role.Checkbox, onValueChange = onChange), hint, enabled = enabled) {
        if (on && tags != null) GlyphButton(R.drawable.ic_edit, stringResource(R.string.track_tags)) { edit = true }
        Checkbox(on, null, enabled = enabled)
    }
    if (edit && tags != null) TagsDialog(tags.first, tags.second, { edit = false }, onTags)
}

/** Name and language of one track. */
@Composable
private fun TagsDialog(title: String, language: String, onClose: () -> Unit, onSet: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(title) }
    var code by rememberSaveable { mutableStateOf(language) }
    val ok = code.isBlank() || code.trim().matches(Regex("[A-Za-z]{2,3}"))
    androidx.compose.material3.AlertDialog(onClose, title = { Text(stringResource(R.string.track_tags), style = MaterialTheme.typography.titleLarge) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.tag_title)) }, singleLine = true, shape = MaterialTheme.shapes.small)
            androidx.compose.material3.OutlinedTextField(code, { code = it }, label = { Text(stringResource(R.string.language)) }, supportingText = { Text(stringResource(R.string.language_code)) }, singleLine = true, isError = !ok, shape = MaterialTheme.shapes.small)
        }
    }, confirmButton = { TextButton({ onSet(name.trim(), code.trim().lowercase()); onClose() }, enabled = ok) { Text(stringResource(R.string.set)) } }, dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun ExternalRow(t: ExternalTrack, onEdit: (ExternalTrack) -> Unit, onRemove: () -> Unit) {
    var edit by rememberSaveable { mutableStateOf(false) }
    BaseRow(t.title.ifBlank { t.name }, hint = if (t.language.isBlank()) stringResource(R.string.no_language) else lang(t.language)) {
        GlyphButton(R.drawable.ic_edit, stringResource(R.string.track_tags)) { edit = true }
        GlyphButton(R.drawable.ic_close, stringResource(R.string.remove), onClick = onRemove)
    }
    if (edit) TagsDialog(t.title, t.language, { edit = false }) { title, code -> onEdit(t.copy(title = title, language = code)) }
}

@Composable
private fun MetaGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val m = spec.meta
    Group(stringResource(R.string.file_details)) {
        SwitchRow(stringResource(R.string.keep_metadata), m.keep, stringResource(R.string.keep_metadata_hint)) { on -> vm.update { it.copy(meta = it.meta.copy(keep = on)) } }
        if (m.keep && !spec.tool.multiInput) { RowDivider(); SwitchRow(stringResource(R.string.remove_location), m.removeLocation, stringResource(R.string.remove_location_hint)) { on -> vm.update { it.copy(meta = it.meta.copy(removeLocation = on)) } } }
        RowDivider()
        TagFields(vm, s, spec, listOfNotNull("title".takeIf { !s.isBatch }, "artist", "album", "genre"))
    }
}

private val TAGS = listOf("title" to R.string.tag_title, "artist" to R.string.tag_artist, "album" to R.string.tag_album, "album_artist" to R.string.tag_album_artist, "genre" to R.string.tag_genre, "date" to R.string.tag_year, "track" to R.string.tag_track, "composer" to R.string.tag_composer, "comment" to R.string.tag_comment, "copyright" to R.string.tag_copyright)

@Composable
private fun TagFields(vm: EditorViewModel, s: EditorState, spec: JobSpec, keys: List<String>) = TAGS.filter { it.first in keys }.forEach { (k, label) ->
    // Several files differ, so an empty field leaves each as it is.
    val now = spec.meta.edits[k] ?: if (s.isBatch) "" else s.info?.tags?.entries?.firstOrNull { it.key.equals(k, true) }?.value.orEmpty()
    FieldRow(stringResource(label), now) { x -> vm.update { it.copy(meta = it.meta.copy(edits = if (s.isBatch && x.isEmpty()) it.meta.edits - k else it.meta.edits + (k to x))) } }
}

@Composable
private fun TagOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    Group(stringResource(R.string.file_details)) { TagFields(vm, s, spec, TAGS.map { it.first }) }
    if (spec.container in setOf(Container.MP3, Container.M4A, Container.M4B, Container.FLAC, Container.MP4, Container.M4V, Container.MOV)) {
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) vm.update { it.copy(meta = it.meta.copy(coverUri = u.toString())) } }
        Group(stringResource(R.string.cover)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Thumb(spec.meta.coverUri?.let { InputRef(it, "cover") } ?: spec.inputs[0], Modifier.size(72.dp).clip(MaterialTheme.shapes.small), 72.dp)
                FilledTonalButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(stringResource(R.string.choose_picture)) }
            }
        }
    }
    Group { SwitchRow(stringResource(R.string.remove_all_tags), !spec.meta.keep, stringResource(R.string.remove_all_tags_hint)) { on -> vm.update { it.copy(meta = it.meta.copy(keep = !on)) } } }
}

@Composable
private fun OutputGroup(vm: EditorViewModel, s: EditorState, spec: JobSpec) = Group(stringResource(R.string.output)) {
    FieldRow(stringResource(if (s.isBatch) R.string.name_prefix else R.string.file_name), spec.outputName, placeholder = if (s.isBatch) stringResource(R.string.name_auto) else spec.inputs.firstOrNull()?.baseName.orEmpty()) { x -> vm.update { it.copy(outputName = x) } }
    if (spec.tool == Tool.COMPRESS) SwitchRow(stringResource(R.string.keep_if_larger), spec.keepIfLarger, stringResource(R.string.keep_if_larger_hint)) { on -> vm.update { it.copy(keepIfLarger = on) } }
}

// endregion

// region ---- trimming ----

@Composable
fun TrimStage(vm: EditorViewModel, s: EditorState, spec: JobSpec, ref: InputRef, preview: PreviewState, part: Int, onPart: (Int) -> Unit) {
    val d = s.durationMs.takeIf { it > 0 } ?: preview.duration
    val segs = spec.trim.segments
    if (d <= 0 || segs.isEmpty()) return
    val i = part.coerceIn(0, segs.lastIndex)
    val seg = segs[i]
    fun set(n: Segment) = vm.update { x -> x.copy(trim = x.trim.copy(segments = x.trim.segments.mapIndexed { k, o -> if (k == i) n else o })) }
    Timeline(ref, d, segs, i, spec.trim.remove, preview, onPart, ::set)
    val frame = s.info?.video?.fps?.takeIf { it > 0 && ref.kind == Kind.VIDEO }?.let { (1000 / it).roundToInt().toLong() } ?: 50L
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TimeField(stringResource(R.string.start), seg.startMs, seg.endMs - 40, frame, Modifier.weight(1f)) { t -> set(seg.copy(startMs = t)); preview.seek(t) }
        TimeField(stringResource(R.string.end), seg.endMs, d, frame, Modifier.weight(1f)) { t -> if (t > seg.startMs) { set(seg.copy(endMs = t)); preview.seek(t) } }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val kept = runCatching { Planner.keepSegments(spec.trim, d).sumOf { it.lengthMs } }.getOrDefault(0)
        Text(stringResource(R.string.result_length, formatDuration(kept)), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton({ set(seg.copy(startMs = preview.position.coerceAtMost(seg.endMs - 100))) }) { Text(stringResource(R.string.start_here)) }
        TextButton({ set(seg.copy(endMs = preview.position.coerceAtLeast(seg.startMs + 100))) }) { Text(stringResource(R.string.end_here)) }
    }
    if (spec.tool != Tool.GIF) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({
            // Put the new part into the largest free gap, so it never lands on top of another one.
            val taken = segs.sortedBy { it.startMs }
            val gaps = (listOf(Segment(0, 0)) + taken + Segment(d, d)).zipWithNext { a, b -> Segment(a.endMs, b.startMs) }.filter { it.lengthMs > 400 }
            val g = gaps.maxByOrNull { it.lengthMs }
            val n = if (g != null) Segment(g.startMs + g.lengthMs / 4, g.endMs - g.lengthMs / 4) else null
            vm.update { x -> if (n != null) x.copy(trim = x.trim.copy(segments = x.trim.segments + n)) else { val h = seg.startMs + seg.lengthMs / 2; x.copy(trim = x.trim.copy(segments = x.trim.segments.flatMapIndexed { k, o -> if (k == i) listOf(o.copy(endMs = h - seg.lengthMs / 10), o.copy(startMs = h + seg.lengthMs / 10)) else listOf(o) })) } }
            onPart(segs.size)
        }) { Glyph(R.drawable.ic_add, size = 18.dp); Text(stringResource(R.string.add_part), Modifier.padding(start = 8.dp)) }
        if (segs.size > 1) TextButton({ vm.update { x -> x.copy(trim = x.trim.copy(segments = x.trim.segments.filterIndexed { k, _ -> k != i })) }; onPart(0) }) { Text(stringResource(R.string.remove_part)) }
    }
}

@Composable
private fun TrimOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val t = spec.trim
    Group(stringResource(R.string.cutting)) {
        ChipsRow(stringResource(R.string.selected_parts), listOf(Choice(false, stringResource(R.string.keep_parts)), Choice(true, stringResource(R.string.remove_parts))), t.remove) { r -> vm.update { it.copy(trim = it.trim.copy(remove = r)) } }
        RowDivider()
        SwitchRow(stringResource(R.string.lossless_cut), t.lossless, stringResource(R.string.lossless_cut_hint)) { on -> vm.update { it.copy(trim = it.trim.copy(lossless = on)) } }
        if (t.segments.size > 1 || t.remove) { RowDivider(); SwitchRow(stringResource(R.string.separate_files), t.separateFiles, stringResource(R.string.separate_files_hint)) { on -> vm.update { it.copy(trim = it.trim.copy(separateFiles = on)) } } }
    }
}

// endregion

// region ---- the other tools ----

@Composable
fun MergeList(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    // Long lists stay light because every row has one fixed height, which also makes reordering simple maths.
    val rowDp = 72.dp
    val rowPx = with(LocalDensity.current) { rowDp.toPx() }
    var dragging by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    val inputs by rememberUpdatedState(spec.inputs)
    var open by rememberSaveable { mutableIntStateOf(-1) }
    Group {
        spec.inputs.forEachIndexed { i, f ->
            val info = s.infos[f.uri]
            val moving = dragging == i
            Row(Modifier.zIndex(if (moving) 1f else 0f).offset { IntOffset(0, if (moving) offset.roundToInt() else 0) }.background(if (moving) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow).fillMaxWidth().height(rowDp).padding(start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(48.dp).pointerInput(spec.inputs.size, i) {
                    detectDragGestures(onDragStart = { dragging = i; offset = 0f }, onDragEnd = { dragging = -1; offset = 0f }, onDragCancel = { dragging = -1; offset = 0f }) { ch, d ->
                        ch.consume(); offset += d.y
                        val at = dragging
                        val to = (at + (offset / rowPx).roundToInt()).coerceIn(0, inputs.lastIndex)
                        if (at >= 0 && to != at) { vm.update { x -> x.copy(inputs = x.inputs.toMutableList().apply { add(to, removeAt(at)) }) }; offset -= (to - at) * rowPx; dragging = to }
                    }
                }, Alignment.Center) { Glyph(R.drawable.ic_drag_indicator, label = stringResource(R.string.drag_to_reorder), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                Row(Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.small).clickable(info != null, stringResource(R.string.edit_clip), Role.Button) { open = i }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Thumb(f, Modifier.size(52.dp).clip(MaterialTheme.shapes.small), 52.dp)
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val whole = info?.durationMs ?: f.durationMs
                        val length = f.part(whole).lengthMs
                        Text(if (f.uri in s.unreadable) stringResource(R.string.cannot_open) else listOfNotNull(if (length < whole) stringResource(R.string.part_of, formatDuration(length), formatDuration(whole)) else formatDuration(whole), if (f.muted) stringResource(R.string.muted) else null, info?.video?.let { formatSize(it.displayWidth, it.displayHeight) }).joinToString("  ·  "), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = if (f.uri in s.unreadable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                GlyphButton(R.drawable.ic_close, stringResource(R.string.remove)) { vm.update { x -> x.copy(inputs = x.inputs.filterIndexed { k, _ -> k != i }) } }
            }
        }
    }
    val clip = spec.inputs.getOrNull(open)
    val info = clip?.let { s.infos[it.uri] }
    if (clip != null && info != null) ClipSheet(clip, info, spec.tool == Tool.MERGE_VIDEO, { open = -1 }) { f -> vm.update { x -> x.copy(inputs = x.inputs.mapIndexed { k, o -> if (k == open) f(o) else o }) } }
}

/** One file of a join: what part of it to use, and whether it keeps its sound. */
@Composable
private fun ClipSheet(f: InputRef, info: MediaInfo, video: Boolean, onClose: () -> Unit, change: ((InputRef) -> InputRef) -> Unit) = Sheet(f.name, onClose) {
    val d = info.durationMs
    val preview = rememberPreview(f, d)
    val part = f.part(d)
    // The whole file is stored as zeros, so that files can still be joined without encoding.
    fun set(p: Segment) = change { it.copy(fromMs = p.startMs, untilMs = if (p.endMs >= d) 0 else p.endMs) }
    LaunchedEffect(preview, part) { preview.range = part.startMs..part.endMs }
    LaunchedEffect(preview, f.muted) { preview.setVolume(if (f.muted) 0 else 100) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val v = info.video
        if (f.kind == Kind.VIDEO && v != null) MediaPreview(preview, f, aspect = v.displayWidth.toFloat() / v.displayHeight.coerceAtLeast(1), controls = false, share = 0.28f)
        Timeline(f, d, listOf(part), 0, false, preview, {}, ::set)
        val frame = v?.fps?.takeIf { it > 0 && f.kind == Kind.VIDEO }?.let { (1000 / it).roundToInt().toLong() } ?: 50L
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeField(stringResource(R.string.start), part.startMs, part.endMs - 100, frame, Modifier.weight(1f)) { t -> set(part.copy(startMs = t)); preview.seek(t) }
            TimeField(stringResource(R.string.end), part.endMs, d, frame, Modifier.weight(1f)) { t -> if (t >= part.startMs + 100) { set(part.copy(endMs = t)); preview.seek(t) } }
        }
    }
    if (video && info.audio != null) SwitchRow(stringResource(R.string.mute_clip), f.muted) { on -> change { it.copy(muted = on) } }
    if (f.changed) TextButton({ change { it.copy(fromMs = 0, untilMs = 0, muted = false) } }, Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.use_whole_clip)) }
}

@Composable
private fun MergeOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val m = spec.merge
    val video = spec.tool == Tool.MERGE_VIDEO
    val sources = spec.inputs.mapNotNull { r -> s.infos[r.uri]?.let { Source(r, it) } }
    val same = remember(sources, spec.container) { sources.size > 1 && sources.size == spec.inputs.size && if (video) runCatching { Planner(spec, sources, DeviceCaps.caps, java.io.File("/")).canMergeLossless() }.getOrDefault(false) else sources.map { Triple(it.info.audio?.codec, it.info.audio?.sampleRate, it.info.audio?.channels) }.distinct().size == 1 && sources[0].info.audio?.codec in spec.container.copyAudio && spec.inputs.none { it.changed } }
    // Matching files start with the instant, lossless join; after that the choice is the user's.
    var offered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(same) {
        if (!same && m.lossless) vm.update { it.copy(merge = it.merge.copy(lossless = false)) }
        else if (same && !offered) { offered = true; vm.update { it.copy(merge = it.merge.copy(lossless = it.merge.crossfadeMs == 0 && it.merge.mode == MergeMode.SEQUENCE)) } }
    }
    Group(stringResource(R.string.joining)) {
        if (video) ChipsRow(stringResource(R.string.arrange), listOf(Choice(MergeMode.SEQUENCE, stringResource(R.string.merge_sequence)), Choice(MergeMode.SIDE_BY_SIDE, stringResource(R.string.merge_side)), Choice(MergeMode.TOP_BOTTOM, stringResource(R.string.merge_stack)), Choice(MergeMode.GRID, stringResource(R.string.merge_grid))), m.mode) { x -> vm.update { it.copy(merge = it.merge.copy(mode = x)) } }
        if (video && m.mode != MergeMode.SEQUENCE) { RowDivider(); SwitchRow(stringResource(R.string.take_turns), m.takeTurns, stringResource(R.string.take_turns_hint)) { on -> vm.update { it.copy(merge = it.merge.copy(takeTurns = on)) } } }
        if (m.mode == MergeMode.SEQUENCE) {
            if (video) RowDivider()
            SwitchRow(stringResource(R.string.lossless_join), m.lossless && same, stringResource(if (same) R.string.lossless_join_hint else R.string.lossless_join_no), enabled = same) { on -> vm.update { it.copy(merge = it.merge.copy(lossless = on, crossfadeMs = if (on) 0 else it.merge.crossfadeMs)) } }
            if (!m.lossless) { RowDivider(); SliderRow(stringResource(R.string.crossfade), if (m.crossfadeMs == 0) stringResource(R.string.off) else seconds(m.crossfadeMs), m.crossfadeMs / 1000f, 0f..3f, steps = 11) { x -> vm.update { it.copy(merge = it.merge.copy(crossfadeMs = (x * 1000).roundToInt())) } } }
        }
        if (video && !m.lossless) { RowDivider(); ChipsRow(stringResource(R.string.different_shapes), listOf(Choice(FitMode.PAD, stringResource(R.string.fit_bars)), Choice(FitMode.CROP, stringResource(R.string.fit_crop))), spec.video.fit.takeIf { it == FitMode.CROP } ?: FitMode.PAD) { x -> vm.update { it.copy(video = it.video.copy(fit = x)) } } }
    }
}

@Composable
private fun CropOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec, ratio: Float, onRatio: (Float) -> Unit) {
    val v = s.info?.video ?: return
    val pic = v.displayWidth.toFloat() / v.displayHeight.coerceAtLeast(1)
    val free = stringResource(R.string.free)
    Group(stringResource(R.string.crop_to)) {
        ChipsRow(null, listOf(Choice(0f, free), Choice(pic, stringResource(R.string.original))) + listOf(1 to 1, 9 to 16, 16 to 9, 4 to 5, 4 to 3, 3 to 4, 21 to 9).map { Choice(it.first.toFloat() / it.second, "${it.first}:${it.second}") }, ratio) { r -> onRatio(r); vm.update { it.copy(video = it.video.copy(crop = centredCrop(r, pic))) } }
        if (s.outWidth > 0) BaseRow(stringResource(R.string.result_size)) { Text(formatSize(s.outWidth, s.outHeight), style = MaterialTheme.typography.titleSmall) }
    }
}

@Composable
private fun SpeedOptions(vm: EditorViewModel, spec: JobSpec) {
    val v = spec.video
    Group(stringResource(R.string.speed)) {
        ChipsRow(null, listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 4f, 8f).map { Choice(it, "${formatFps(it.toDouble())}×") }, v.playbackSpeed) { x -> vm.update { it.copy(video = it.video.copy(playbackSpeed = x)) } }
        SliderRow(stringResource(R.string.exact_speed), localized("%.2f×", v.playbackSpeed), kotlin.math.log2(v.playbackSpeed), -2f..4f) { x -> vm.update { it.copy(video = it.video.copy(playbackSpeed = snap((Math.pow(2.0, x.toDouble()) * 20).roundToInt() / 20f, 1f))) } }
        RowDivider()
        SwitchRow(stringResource(R.string.keep_pitch), spec.audio.keepPitch, stringResource(R.string.keep_pitch_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(keepPitch = on)) } }
        if (v.playbackSpeed < 1f) { RowDivider(); SwitchRow(stringResource(R.string.smooth_slow), v.smoothSlowMotion, stringResource(R.string.smooth_slow_hint)) { on -> vm.update { it.copy(video = it.video.copy(smoothSlowMotion = on, fps = if (on) 30.0 else 0.0)) } } }
        RowDivider()
        SwitchRow(stringResource(R.string.reverse), v.reverse, stringResource(R.string.reverse_hint)) { on -> vm.update { it.copy(video = it.video.copy(reverse = on)) } }
    }
}

@Composable
private fun SplitOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val x = spec.split
    var custom by rememberSaveable { mutableStateOf(false) }
    val every = listOf(15L, 30L, 60L, 90L, 180L, 600L)
    Group(stringResource(R.string.split_into)) {
        ChipsRow(stringResource(R.string.length_each), every.map { Choice(it, if (it < 120) "$it s" else "${it / 60} min") } + Choice(-1L, if (x.parts == 0 && x.everyMs / 1000 !in every) formatDuration(x.everyMs) else stringResource(R.string.custom)), if (x.parts > 0) null else (x.everyMs / 1000).takeIf { it in every } ?: -1L) { t -> if (t < 0) custom = true else vm.update { it.copy(split = it.split.copy(everyMs = t * 1000, parts = 0)) } }
        ChipsRow(stringResource(R.string.equal_parts), (2..6).map { Choice(it, "$it") } + Choice(10, "10"), x.parts.takeIf { it > 0 }) { p -> vm.update { it.copy(split = it.split.copy(parts = p)) } }
        if (s.durationMs > 0 && !s.isBatch) { RowDivider(); BaseRow(stringResource(R.string.number_of_files)) { Text("${if (x.parts > 0) x.parts else ((s.durationMs + x.everyMs - 1) / x.everyMs).toInt()}", style = MaterialTheme.typography.titleSmall) } }
        RowDivider()
        SwitchRow(stringResource(R.string.lossless_cut), spec.trim.lossless, stringResource(R.string.lossless_cut_hint)) { on -> vm.update { it.copy(trim = it.trim.copy(lossless = on)) } }
    }
    if (custom) PromptDialog(stringResource(R.string.length_each), "${x.everyMs / 1000}", stringResource(R.string.seconds), stringResource(R.string.set), { custom = false }, { (it.toIntOrNull() ?: 0) > 0 }, true) { t -> vm.update { it.copy(split = it.split.copy(everyMs = t.toLong() * 1000, parts = 0)) } }
}

@Composable
private fun GifOptions(vm: EditorViewModel, spec: JobSpec) {
    val g = spec.gif
    Group(stringResource(R.string.save_as)) { ChipsRow(null, listOf(Choice(Container.GIF, "GIF"), Choice(Container.WEBP, "WebP")), spec.container, stringResource(R.string.webp_hint)) { c -> vm.update { it.copy(container = c) } } }
    Group(stringResource(R.string.size)) {
        ChipsRow(stringResource(R.string.width), listOf(240, 320, 480, 640, 720).map { Choice(it, "$it") }, g.width) { w -> vm.update { it.copy(gif = it.gif.copy(width = w)) } }
        ChipsRow(stringResource(R.string.frame_rate), listOf(8, 10, 12, 15, 20, 25).map { Choice(it, "$it") }, g.fps) { f -> vm.update { it.copy(gif = it.gif.copy(fps = f)) } }
        if (spec.container == Container.GIF) ChipsRow(stringResource(R.string.colours), listOf(32, 64, 128, 256).map { Choice(it, "$it") }, g.colors) { n -> vm.update { it.copy(gif = it.gif.copy(colors = n)) } }
        else SliderRow(stringResource(R.string.quality), "${spec.video.quality}", spec.video.quality.toFloat(), 10f..100f) { q -> vm.update { it.copy(video = it.video.copy(quality = q.roundToInt())) } }
        RowDivider()
        SwitchRow(stringResource(R.string.repeat_forever), g.loop) { on -> vm.update { it.copy(gif = it.gif.copy(loop = on)) } }
        SliderRow(stringResource(R.string.speed), localized("%.2f×", spec.video.playbackSpeed), spec.video.playbackSpeed, 0.5f..4f) { x -> vm.update { it.copy(video = it.video.copy(playbackSpeed = snap((x * 4).roundToInt() / 4f, 1f))) } }
    }
}

@Composable
private fun FrameOptions(vm: EditorViewModel, spec: JobSpec, preview: PreviewState?) {
    val f = spec.frames
    Group(stringResource(R.string.pictures)) {
        ChipsRow(null, listOf(Choice(false, stringResource(R.string.frames_many)), Choice(true, stringResource(R.string.frames_one))), f.single) { one -> vm.update { it.copy(frames = it.frames.copy(single = one, atMs = preview?.position ?: 0)) } }
        if (f.single) { LaunchedEffect(preview?.position) { preview?.let { p -> vm.update { it.copy(frames = it.frames.copy(atMs = p.position)) } } }; BaseRow(stringResource(R.string.frame_at), hint = stringResource(R.string.frame_at_hint)) { Text(com.riyadm.codeclyra.ui.formatTimecode(f.atMs), style = MaterialTheme.typography.titleSmall) } }
        else ChipsRow(stringResource(R.string.one_every), listOf(200L to "0.2 s", 500L to "0.5 s", 1000L to "1 s", 2000L to "2 s", 5000L to "5 s", 10_000L to "10 s", 60_000L to "1 min").map { Choice(it.first, it.second) }, f.everyMs) { e -> vm.update { it.copy(frames = it.frames.copy(everyMs = e)) } }
        ChipsRow(stringResource(R.string.save_as), listOf(Choice(false, "JPG"), Choice(true, "PNG")), f.png) { p -> vm.update { it.copy(frames = it.frames.copy(png = p)) } }
    }
}

@Composable
private fun StabilizeOptions(vm: EditorViewModel, spec: JobSpec) = Group(stringResource(R.string.strength)) {
    ChipsRow(null, listOf(Choice(10, stringResource(R.string.light)), Choice(20, stringResource(R.string.medium)), Choice(45, stringResource(R.string.strong))), spec.video.stabilize, stringResource(R.string.stabilize_hint)) { x -> vm.update { it.copy(video = it.video.copy(stabilize = x)) } }
}

@Composable
private fun SubtitleOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val burn = spec.video.burnSubtitle != -1
    val add = rememberFilePicker(arrayOf("*/*")) { f -> vm.update { x -> x.copy(tracks = x.tracks.copy(externalSubtitles = if (x.video.burnSubtitle != -1) listOf(ExternalTrack(f.uri, f.name)) else x.tracks.externalSubtitles + ExternalTrack(f.uri, f.name)), video = x.video.copy(burnSubtitle = if (x.video.burnSubtitle != -1) -2 else -1)) } }
    val subs = s.info?.subtitles.orEmpty()
    Group(stringResource(R.string.subtitles)) {
        ChipsRow(stringResource(R.string.how_shown), listOf(Choice(false, stringResource(R.string.subs_track)), Choice(true, stringResource(R.string.subs_burn))), burn, stringResource(if (burn) R.string.subs_burn_hint else R.string.subs_track_hint)) { b ->
            vm.update { x -> x.copy(video = x.video.copy(burnSubtitle = if (!b) -1 else if (x.tracks.externalSubtitles.isNotEmpty()) -2 else subs.firstOrNull { !it.bitmapSubtitle }?.index ?: -2), tracks = if (b) x.tracks.copy(externalSubtitles = x.tracks.externalSubtitles.take(1)) else x.tracks) }
        }
        RowDivider()
        if (!burn && !spec.container.textSubs) Note(stringResource(if (spec.container.subs == SubMode.NONE) R.string.no_subs_in_format else R.string.no_text_subs, spec.container.label), Modifier.padding(12.dp), warn = true, action = stringResource(R.string.use_mkv)) { vm.setContainer(Container.MKV) }
        subs.forEachIndexed { n, t ->
            val on = if (burn) spec.video.burnSubtitle == t.index else t.index in spec.tracks.subtitles
            TrackRow(listOfNotNull(t.title.ifEmpty { null } ?: stringResource(R.string.track_n, n + 1), lang(t.language).ifEmpty { null }).joinToString("  ·  "), t.codec.uppercase(), on, !(burn && t.bitmapSubtitle)) { v ->
                vm.update { x -> if (burn) x.copy(video = x.video.copy(burnSubtitle = if (v) t.index else -2)) else x.copy(tracks = x.tracks.copy(subtitles = if (v) x.tracks.subtitles + t.index else x.tracks.subtitles - t.index)) }
            }
        }
        spec.tracks.externalSubtitles.forEachIndexed { n, t -> ExternalRow(t, { e -> vm.update { it.copy(tracks = it.tracks.copy(externalSubtitles = it.tracks.externalSubtitles.mapIndexed { k, o -> if (k == n) e else o })) } }) { vm.update { it.copy(tracks = it.tracks.copy(externalSubtitles = it.tracks.externalSubtitles.filterIndexed { k, _ -> k != n })) } } }
        NavRow(stringResource(R.string.add_subtitle_file), hint = "SRT, ASS, VTT", icon = R.drawable.ic_add, onClick = add)
    }
}

@Composable
private fun WatermarkOptions(vm: EditorViewModel, spec: JobSpec) {
    val w = spec.video.watermark ?: Watermark()
    fun set(f: (Watermark) -> Watermark) = vm.update { it.copy(video = it.video.copy(watermark = f(it.video.watermark ?: Watermark()))) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) set { it.copy(imageUri = u.toString()) } }
    val open = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    Group(stringResource(R.string.watermark)) {
        ChipsRow(null, listOf(Choice(false, stringResource(R.string.text)), Choice(true, stringResource(R.string.image))), w.imageUri != null) { img -> if (img) open() else set { it.copy(imageUri = null) } }
        if (w.imageUri == null) FieldRow(stringResource(R.string.text), w.text) { t -> set { it.copy(text = t) } }
        else Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { Thumb(InputRef(w.imageUri, "logo"), Modifier.size(64.dp).clip(MaterialTheme.shapes.small), 64.dp); TextButton(open) { Text(stringResource(R.string.choose_picture)) } }
        ChipsRow(stringResource(R.string.position), listOf(Choice(Corner.TOP_LEFT, stringResource(R.string.top_left)), Choice(Corner.TOP_RIGHT, stringResource(R.string.top_right)), Choice(Corner.CENTER, stringResource(R.string.centre)), Choice(Corner.BOTTOM_LEFT, stringResource(R.string.bottom_left)), Choice(Corner.BOTTOM_RIGHT, stringResource(R.string.bottom_right))), w.corner) { c -> set { it.copy(corner = c) } }
        SliderRow(stringResource(R.string.size), "${(w.size * 100).roundToInt()}%", w.size, 0.05f..0.6f) { x -> set { it.copy(size = x) } }
        SliderRow(stringResource(R.string.opacity), "${(w.opacity * 100).roundToInt()}%", w.opacity, 0.1f..1f) { x -> set { it.copy(opacity = x) } }
    }
}

@Composable
private fun MusicOptions(vm: EditorViewModel, s: EditorState, spec: JobSpec) {
    val a = spec.audio
    val t = spec.tracks.externalAudio.firstOrNull()
    val add = rememberFilePicker(arrayOf("audio/*", "video/*")) { f -> vm.update { it.copy(tracks = it.tracks.copy(externalAudio = listOf(ExternalTrack(f.uri, f.name)), mixExternal = true), audio = it.audio.copy(originalVolume = if (it.tool == Tool.REPLACE_AUDIO && it.tracks.externalAudio.isEmpty()) 0 else it.audio.originalVolume)) } }
    Group(stringResource(R.string.music)) {
        if (t == null) NavRow(stringResource(R.string.add_audio_file), hint = stringResource(R.string.music_hint), icon = R.drawable.ic_add, onClick = add)
        else {
            BaseRow(t.name, icon = R.drawable.ic_music_note) { TextButton(add) { Text(stringResource(R.string.change)) }; GlyphButton(R.drawable.ic_close, stringResource(R.string.remove)) { vm.update { it.copy(tracks = it.tracks.copy(externalAudio = emptyList(), mixExternal = false), audio = it.audio.copy(originalVolume = 100)) } } }
            RowDivider()
            SliderRow(stringResource(R.string.original_sound), if (a.originalVolume == 0) stringResource(R.string.off) else "${a.originalVolume}%", a.originalVolume.toFloat(), 0f..200f) { x -> vm.update { it.copy(audio = it.audio.copy(originalVolume = (x / 5).roundToInt() * 5)) } }
            SliderRow(stringResource(R.string.new_sound), "${a.externalVolume}%", a.externalVolume.toFloat(), 0f..200f) { x -> vm.update { it.copy(audio = it.audio.copy(externalVolume = (x / 5).roundToInt() * 5)) } }
            SwitchRow(stringResource(R.string.loop_music), a.loopExternal, stringResource(R.string.loop_music_hint)) { on -> vm.update { it.copy(audio = it.audio.copy(loopExternal = on)) } }
        }
    }
}

@Composable
private fun CommandOptions(vm: EditorViewModel, spec: JobSpec) {
    val c = spec.command.ifEmpty { null }
    Group(stringResource(R.string.ffmpeg_command)) {
        androidx.compose.material3.OutlinedTextField(spec.command, { x -> vm.update { it.copy(command = x) } }, Modifier.fillMaxWidth().padding(16.dp), minLines = 4, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            placeholder = { Text("-i {in} -c:v libx264 -crf 23 {out}.mp4", fontFamily = FontFamily.Monospace) }, shape = MaterialTheme.shapes.small)
        Text(stringResource(R.string.command_help), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Group(stringResource(R.string.examples)) {
        listOf(R.string.example_remux to "-i {in} -c copy {out}.mkv", R.string.example_faststart to "-i {in} -c copy -movflags +faststart {out}.mp4", R.string.example_av1 to "-i {in} -c:v libsvtav1 -preset 8 -crf 34 -c:a libopus -b:a 96k {out}.mkv", R.string.example_boomerang to "-t 3 -i {in} -an -vf \"scale=-2:480,split[a][b];[b]reverse[r];[a][r]concat\" -c:v libx264 {out}.mp4").forEachIndexed { n, (t, cmd) ->
            if (n > 0) RowDivider()
            NavRow(stringResource(t), hint = cmd) { vm.update { it.copy(command = cmd) } }
        }
    }
}

/** Presets and saved profiles in one list, opened from the star and from the first row of the convert tools. */
@Composable
fun SetupSheet(vm: EditorViewModel, onClose: () -> Unit, onManage: () -> Unit) {
    val g = LocalGraph.current
    val st by g.settings.state.collectAsStateWithLifecycle()
    val s by vm.state.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf(false) }
    val kind = s.spec?.container?.kind ?: Kind.VIDEO
    val own = st.profiles.filter { it.container.kind == kind }
    Sheet(stringResource(R.string.ready_setups), onClose) {
        own.forEach { p ->
            SheetAction(R.drawable.ic_star, p.name) { vm.applyProfile(p); onClose() }
        }
        if (own.isNotEmpty()) RowDivider()
        // Compressing has its own goals; these replace the file type and codec.
        Preset.of(kind).forEach { p ->
            val name = stringResource(p.title)
            SheetAction(presetIcon(p.title), name, stringResource(p.hint)) { vm.applyPreset(p, name); onClose() }
        }
        RowDivider()
        own.firstOrNull { it.id == s.profile }?.let { p -> SheetAction(R.drawable.ic_save, stringResource(R.string.update_profile, p.name)) { vm.saveProfile(p.name, p.id); onClose() } }
        SheetAction(R.drawable.ic_add, stringResource(R.string.save_profile)) { naming = true }
        if (st.profiles.isNotEmpty()) SheetAction(R.drawable.ic_edit, stringResource(R.string.manage_profiles)) { onClose(); onManage() }
    }
    if (naming) PromptDialog(stringResource(R.string.save_profile), "", stringResource(R.string.profile_name), stringResource(R.string.save), { naming = false }) { vm.saveProfile(it); onClose() }
}

private fun presetIcon(title: Int) = when (title) {
    R.string.preset_chat -> R.drawable.ic_share
    R.string.preset_mail -> R.drawable.ic_mail
    R.string.preset_story -> R.drawable.ic_aspect_ratio
    R.string.preset_tv, R.string.preset_old_tv -> R.drawable.ic_movie
    R.string.preset_old_phone -> R.drawable.ic_memory
    R.string.preset_archive -> R.drawable.ic_compress
    R.string.preset_editing -> R.drawable.ic_tune
    R.string.preset_voice -> R.drawable.ic_graphic_eq
    R.string.preset_lossless -> R.drawable.ic_high_quality
    else -> R.drawable.ic_music_note
}

/** The quickest way to a good result, so it comes first in the convert tools. */
@Composable
private fun SetupRow(s: EditorState, onOpen: () -> Unit) = Group { NavRow(stringResource(R.string.ready_setups), s.setup.orEmpty(), if (s.setup == null) stringResource(R.string.ready_setups_hint) else null, R.drawable.ic_star, onClick = onOpen) }

// endregion

@Composable
fun PartPicker(files: List<com.riyadm.codeclyra.data.OutputFile>, index: Int, onPick: (Int) -> Unit) = androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items(files.size) { i ->
        Box(Modifier.size(72.dp).clip(MaterialTheme.shapes.small).background(if (i == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface).padding(if (i == index) 3.dp else 0.dp)) {
            Thumb(files[i].toRef(), Modifier.size(72.dp).clip(MaterialTheme.shapes.small).toggleable(i == index, role = Role.Tab) { onPick(i) }, 72.dp)
        }
    }
}

@Composable
fun PictureView(ref: InputRef) {
    val ctx = LocalContext.current
    // Decoding a long GIF takes a while, so it must not hold up the screen.
    val picture by produceState<android.graphics.drawable.Drawable?>(null, ref.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = android.net.Uri.parse(ref.uri)
                if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri))
                else ctx.contentResolver.openInputStream(uri)?.use { android.graphics.drawable.Drawable.createFromStream(it, null) }
            }.getOrNull()
        }
    }
    // Compose has no player for animated pictures, the platform view does.
    androidx.compose.ui.viewinterop.AndroidView({ c -> android.widget.ImageView(c).apply { adjustViewBounds = true } }, Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)) { v ->
        val d = picture
        if (v.drawable !== d) {
            v.setImageDrawable(d)
            if (android.os.Build.VERSION.SDK_INT >= 28) (d as? android.graphics.drawable.AnimatedImageDrawable)?.start()
        }
    }
}
