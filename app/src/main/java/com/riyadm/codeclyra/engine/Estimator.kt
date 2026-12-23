package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.VCodec
import kotlin.math.min
import kotlin.math.pow

/** Quick size guesses shown before a job starts. Smart mode replaces them with a measured value. */
object Estimator {
    /** Bits per pixel at 1080p30 that each codec needs for the given 0..100 quality. */
    fun bitsPerPixel(codec: VCodec, quality: Int): Double {
        val base = when (codec) {
            VCodec.H264 -> 0.085
            VCodec.HEVC -> 0.055
            VCodec.AV1 -> 0.042
            VCodec.VP9 -> 0.058
            VCodec.VP8 -> 0.10
            VCodec.PRORES -> 2.0
            else -> 0.16
        }
        return base * 2.0.pow((quality - 60) / 16.0)
    }

    /**
     * Larger pictures need fewer bits per pixel, so the value is scaled by resolution. The result never
     * exceeds what the source itself uses by much, because an encoder cannot invent detail.
     */
    fun videoKbps(codec: VCodec, quality: Int, w: Int, h: Int, fps: Double, sourceKbps: Long, sourcePixelsPerSec: Double): Int {
        val pps = w.toDouble() * h * fps
        val scale = (1920.0 * 1080 / (w.toDouble() * h).coerceAtLeast(1.0)).pow(0.25).coerceIn(0.6, 1.8)
        val wanted = pps * bitsPerPixel(codec, quality) * scale / 1000
        val ceiling = if (sourceKbps > 0 && sourcePixelsPerSec > 0) sourceKbps * (pps / sourcePixelsPerSec).pow(0.75) * 1.15 else Double.MAX_VALUE
        return min(wanted, ceiling).toInt().coerceAtLeast(40)
    }
}
