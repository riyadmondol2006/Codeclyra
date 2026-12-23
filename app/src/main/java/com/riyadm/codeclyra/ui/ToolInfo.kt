package com.riyadm.codeclyra.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.AppSettings
import com.riyadm.codeclyra.engine.Caps
import com.riyadm.codeclyra.media.AudioOpts
import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.MetaOpts
import com.riyadm.codeclyra.media.RateMode
import com.riyadm.codeclyra.media.Segment
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.media.TrimOpts
import com.riyadm.codeclyra.media.VCodec
import com.riyadm.codeclyra.media.VideoOpts

data class ToolInfo(@param:StringRes val title: Int, @param:StringRes val hint: Int, @param:DrawableRes val icon: Int, val anyKind: Boolean = false, val batch: Boolean = true)

val Tool.info: ToolInfo
    get() = when (this) {
        Tool.COMPRESS -> ToolInfo(R.string.tool_compress, R.string.tool_compress_hint, R.drawable.ic_compress)
        Tool.CONVERT -> ToolInfo(R.string.tool_convert, R.string.tool_convert_hint, R.drawable.ic_swap_horiz)
        Tool.EXTRACT_AUDIO -> ToolInfo(R.string.tool_extract_audio, R.string.tool_extract_audio_hint, R.drawable.ic_music_note)
        Tool.TRIM_VIDEO -> ToolInfo(R.string.tool_trim_video, R.string.tool_trim_video_hint, R.drawable.ic_content_cut, batch = false)
        Tool.MERGE_VIDEO -> ToolInfo(R.string.tool_merge_video, R.string.tool_merge_video_hint, R.drawable.ic_video_library)
        Tool.CROP -> ToolInfo(R.string.tool_crop, R.string.tool_crop_hint, R.drawable.ic_crop, batch = false)
        Tool.SPEED -> ToolInfo(R.string.tool_speed, R.string.tool_speed_hint, R.drawable.ic_speed)
        Tool.SPLIT -> ToolInfo(R.string.tool_split, R.string.tool_split_hint, R.drawable.ic_splitscreen)
        Tool.GIF -> ToolInfo(R.string.tool_gif, R.string.tool_gif_hint, R.drawable.ic_gif_box, batch = false)
        Tool.FRAMES -> ToolInfo(R.string.tool_frames, R.string.tool_frames_hint, R.drawable.ic_photo_library, batch = false)
        Tool.STABILIZE -> ToolInfo(R.string.tool_stabilize, R.string.tool_stabilize_hint, R.drawable.ic_video_stable)
        Tool.SUBTITLES -> ToolInfo(R.string.tool_subtitles, R.string.tool_subtitles_hint, R.drawable.ic_subtitles, batch = false)
        Tool.WATERMARK -> ToolInfo(R.string.tool_watermark, R.string.tool_watermark_hint, R.drawable.ic_branding_watermark)
        Tool.REPLACE_AUDIO -> ToolInfo(R.string.tool_replace_audio, R.string.tool_replace_audio_hint, R.drawable.ic_library_music)
        Tool.CONVERT_AUDIO -> ToolInfo(R.string.tool_convert_audio, R.string.tool_convert_audio_hint, R.drawable.ic_audio_file)
        Tool.TRIM_AUDIO -> ToolInfo(R.string.tool_trim_audio, R.string.tool_trim_audio_hint, R.drawable.ic_content_cut, batch = false)
        Tool.MERGE_AUDIO -> ToolInfo(R.string.tool_merge_audio, R.string.tool_merge_audio_hint, R.drawable.ic_join)
        Tool.CLEAN_AUDIO -> ToolInfo(R.string.tool_clean_audio, R.string.tool_clean_audio_hint, R.drawable.ic_graphic_eq)
        Tool.TAGS -> ToolInfo(R.string.tool_tags, R.string.tool_tags_hint, R.drawable.ic_sell, anyKind = true, batch = false)
        Tool.REPAIR -> ToolInfo(R.string.tool_repair, R.string.tool_repair_hint, R.drawable.ic_healing, anyKind = true)
        Tool.COMMAND -> ToolInfo(R.string.tool_command, R.string.tool_command_hint, R.drawable.ic_terminal, anyKind = true, batch = false)
    }

object Defaults {
    private fun sourceContainer(ref: InputRef, kind: Kind): Container? =
        Container.fromExt(ref.name.substringAfterLast('.', ""))?.takeIf { it.kind == kind && (kind == Kind.AUDIO || it.video.isNotEmpty()) }

    /** Sensible starting options for a tool, adjusted to the file that was picked. */
    fun spec(tool: Tool, inputs: List<InputRef>, s: AppSettings, last: JobSpec?, caps: Caps): JobSpec {
        val first = inputs.first()
        val kind = first.kind
        val hevc = VCodec.HEVC in caps.hardware
        val meta = MetaOpts(keep = s.keepMetadata, removeLocation = s.removeLocation)
        val sameV = sourceContainer(first, Kind.VIDEO) ?: Container.MP4
        val sameA = sourceContainer(first, Kind.AUDIO) ?: Container.M4A
        // Edits should not visibly change the picture, so they start well above the size-saving range.
        val video = VideoOpts(encoder = s.encoder, quality = 80)
        val base = JobSpec(tool, inputs, video = video, meta = meta)
        val profile = s.profiles.firstOrNull { it.id == s.defaultProfile }?.takeIf { (it.container.kind == Kind.VIDEO && tool == Tool.CONVERT) || (it.container.kind == Kind.AUDIO && tool in setOf(Tool.CONVERT_AUDIO, Tool.EXTRACT_AUDIO)) }
        if (profile != null) return base.copy(container = profile.container, video = profile.video, audio = profile.audio, meta = profile.meta)
        if (last != null && tool in setOf(Tool.COMPRESS, Tool.CONVERT, Tool.EXTRACT_AUDIO, Tool.CONVERT_AUDIO, Tool.MERGE_VIDEO, Tool.MERGE_AUDIO, Tool.CLEAN_AUDIO, Tool.GIF, Tool.SPLIT, Tool.STABILIZE))
            return last.copy(inputs = inputs, meta = meta)
        return when (tool) {
            Tool.COMPRESS -> base.copy(container = Container.MP4, keepIfLarger = true, video = video.copy(codec = if (hevc) VCodec.HEVC else VCodec.H264, rate = RateMode.SMART, smartScore = 93))
            Tool.CONVERT -> base.copy(container = if (sameV == Container.MP4) Container.MKV else Container.MP4)
            Tool.EXTRACT_AUDIO -> base.copy(container = Container.MP3)
            Tool.CONVERT_AUDIO -> base.copy(container = if (sameA == Container.MP3) Container.M4A else Container.MP3)
            Tool.TRIM_AUDIO, Tool.CLEAN_AUDIO -> base.copy(container = if (kind == Kind.AUDIO) sameA else Container.M4A, audio = if (tool == Tool.CLEAN_AUDIO) AudioOpts(denoise = 2, normalize = true) else AudioOpts())
            Tool.MERGE_AUDIO -> base.copy(container = sameA)
            Tool.GIF -> base.copy(container = Container.GIF)
            Tool.SPEED -> base.copy(container = sameV, video = video.copy(playbackSpeed = 2f))
            Tool.STABILIZE -> base.copy(container = sameV, video = video.copy(stabilize = 20))
            Tool.WATERMARK -> base.copy(container = sameV, video = video.copy(watermark = com.riyadm.codeclyra.media.Watermark()))
            Tool.TAGS, Tool.REPAIR, Tool.SPLIT, Tool.COMMAND -> base.copy(container = if (kind == Kind.AUDIO) sameA else sameV)
            else -> base.copy(container = sameV)
        }
    }

    /** Fills in what can only be known once the file has been read. */
    fun withDuration(spec: JobSpec, durationMs: Long): JobSpec = when {
        durationMs <= 0 || spec.trim.segments.isNotEmpty() -> spec
        spec.tool in setOf(Tool.TRIM_VIDEO, Tool.TRIM_AUDIO) -> spec.copy(trim = TrimOpts(listOf(Segment(0, durationMs)), lossless = spec.trim.lossless))
        spec.tool == Tool.GIF -> spec.copy(trim = TrimOpts(listOf(Segment(0, minOf(durationMs, 5000)))))
        else -> spec
    }
}
