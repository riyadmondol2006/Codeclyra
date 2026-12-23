package com.riyadm.codeclyra.media

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

@Serializable
enum class StreamType { VIDEO, AUDIO, SUBTITLE, DATA, ATTACHMENT }

@Serializable
enum class Hdr(val label: String) { NONE("SDR"), HLG("HLG"), PQ("HDR10"), DOLBY("Dolby Vision") }

@Serializable
data class StreamInfo(
    val index: Int,
    val type: StreamType,
    val codec: String,
    val codecName: String = codec,
    val profile: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val fps: Double = 0.0,
    val rotation: Int = 0,
    val sar: Double = 1.0,
    val pixFmt: String = "",
    val bitDepth: Int = 8,
    val transfer: String = "",
    val primaries: String = "",
    val colorSpace: String = "",
    val colorRange: String = "",
    val hdr: Hdr = Hdr.NONE,
    val interlaced: Boolean = false,
    val variableFps: Boolean = false,
    val bitrate: Long = 0,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val channelLayout: String = "",
    val language: String = "",
    val title: String = "",
    val isDefault: Boolean = false,
    /** Cover art stored as a video stream. */
    val coverArt: Boolean = false,
    val durationMs: Long = 0,
    /** How long after the start of the file this stream begins. */
    val startsLateMs: Long = 0,
) {
    /** Size as displayed, after rotation and pixel aspect ratio are applied. */
    val displayWidth: Int get() = if (rotation % 180 != 0) height else (width * sar).roundToInt()
    val displayHeight: Int get() = if (rotation % 180 != 0) (width * sar).roundToInt() else height

    /** Subtitle formats that are pictures; these can only be copied, never turned into text. */
    val bitmapSubtitle get() = codec in setOf("dvd_subtitle", "hdmv_pgs_subtitle", "dvb_subtitle", "xsub")
}

@Serializable
data class MediaInfo(
    val format: String,
    val formatName: String = format,
    val durationMs: Long,
    val sizeBytes: Long,
    val bitrate: Long,
    val streams: List<StreamInfo>,
    val tags: Map<String, String> = emptyMap(),
    val chapters: Int = 0,
) {
    val video get() = streams.firstOrNull { it.type == StreamType.VIDEO && !it.coverArt }
    val cover get() = streams.firstOrNull { it.type == StreamType.VIDEO && it.coverArt }
    val audios get() = streams.filter { it.type == StreamType.AUDIO }
    val audio get() = audios.firstOrNull { it.isDefault } ?: audios.firstOrNull()
    val subtitles get() = streams.filter { it.type == StreamType.SUBTITLE }

    /** Video bitrate, estimated from the file when the container does not record it. */
    val videoBitrate: Long
        get() {
            val v = video ?: return 0
            if (v.bitrate > 0) return v.bitrate
            val total = if (bitrate > 0) bitrate else if (durationMs > 0) sizeBytes * 8000 / durationMs else 0
            return (total - audios.sumOf { a -> if (a.bitrate > 0) a.bitrate else 128_000L }).coerceAtLeast(total / 2)
        }
}

/** Aspect ratio in the smallest whole numbers, or null when it is not a familiar one. */
fun friendlyRatio(w: Int, h: Int): String? {
    if (w <= 0 || h <= 0) return null
    val r = w.toDouble() / h
    return listOf(16 to 9, 9 to 16, 4 to 3, 3 to 4, 1 to 1, 21 to 9, 4 to 5, 5 to 4, 2 to 1, 1 to 2, 3 to 2, 2 to 3)
        .firstOrNull { (a, b) -> abs(r - a.toDouble() / b) < 0.012 }?.let { "${it.first}:${it.second}" }
}
