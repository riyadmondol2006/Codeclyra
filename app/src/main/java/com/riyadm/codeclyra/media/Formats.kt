package com.riyadm.codeclyra.media

import kotlinx.serialization.Serializable

@Serializable
enum class Kind { VIDEO, AUDIO }

/**
 * How the "quality" number of an encoder behaves. [best] is the highest quality value and [worst] the
 * lowest, on the encoder's own scale, so a single 0..100 slider can be mapped onto every codec.
 */
data class QualityScale(val best: Int, val worst: Int, val default: Int, val flag: String)

@Serializable
enum class VCodec(
    val label: String,
    /** Name ffprobe reports for streams of this type. */
    val probe: String,
    val encoder: String?,
    val hwEncoder: String? = null,
    val mime: String? = null,
    val scale: QualityScale? = null,
    val twoPass: Boolean = false,
) {
    COPY("Copy", "", null),
    H264("H.264", "h264", "libx264", "h264_mediacodec", "video/avc", QualityScale(16, 38, 23, "-crf"), true),
    HEVC("H.265 / HEVC", "hevc", "libx265", "hevc_mediacodec", "video/hevc", QualityScale(16, 40, 26, "-crf"), true),
    AV1("AV1", "av1", "libsvtav1", "av1_mediacodec", "video/av01", QualityScale(18, 58, 34, "-crf"), true),
    VP9("VP9", "vp9", "libvpx-vp9", null, "video/x-vnd.on2.vp9", QualityScale(18, 52, 33, "-crf"), true),
    VP8("VP8", "vp8", "libvpx", null, "video/x-vnd.on2.vp8", QualityScale(6, 50, 24, "-crf"), true),
    MPEG4("MPEG-4", "mpeg4", "mpeg4", scale = QualityScale(2, 20, 4, "-q:v"), twoPass = true),
    XVID("Xvid", "mpeg4", "mpeg4", scale = QualityScale(2, 20, 4, "-q:v"), twoPass = true),
    DIVX("DivX", "mpeg4", "mpeg4", scale = QualityScale(2, 20, 4, "-q:v"), twoPass = true),
    MPEG2("MPEG-2", "mpeg2video", "mpeg2video", scale = QualityScale(2, 20, 4, "-q:v"), twoPass = true),
    MPEG1("MPEG-1", "mpeg1video", "mpeg1video", scale = QualityScale(2, 20, 4, "-q:v"), twoPass = true),
    H263("H.263", "h263", "h263", scale = QualityScale(2, 20, 5, "-q:v")),
    WMV2("WMV 8", "wmv2", "wmv2", scale = QualityScale(2, 20, 4, "-q:v")),
    WMV1("WMV 7", "wmv1", "wmv1", scale = QualityScale(2, 20, 4, "-q:v")),
    FLV1("Sorenson Spark", "flv1", "flv", scale = QualityScale(2, 20, 4, "-q:v")),
    PRORES("ProRes 422", "prores", "prores_ks", scale = QualityScale(4, 24, 9, "-q:v")),
    ;

    val reencodes get() = this != COPY
}

@Serializable
enum class ACodec(
    val label: String,
    val probe: String,
    val encoder: String?,
    /** Bitrates offered in kbit/s for stereo. Empty for lossless codecs. */
    val bitrates: List<Int> = emptyList(),
    val defaultBitrate: Int = 0,
    /** VBR flag plus its best..worst scale, when the encoder has a real VBR mode. */
    val vbr: QualityScale? = null,
    val sampleRates: List<Int> = ALL_RATES,
    val maxChannels: Int = 8,
) {
    COPY("Copy", "", null),
    NONE("None", "", null),
    AAC("AAC", "aac", "aac", COMMON_BITRATES, 160, QualityScale(5, 1, 3, "-q:a")),
    MP3("MP3", "mp3", "libmp3lame", COMMON_BITRATES, 192, QualityScale(0, 9, 2, "-q:a"), RATES_TO_48, maxChannels = 2),
    OPUS("Opus", "opus", "libopus", COMMON_BITRATES, 128, sampleRates = listOf(48000, 24000, 16000, 12000, 8000)),
    VORBIS("Vorbis", "vorbis", "libvorbis", COMMON_BITRATES - 32, 160, QualityScale(9, 0, 5, "-q:a"), RATES_TO_48),
    AC3("AC-3", "ac3", "ac3", COMMON_BITRATES + listOf(384, 448, 640), 256, sampleRates = listOf(48000, 44100, 32000), maxChannels = 6),
    EAC3("E-AC-3", "eac3", "eac3", listOf(96, 128, 192, 256, 384, 448, 640), 256, sampleRates = listOf(48000, 44100, 32000), maxChannels = 6),
    MP2("MP2", "mp2", "mp2", COMMON_BITRATES + 384, 224, sampleRates = listOf(48000, 44100, 32000, 24000, 22050), maxChannels = 2),
    FLAC("FLAC", "flac", "flac"),
    ALAC("ALAC", "alac", "alac"),
    PCM("PCM", "pcm_s16le", "pcm_s16le"),
    WMA2("WMA 2", "wmav2", "wmav2", listOf(64, 96, 128, 160, 192, 256), 160, sampleRates = listOf(48000, 44100, 32000, 22050), maxChannels = 2),
    WMA1("WMA 1", "wmav1", "wmav1", listOf(64, 96, 128, 160, 192), 160, sampleRates = listOf(48000, 44100, 32000, 22050), maxChannels = 2),
    ;

    val lossless get() = this == FLAC || this == ALAC || this == PCM
    val reencodes get() = this != COPY && this != NONE
}

private val RATES_TO_48 = listOf(48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000)
private val ALL_RATES = listOf(96000, 88200, 64000) + RATES_TO_48
private val COMMON_BITRATES = listOf(32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)

/** What this build cannot encode. SVT-AV1 has no 32-bit version, so phones with a 32-bit system go without AV1. */
object Encoders {
    @Volatile
    var missing: Set<VCodec> = emptySet()
}

/** [DVD] holds only the picture subtitles of DVDs. */
enum class SubMode { NONE, MOV_TEXT, WEBVTT, MATROSKA, DVD }

/** An output file type, with the codecs that really work inside it. The first codec is the recommended one. */
@Serializable
enum class Container(
    val ext: String,
    val label: String,
    val muxer: String,
    val kind: Kind,
    private val allVideo: List<VCodec>,
    val audio: List<ACodec>,
    val multiAudio: Boolean,
    val subs: SubMode,
    /** What the original stream may be and still be copied in without re-encoding. */
    val copyVideo: Set<String> = allVideo.map { it.probe }.toSet(),
    val copyAudio: Set<String> = audio.map { it.probe }.toSet(),
) {
    MP4("mp4", "MP4", "mp4", Kind.VIDEO, listOf(VCodec.H264, VCodec.HEVC, VCodec.AV1, VCodec.VP9, VCodec.MPEG4, VCodec.MPEG2, VCodec.MPEG1), listOf(ACodec.AAC, ACodec.MP3, ACodec.AC3, ACodec.EAC3, ACodec.OPUS, ACodec.FLAC, ACodec.ALAC, ACodec.MP2), true, SubMode.MOV_TEXT),
    MKV("mkv", "MKV", "matroska", Kind.VIDEO, listOf(VCodec.H264, VCodec.HEVC, VCodec.AV1, VCodec.VP9, VCodec.VP8, VCodec.MPEG4, VCodec.XVID, VCodec.MPEG2, VCodec.MPEG1, VCodec.PRORES, VCodec.WMV2), listOf(ACodec.AAC, ACodec.OPUS, ACodec.MP3, ACodec.AC3, ACodec.EAC3, ACodec.FLAC, ACodec.VORBIS, ACodec.ALAC, ACodec.PCM, ACodec.MP2), true, SubMode.MATROSKA),
    MOV("mov", "MOV", "mov", Kind.VIDEO, listOf(VCodec.H264, VCodec.HEVC, VCodec.PRORES, VCodec.MPEG4, VCodec.MPEG2, VCodec.MPEG1, VCodec.FLV1), listOf(ACodec.AAC, ACodec.ALAC, ACodec.PCM, ACodec.MP3, ACodec.AC3, ACodec.MP2), true, SubMode.MOV_TEXT),
    WEBM("webm", "WebM", "webm", Kind.VIDEO, listOf(VCodec.VP9, VCodec.AV1, VCodec.VP8), listOf(ACodec.OPUS, ACodec.VORBIS), true, SubMode.WEBVTT),
    AVI("avi", "AVI", "avi", Kind.VIDEO, listOf(VCodec.MPEG4, VCodec.XVID, VCodec.DIVX, VCodec.H264, VCodec.MPEG2, VCodec.MPEG1, VCodec.WMV2, VCodec.WMV1, VCodec.HEVC, VCodec.VP9, VCodec.VP8), listOf(ACodec.MP3, ACodec.AC3, ACodec.AAC, ACodec.MP2, ACodec.PCM, ACodec.WMA2, ACodec.FLAC), true, SubMode.NONE),
    GP3("3gp", "3GP", "3gp", Kind.VIDEO, listOf(VCodec.H264, VCodec.MPEG4, VCodec.H263), listOf(ACodec.AAC), true, SubMode.MOV_TEXT, copyAudio = setOf("aac", "amr_nb", "amr_wb")),
    M4V("m4v", "M4V", "mp4", Kind.VIDEO, listOf(VCodec.H264, VCodec.HEVC, VCodec.MPEG4), listOf(ACodec.AAC, ACodec.AC3, ACodec.ALAC, ACodec.MP3), true, SubMode.MOV_TEXT),
    FLV("flv", "FLV", "flv", Kind.VIDEO, listOf(VCodec.H264, VCodec.FLV1), listOf(ACodec.AAC, ACodec.MP3), false, SubMode.NONE),
    F4V("f4v", "F4V", "f4v", Kind.VIDEO, listOf(VCodec.H264), listOf(ACodec.AAC, ACodec.MP3), false, SubMode.NONE),
    WMV("wmv", "WMV", "asf", Kind.VIDEO, listOf(VCodec.WMV2, VCodec.WMV1, VCodec.MPEG4, VCodec.H264), listOf(ACodec.WMA2, ACodec.WMA1, ACodec.MP3), false, SubMode.NONE),
    MPG("mpg", "MPG", "mpeg", Kind.VIDEO, listOf(VCodec.MPEG2, VCodec.MPEG1), listOf(ACodec.MP2, ACodec.AC3, ACodec.MP3), true, SubMode.NONE),
    MPEG("mpeg", "MPEG", "mpeg", Kind.VIDEO, listOf(VCodec.MPEG1, VCodec.MPEG2), listOf(ACodec.MP2, ACodec.MP3), true, SubMode.NONE),
    VOB("vob", "VOB", "vob", Kind.VIDEO, listOf(VCodec.MPEG2, VCodec.MPEG1), listOf(ACodec.AC3, ACodec.MP2), true, SubMode.DVD),
    TS("ts", "TS", "mpegts", Kind.VIDEO, listOf(VCodec.H264, VCodec.HEVC, VCodec.MPEG2, VCodec.MPEG1, VCodec.MPEG4), listOf(ACodec.AAC, ACodec.AC3, ACodec.EAC3, ACodec.MP3, ACodec.MP2), true, SubMode.NONE),
    MTS("mts", "MTS", "mpegts", Kind.VIDEO, listOf(VCodec.H264, VCodec.HEVC, VCodec.MPEG2, VCodec.MPEG1, VCodec.MPEG4), listOf(ACodec.AC3, ACodec.AAC, ACodec.EAC3, ACodec.MP2), true, SubMode.NONE),
    M2TS("m2ts", "M2TS", "mpegts", Kind.VIDEO, listOf(VCodec.H264, VCodec.HEVC, VCodec.MPEG2), listOf(ACodec.AC3, ACodec.AAC, ACodec.EAC3), true, SubMode.NONE),

    MP3("mp3", "MP3", "mp3", Kind.AUDIO, emptyList(), listOf(ACodec.MP3), false, SubMode.NONE),
    M4A("m4a", "M4A", "ipod", Kind.AUDIO, emptyList(), listOf(ACodec.AAC, ACodec.ALAC), false, SubMode.NONE),
    AAC("aac", "AAC", "adts", Kind.AUDIO, emptyList(), listOf(ACodec.AAC), false, SubMode.NONE),
    OPUS("opus", "Opus", "opus", Kind.AUDIO, emptyList(), listOf(ACodec.OPUS), false, SubMode.NONE),
    OGG("ogg", "OGG", "ogg", Kind.AUDIO, emptyList(), listOf(ACodec.VORBIS, ACodec.OPUS, ACodec.FLAC), false, SubMode.NONE),
    FLAC("flac", "FLAC", "flac", Kind.AUDIO, emptyList(), listOf(ACodec.FLAC), false, SubMode.NONE),
    WAV("wav", "WAV", "wav", Kind.AUDIO, emptyList(), listOf(ACodec.PCM), false, SubMode.NONE, copyAudio = setOf("pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "pcm_u8")),
    AC3("ac3", "AC3", "ac3", Kind.AUDIO, emptyList(), listOf(ACodec.AC3), false, SubMode.NONE),
    M4B("m4b", "M4B audiobook", "ipod", Kind.AUDIO, emptyList(), listOf(ACodec.AAC, ACodec.ALAC), false, SubMode.NONE),
    M4R("m4r", "M4R ringtone", "ipod", Kind.AUDIO, emptyList(), listOf(ACodec.AAC), false, SubMode.NONE),
    WMA("wma", "WMA", "asf", Kind.AUDIO, emptyList(), listOf(ACodec.WMA2, ACodec.WMA1), false, SubMode.NONE),
    MP2("mp2", "MP2", "mp2", Kind.AUDIO, emptyList(), listOf(ACodec.MP2), false, SubMode.NONE),
    MKA("mka", "MKA", "matroska", Kind.AUDIO, emptyList(), listOf(ACodec.OPUS, ACodec.AAC, ACodec.MP3, ACodec.FLAC, ACodec.VORBIS, ACodec.AC3), true, SubMode.NONE),
    /** For places that accept only .mp4, also for sound. */
    MP4_SOUND("mp4", "MP4 audio", "mp4", Kind.AUDIO, emptyList(), listOf(ACodec.AAC, ACodec.ALAC, ACodec.MP3), false, SubMode.NONE),

    GIF("gif", "GIF", "gif", Kind.VIDEO, emptyList(), emptyList(), false, SubMode.NONE),
    WEBP("webp", "Animated WebP", "webp", Kind.VIDEO, emptyList(), emptyList(), false, SubMode.NONE),
    ;

    val video: List<VCodec> get() = if (Encoders.missing.isEmpty()) allVideo else allVideo - Encoders.missing

    /** Whether subtitles from a text file fit in. */
    val textSubs get() = subs != SubMode.NONE && subs != SubMode.DVD

    /** Whether this file type can carry a subtitle track, with its text rewritten if needed. Pictures only go where they fit unchanged. */
    fun holds(s: StreamInfo): Boolean = when {
        subs == SubMode.NONE -> false
        !s.bitmapSubtitle -> textSubs
        else -> subs == SubMode.MATROSKA || (s.codec == "dvd_subtitle" && (subs == SubMode.DVD || this == MP4))
    }

    /** MP4 family: gets +faststart, creation date and location atoms. */
    val isMov get() = muxer in setOf("mp4", "mov", "3gp", "ipod", "f4v")

    companion object {
        val videoOutputs = entries.filter { it.kind == Kind.VIDEO && it.video.isNotEmpty() }
        val audioOutputs = entries.filter { it.kind == Kind.AUDIO }
        fun fromExt(ext: String) = entries.firstOrNull { it.ext.equals(ext, true) }
    }
}
