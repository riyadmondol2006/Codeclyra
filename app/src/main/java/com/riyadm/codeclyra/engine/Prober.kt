package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.Hdr
import com.riyadm.codeclyra.media.MediaInfo
import com.riyadm.codeclyra.media.StreamInfo
import com.riyadm.codeclyra.media.StreamType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Turns ffprobe's JSON into [MediaInfo]. Pure code, so it runs in plain unit tests. */
object ProbeParser {
    val ARGS = listOf("-v", "error", "-print_format", "json", "-show_format", "-show_streams", "-show_chapters")

    private val DEPTH = Regex("(9|10|12|14|16|48|64)(?:le|be)$")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String, fallbackSize: Long = 0): MediaInfo {
        val root = json.parseToJsonElement(text).jsonObject
        val fmt = root.obj("format")
        val began = fmt.str("start_time").toDoubleOrNull()
        val streams = root.arr("streams").map { it.jsonObject }.map { o ->
            val late = o.str("start_time").toDoubleOrNull()?.let { at -> began?.let { ((at - it) * 1000).roundToLong() } } ?: 0
            stream(o).copy(startsLateMs = late.coerceAtLeast(0))
        }
        val duration = fmt.seconds("duration").takeIf { it > 0 } ?: streams.maxOfOrNull { it.durationMs } ?: 0
        val size = fmt.str("size").toLongOrNull()?.takeIf { it > 0 } ?: fallbackSize
        return MediaInfo(
            format = fmt.str("format_name"),
            formatName = fmt.str("format_long_name").ifEmpty { fmt.str("format_name") },
            durationMs = duration,
            sizeBytes = size,
            bitrate = fmt.str("bit_rate").toLongOrNull()?.takeIf { it > 0 }
                ?: if (duration > 0) size * 8000 / duration else 0,
            streams = streams,
            tags = fmt.tags(),
            chapters = root.arr("chapters").size,
        )
    }

    private fun stream(o: JsonObject): StreamInfo {
        val tags = o.tags()
        val disp = o.obj("disposition")
        val side = o.arr("side_data_list").map { it.jsonObject }
        val type = when (o.str("codec_type")) {
            "video" -> StreamType.VIDEO
            "audio" -> StreamType.AUDIO
            "subtitle" -> StreamType.SUBTITLE
            "attachment" -> StreamType.ATTACHMENT
            else -> StreamType.DATA
        }
        val rotation = side.firstNotNullOfOrNull { it.str("rotation").toDoubleOrNull() }?.roundToInt()
            ?: tags["rotate"]?.toIntOrNull()?.let { -it } ?: 0
        val avg = ratio(o.str("avg_frame_rate"))
        val real = ratio(o.str("r_frame_rate"))
        val pix = o.str("pix_fmt")
        val transfer = o.str("color_transfer")
        val sar = o.str("sample_aspect_ratio").split(':').mapNotNull { it.toDoubleOrNull() }
        val dolby = side.any { it.str("side_data_type").contains("DOVI") }
        return StreamInfo(
            index = o.str("index").toIntOrNull() ?: 0,
            type = type,
            codec = o.str("codec_name").ifEmpty { "unknown" },
            codecName = o.str("codec_long_name").ifEmpty { o.str("codec_name") },
            profile = o.str("profile"),
            width = o.str("width").toIntOrNull() ?: 0,
            height = o.str("height").toIntOrNull() ?: 0,
            fps = if (avg in 0.1..1000.0) avg else real.takeIf { it in 0.1..1000.0 } ?: 0.0,
            // ffprobe reports counter-clockwise degrees; store clockwise 0..359.
            rotation = ((-rotation % 360) + 360) % 360,
            sar = if (sar.size == 2 && sar[0] > 0 && sar[1] > 0) sar[0] / sar[1] else 1.0,
            pixFmt = pix,
            // yuv420p10le, gray10le, p010le, x2rgb10le and p016le all end in their depth; rgb48le counts all three colours.
            bitDepth = DEPTH.find(pix)?.groupValues?.get(1)?.toInt()?.let { if (it >= 48) 16 else it } ?: 8,
            transfer = transfer,
            primaries = o.str("color_primaries"),
            colorSpace = o.str("color_space"),
            colorRange = o.str("color_range"),
            hdr = when {
                transfer == "smpte2084" -> if (dolby) Hdr.DOLBY else Hdr.PQ
                transfer == "arib-std-b67" -> if (dolby) Hdr.DOLBY else Hdr.HLG
                else -> Hdr.NONE
            },
            interlaced = o.str("field_order").let { it.isNotEmpty() && it != "progressive" && it != "unknown" },
            variableFps = avg > 0 && real > 0 && abs(avg - real) / real > 0.02,
            bitrate = o.str("bit_rate").toLongOrNull() ?: tags["BPS"]?.toLongOrNull() ?: 0,
            sampleRate = o.str("sample_rate").toIntOrNull() ?: 0,
            channels = o.str("channels").toIntOrNull() ?: 0,
            channelLayout = o.str("channel_layout"),
            language = tags["language"].orEmpty().takeIf { it != "und" }.orEmpty(),
            title = tags["title"].orEmpty(),
            isDefault = disp.str("default") == "1",
            coverArt = disp.str("attached_pic") == "1" || (type == StreamType.VIDEO && disp.str("timed_thumbnails") == "1"),
            durationMs = o.seconds("duration"),
        )
    }

    private fun ratio(s: String): Double {
        val p = s.split('/').mapNotNull { it.toDoubleOrNull() }
        return if (p.size == 2 && p[1] > 0) p[0] / p[1] else 0.0
    }

    private fun JsonObject.obj(k: String): JsonObject = this[k] as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.arr(k: String): List<JsonElement> = this[k] as? JsonArray ?: emptyList()
    private fun JsonObject.str(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.seconds(k: String): Long = str(k).toDoubleOrNull()?.let { (it * 1000).toLong() } ?: 0
    private fun JsonObject.tags(): Map<String, String> =
        obj("tags").mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
}
