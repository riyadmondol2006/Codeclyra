package com.riyadm.codeclyra.engine

import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.os.Build
import com.riyadm.codeclyra.media.VCodec

object DeviceCaps {
    /** Fast enough for every chip. The highest possible number overflows on some of them, and Android 8.0 and older run slower with it. */
    private const val FULL_SPEED = 1000

    val caps: Caps by lazy { Caps(hardware(), decoders(), if (Build.VERSION.SDK_INT >= 27) FULL_SPEED else 0) }

    private fun isHardware(info: MediaCodecInfo) = if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated && !info.isAlias
    else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")

    private fun decoders(): Map<String, HwDecoder> = runCatching {
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        mapOf("h264" to "video/avc", "hevc" to "video/hevc", "vp9" to "video/x-vnd.on2.vp9", "av1" to "video/av01").mapNotNull { (codec, mime) ->
            // ffmpeg asks Android for the format and gets the first match, so only that one counts.
            val info = all.firstOrNull { d -> d.supportedTypes.any { it.equals(mime, true) } }?.takeIf(::isHardware) ?: return@mapNotNull null
            // These describe their pictures wrongly. ffmpeg corrects that by the name of the chip, which it cannot ask for before Android 9.
            if (Build.VERSION.SDK_INT < 28 && (info.name.startsWith("OMX.SEC.avc.dec") || info.name.startsWith("OMX.Nvidia."))) return@mapNotNull null
            val caps = info.getCapabilitiesForType(mime)
            val vc = caps.videoCapabilities ?: return@mapNotNull null
            val ten = Build.VERSION.SDK_INT >= 33 && CodecCapabilities.COLOR_FormatYUVP010 in caps.colorFormats
            HwDecoder(codec, vc.supportedWidths.upper, vc.supportedHeights.upper, ten, info.getCapabilitiesForType(mime).maxSupportedInstances.coerceIn(1, 5))
        }.associateBy { it.codec }
    }.getOrDefault(emptyMap())

    private fun hardware(): Map<VCodec, HwEncoder> = runCatching {
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
        VCodec.entries.filter { it.hwEncoder != null && it.mime != null }.mapNotNull { c ->
            all.firstNotNullOfOrNull next@{ info ->
                if (info.supportedTypes.none { it.equals(c.mime, true) }) return@next null
                if (!isHardware(info)) return@next null
                val caps = info.getCapabilitiesForType(c.mime)
                val vc = caps.videoCapabilities ?: return@next null
                if (CodecCapabilities.COLOR_FormatYUV420SemiPlanar !in caps.colorFormats && CodecCapabilities.COLOR_FormatYUV420Flexible !in caps.colorFormats) return@next null
                val ten = 54 in caps.colorFormats && caps.profileLevels.any {
                    (c == VCodec.HEVC && it.profile == CodecProfileLevel.HEVCProfileMain10) || (c == VCodec.AV1 && it.profile == CodecProfileLevel.AV1ProfileMain10)
                }
                HwEncoder(c, info.name, vc.supportedWidths.upper, vc.supportedHeights.upper, maxOf(2, vc.widthAlignment), vc.bitrateRange.upper / 1000, ten)
            }
        }.associateBy { it.codec }
    }.getOrDefault(emptyMap())
}
