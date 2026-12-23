package com.riyadm.codeclyra.media

import kotlinx.serialization.Serializable

@Serializable
enum class Tool(val kind: Kind, val multiInput: Boolean = false) {
    COMPRESS(Kind.VIDEO),
    CONVERT(Kind.VIDEO),
    EXTRACT_AUDIO(Kind.VIDEO),
    TRIM_VIDEO(Kind.VIDEO),
    MERGE_VIDEO(Kind.VIDEO, true),
    CROP(Kind.VIDEO),
    SPEED(Kind.VIDEO),
    SPLIT(Kind.VIDEO),
    GIF(Kind.VIDEO),
    FRAMES(Kind.VIDEO),
    STABILIZE(Kind.VIDEO),
    SUBTITLES(Kind.VIDEO),
    WATERMARK(Kind.VIDEO),
    REPLACE_AUDIO(Kind.VIDEO),
    CONVERT_AUDIO(Kind.AUDIO),
    TRIM_AUDIO(Kind.AUDIO),
    MERGE_AUDIO(Kind.AUDIO, true),
    CLEAN_AUDIO(Kind.AUDIO),
    TAGS(Kind.VIDEO),
    REPAIR(Kind.VIDEO),
    COMMAND(Kind.VIDEO),
}

@Serializable
data class InputRef(
    val uri: String,
    val name: String,
    val size: Long = 0,
    val durationMs: Long = 0,
    val kind: Kind = Kind.VIDEO,
    /** The part of this file used when joining; an end of 0 means up to the end of the file. */
    val fromMs: Long = 0,
    val untilMs: Long = 0,
    /** Joined without its own sound. */
    val muted: Boolean = false,
) {
    val baseName get() = name.substringBeforeLast('.', name)
    val changed get() = fromMs > 0 || untilMs > 0 || muted

    fun part(durationMs: Long): Segment {
        val end = if (untilMs > 0) minOf(untilMs, durationMs) else durationMs
        return Segment(fromMs.coerceIn(0, end), end)
    }
}

@Serializable
enum class EncoderPref { AUTO, HARDWARE, SOFTWARE }

@Serializable
enum class RateMode {
    /** Measures picture quality on samples and finds the smallest file that reaches [VideoOpts.smartScore]. */
    SMART,
    QUALITY,
    BITRATE,
    TARGET_SIZE,
}

/** SVT-AV1's own documentation warns about visible artefacts above preset 9, so nothing here goes higher. */
@Serializable
enum class SpeedPreset(val x26x: String, val svt: Int, val vp9: Int) {
    ULTRAFAST("ultrafast", 9, 8),
    VERYFAST("veryfast", 9, 6),
    FAST("fast", 8, 5),
    MEDIUM("medium", 7, 4),
    SLOW("slow", 5, 2),
    VERYSLOW("veryslow", 4, 1),
}

/** Which H.264 features a file may use. Older players stop at a lower profile. */
@Serializable
enum class H264Profile(val arg: String, val level: String? = null) { HIGH("high"), HIGH_42("high", "4.2"), MAIN("main"), BASELINE("baseline") }

@Serializable
enum class HdrMode { KEEP, TO_SDR }

/** How a picture is made to fit a different aspect ratio. */
@Serializable
enum class FitMode { PAD, BLUR, CROP, STRETCH }

@Serializable
data class CropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val isFull get() = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f
}

@Serializable
enum class Corner { TOP_LEFT, TOP_RIGHT, CENTER, BOTTOM_LEFT, BOTTOM_RIGHT }

@Serializable
data class Watermark(
    val text: String = "",
    val imageUri: String? = null,
    val corner: Corner = Corner.BOTTOM_RIGHT,
    /** Fraction of the picture width (image) or height (text). */
    val size: Float = 0.2f,
    val opacity: Float = 0.8f,
)

@Serializable
data class VideoOpts(
    /** null means "the recommended codec for this file type". */
    val codec: VCodec? = null,
    val encoder: EncoderPref = EncoderPref.AUTO,
    val rate: RateMode = RateMode.QUALITY,
    /** 0 = smallest, 100 = best. */
    val quality: Int = 60,
    val smartScore: Int = 93,
    val bitrateKbps: Int = 4000,
    val targetBytes: Long = 0,
    val speed: SpeedPreset = SpeedPreset.FAST,
    /** Length of the short side ("1080p"); 0 keeps the original. */
    val shortSide: Int = 0,
    val customWidth: Int = 0,
    val customHeight: Int = 0,
    val fps: Double = 0.0,
    val tenBit: Boolean? = null,
    val hdr: HdrMode = HdrMode.KEEP,
    val rotate: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val crop: CropRect? = null,
    val aspectW: Int = 0,
    val aspectH: Int = 0,
    val fit: FitMode = FitMode.PAD,
    val playbackSpeed: Float = 1f,
    val smoothSlowMotion: Boolean = false,
    val reverse: Boolean = false,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val denoise: Boolean = false,
    val sharpen: Boolean = false,
    val deinterlace: Boolean = false,
    val stabilize: Int = 0,
    val watermark: Watermark? = null,
    /** Index of the subtitle to draw into the picture; -2 for the external file, -1 for none. */
    val burnSubtitle: Int = -1,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val h264: H264Profile = H264Profile.HIGH,
    /** Limit as a share of each file's own size; 0 uses [targetBytes] for all. */
    val targetShare: Float = 0f,
)

@Serializable
data class AudioOpts(
    val codec: ACodec? = null,
    /** 0 = the codec's default. */
    val bitrateKbps: Int = 0,
    val vbr: Boolean = false,
    /** 0 = smallest, 100 = best; used when [vbr] is on. */
    val vbrQuality: Int = 70,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val volume: Int = 100,
    val normalize: Boolean = false,
    /** 0 = off, otherwise 1 (light) to 3 (strong). */
    val denoise: Int = 0,
    val trimSilence: Boolean = false,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val keepPitch: Boolean = true,
    /** Volume of the original sound when external audio is mixed in; 0 replaces it. */
    val originalVolume: Int = 100,
    val externalVolume: Int = 100,
    val loopExternal: Boolean = false,
)

@Serializable
data class ExternalTrack(val uri: String, val name: String, val language: String = "", val title: String = "")

@Serializable
data class TrackOpts(
    /** Stream indices to keep; null keeps the default audio track. */
    val audio: List<Int>? = null,
    val subtitles: List<Int> = emptyList(),
    val externalAudio: List<ExternalTrack> = emptyList(),
    val externalSubtitles: List<ExternalTrack> = emptyList(),
    /** Mix the first external audio into the original instead of adding it as another track. */
    val mixExternal: Boolean = false,
    /** New language codes for tracks of the file itself, by stream index. */
    val languages: Map<Int, String> = emptyMap(),
    /** New names for tracks of the file itself, by stream index. */
    val titles: Map<Int, String> = emptyMap(),
    /** For several files at once, where tracks cannot be picked one by one. */
    val allAudio: Boolean = false,
    val allSubtitles: Boolean = false,
)

@Serializable
data class MetaOpts(
    val keep: Boolean = true,
    val removeLocation: Boolean = false,
    val edits: Map<String, String> = emptyMap(),
    val coverUri: String? = null,
)

@Serializable
data class Segment(val startMs: Long, val endMs: Long) {
    val lengthMs get() = (endMs - startMs).coerceAtLeast(0)
}

@Serializable
data class TrimOpts(
    val segments: List<Segment> = emptyList(),
    /** Keep everything except the segments. */
    val remove: Boolean = false,
    /** Cut on keyframes without re-encoding. */
    val lossless: Boolean = false,
    /** One file per segment instead of one joined file. */
    val separateFiles: Boolean = false,
)

@Serializable
enum class MergeMode { SEQUENCE, SIDE_BY_SIDE, TOP_BOTTOM, GRID }

@Serializable
data class MergeOpts(
    val mode: MergeMode = MergeMode.SEQUENCE,
    val crossfadeMs: Int = 0,
    val lossless: Boolean = false,
    /** Side by side: each clip waits for the one before it, showing its first picture until then. */
    val takeTurns: Boolean = false,
)

@Serializable
data class SplitOpts(val everyMs: Long = 30_000, val parts: Int = 0)

@Serializable
data class GifOpts(val fps: Int = 12, val width: Int = 480, val loop: Boolean = true, val colors: Int = 256, val dither: Boolean = true)

@Serializable
data class FrameOpts(val everyMs: Long = 1000, val single: Boolean = false, val atMs: Long = 0, val png: Boolean = false)

/** Everything needed to run one job, independent of any screen. Stored with the queue so jobs survive a restart. */
@Serializable
data class JobSpec(
    val tool: Tool,
    val inputs: List<InputRef>,
    val container: Container = Container.MP4,
    val video: VideoOpts = VideoOpts(),
    val audio: AudioOpts = AudioOpts(),
    val tracks: TrackOpts = TrackOpts(),
    val meta: MetaOpts = MetaOpts(),
    val trim: TrimOpts = TrimOpts(),
    val merge: MergeOpts = MergeOpts(),
    val split: SplitOpts = SplitOpts(),
    val gif: GifOpts = GifOpts(),
    val frames: FrameOpts = FrameOpts(),
    /** Output name without extension; empty uses the naming pattern from settings. */
    val outputName: String = "",
    /** If the result is not smaller, keep the original instead. */
    val keepIfLarger: Boolean = false,
    val command: String = "",
    /** Encoder strength already found by a quality preview with exactly these options. */
    val measured: Measured? = null,
) {
    /** With a size limit that is a share of the original, the limit for a file of [bytes]. */
    fun sized(bytes: Long): JobSpec = if (video.targetShare > 0 && bytes > 0) copy(video = video.copy(targetBytes = (bytes * video.targetShare.toDouble()).toLong())) else this
}

@Serializable
data class Measured(val quality: Int?, val videoKbps: Int?, val score: Double)

/** A saved set of output choices that can be applied to any file. */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val container: Container,
    val video: VideoOpts,
    val audio: AudioOpts,
    val meta: MetaOpts = MetaOpts(),
)
