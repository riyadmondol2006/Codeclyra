package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.MediaInfo
import kotlin.math.roundToLong

/**
 * Like [Ffmpeg.probe], but also finds the length of files that do not state it, such as raw .h264 from cameras and
 * WebM recorded in a browser. That means reading the whole file once.
 */
suspend fun Ffmpeg.probeWithLength(ref: InputRef): MediaInfo {
    val info = probe(ref)
    val stream = info.video ?: info.audio
    if (info.durationMs > 0 || stream == null) return info
    val ms = lengthOf(probeRaw(listOf("-select_streams", "${stream.index}", "-show_entries", "packet=pts_time,duration_time", "-of", "csv=p=0", "-i", input(0)), listOf(ref)), stream.fps)
    return if (ms <= 0) info else info.copy(durationMs = ms, bitrate = info.sizeBytes * 8000 / ms)
}

/** The length in milliseconds of a list with the time and length of every packet; raw video has only their number. */
internal fun lengthOf(packets: String, fps: Double): Long {
    var end = 0.0
    var count = 0
    packets.lineSequence().filter { it.isNotBlank() }.forEach { line ->
        val (at, length) = line.split(',').map { it.toDoubleOrNull() }.let { it[0] to it.getOrNull(1) }
        count++
        if (at != null) end = maxOf(end, at + (length ?: 0.0))
    }
    return (if (end > 0) end * 1000 else if (fps > 0) count * 1000 / fps else 0.0).roundToLong()
}
