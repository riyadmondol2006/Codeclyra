package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.ACodec
import com.riyadm.codeclyra.media.AudioOpts
import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.Corner
import com.riyadm.codeclyra.media.EncoderPref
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
import com.riyadm.codeclyra.media.StreamInfo
import com.riyadm.codeclyra.media.SubMode
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.media.TrimOpts
import com.riyadm.codeclyra.media.VCodec
import com.riyadm.codeclyra.media.VideoOpts
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Turns a [JobSpec] into ffmpeg command lines. Has no Android dependencies. */
class Planner(
    private val spec: JobSpec,
    private val sources: List<Source>,
    private val caps: Caps,
    private val dir: File,
    private val tuning: Tuning = Tuning(),
    /** Files prepared by the runner: watermark picture, external subtitle, cover art. */
    private val assets: Assets = Assets(),
) {
    data class Assets(val watermark: File? = null, val subtitle: File? = null, val cover: File? = null)

    private val main get() = sources.first()
    /** Playing several kept parts backwards is not offered, so picture and sound both run forwards then. */
    private val v = if (spec.video.reverse && spec.trim.segments.size > 1) spec.video.copy(reverse = false) else spec.video
    private val a get() = spec.audio

    fun plan(): Plan = when (spec.tool) {
        Tool.MERGE_VIDEO -> if (sources.size < 2) throw PlanException(PlanException.Reason.NEED_TWO_FILES) else mergeVideo()
        Tool.MERGE_AUDIO -> if (sources.size < 2) throw PlanException(PlanException.Reason.NEED_TWO_FILES) else mergeAudio()
        Tool.GIF -> animation()
        Tool.FRAMES -> frames()
        Tool.SPLIT -> split()
        Tool.TAGS -> tags()
        Tool.REPAIR -> repair()
        Tool.COMMAND -> command()
        else -> if (spec.container.kind == Kind.AUDIO) audioFile() else videoFile()
    }

    // region ---- decisions shared with the UI ----

    val videoCodec: VCodec
        get() {
            val c = v.codec ?: spec.container.video.firstOrNull() ?: VCodec.H264
            if (c == VCodec.COPY) return c
            return if (c in spec.container.video) c else spec.container.video.first()
        }

    val audioCodec: ACodec
        get() {
            val c = a.codec ?: spec.container.audio.firstOrNull() ?: ACodec.AAC
            if (c == ACodec.NONE) return if (spec.container.kind == Kind.AUDIO) spec.container.audio.first() else c
            if (c == ACodec.COPY) return c
            return if (c in spec.container.audio) c else spec.container.audio.first()
        }

    /** Copy when asked to, or when the tool never needed to touch the picture. */
    private val wantsCopy get() = videoCodec == VCodec.COPY || (v.codec == null && (spec.tool == Tool.REPLACE_AUDIO || (spec.tool == Tool.SUBTITLES && v.burnSubtitle == -1)))

    /** True when the picture will be carried over untouched. */
    fun copiesVideo(info: MediaInfo = main.info): Boolean = when {
        spec.container.video.isEmpty() -> false
        spec.tool == Tool.MERGE_VIDEO -> spec.merge.lossless && spec.merge.mode == MergeMode.SEQUENCE && canMergeLossless()
        spec.trim.lossless && spec.trim.segments.isNotEmpty() || spec.tool == Tool.SPLIT && spec.trim.lossless -> !needsVideoFilters(info)
        else -> spec.tool in setOf(Tool.TAGS, Tool.REPAIR) || (wantsCopy && canCopyVideo(info) && spec.trim.segments.isEmpty())
    }

    private fun canCopyVideo(info: MediaInfo): Boolean {
        val s = info.video ?: return false
        return !tuning.forceReencode && s.codec in spec.container.copyVideo && !needsVideoFilters(info)
    }

    private fun canCopyAudio(s: StreamInfo): Boolean = !tuning.forceReencode && s.codec in spec.container.copyAudio && !needsAudioFilters() &&
        // Copied sound can only be cut between its blocks, almost a tenth of a second long. Without loss there is no reason to accept that.
        !(audioCodec.lossless && isLossless(s) && spec.trim.segments.isNotEmpty() && !spec.trim.lossless)

    private fun isLossless(s: StreamInfo) = s.codec.startsWith("pcm_") || ACodec.entries.any { it.lossless && it.probe == s.codec }

    private fun needsVideoFilters(info: MediaInfo): Boolean = v.shortSide > 0 || v.customWidth > 0 || v.customHeight > 0 || v.fps > 0 ||
        v.rotate != 0 || v.flipH || v.flipV || v.crop?.isFull == false || v.aspectW > 0 || v.playbackSpeed != 1f || v.reverse ||
        v.brightness != 0f || v.contrast != 1f || v.saturation != 1f || v.denoise || v.sharpen || v.deinterlace || v.stabilize > 0 ||
        v.watermark != null || v.burnSubtitle != -1 || v.fadeInMs > 0 || v.fadeOutMs > 0 ||
        (v.hdr == HdrMode.TO_SDR && info.video?.hdr != Hdr.NONE)

    private fun needsAudioFilters() = a.volume != 100 || a.normalize || a.denoise > 0 || a.trimSilence || a.fadeInMs > 0 || a.fadeOutMs > 0 ||
        v.playbackSpeed != 1f || v.reverse || a.sampleRate > 0 || a.channels > 0

    fun hardware(codec: VCodec, w: Int, h: Int, tenBit: Boolean): HwEncoder? {
        if (tuning.forceSoftware || v.encoder == EncoderPref.SOFTWARE) return null
        // A target size needs two passes to be accurate, which hardware encoders do not have.
        if (v.rate == RateMode.TARGET_SIZE && v.encoder == EncoderPref.AUTO) return null
        // Chips may quietly ignore a lower profile, and then the old player it was chosen for still fails.
        if (codec == VCodec.H264 && v.h264 != H264Profile.HIGH && v.encoder == EncoderPref.AUTO) return null
        val hw = caps.hardware[codec] ?: return null
        return hw.takeIf { it.fits(w, h) && (!tenBit || it.tenBit) }
    }

    /**
     * Options that let the phone's decoder chip read the source, to be placed before its `-i`. The pictures are
     * identical to those of the software decoder; it is faster and leaves the processor free for the encoder.
     */
    private fun decoder(info: MediaInfo, together: Int = 1): List<String> {
        val s = info.video ?: return emptyList()
        if (tuning.softwareDecoding || tuning.forceSoftware) return emptyList()
        val hw = caps.decoders[s.codec] ?: return emptyList()
        // Started between two keyframes, a chip shows broken pictures where the software decoder waits. In these formats a cut always starts at one.
        if (info.format.split(',').none { it in INDEXED }) return emptyList()
        val readable = s.pixFmt == "yuv420p" || s.pixFmt == "yuvj420p" || (s.pixFmt == "yuv420p10le" && hw.tenBit && s.codec != "h264")
        // Small pictures are decoded faster than the chip can be started.
        if (!readable || together > hw.instances || s.interlaced || s.width * s.height < 1280 * 720 || !hw.fits(s.width, s.height)) return emptyList()
        // HDR10 stores its brightness values between the pictures, and only the software decoder hands them on.
        val codec = videoCodec.takeIf { it != VCodec.COPY } ?: spec.container.video.firstOrNull()
        if (s.transfer == "smpte2084" && codec != null && keepsHdr(info, codec)) return emptyList()
        return buildList {
            // Without -xerror a chip that gives up halfway would leave a video that ends too early.
            add("-xerror"); addAll(listOf("-c:${s.index}", s.codec + HW_DECODER))
            if (caps.operatingRate > 0) addAll(listOf("-operating_rate:${s.index}", "${caps.operatingRate}"))
        }
    }

    /** [decoder] for a sample taken from the source in [together] places at once. */
    internal fun sampleDecoder(together: Int) = decoder(main.info, together)

    /** 10-bit output: always for HDR, otherwise when asked for or when the source already is 10-bit. */
    private fun tenBit(info: MediaInfo, codec: VCodec): Boolean {
        val s = info.video ?: return false
        if (codec !in setOf(VCodec.HEVC, VCodec.AV1, VCodec.VP9)) return false
        if (s.hdr != Hdr.NONE && keepsHdr(info, codec)) return true
        return v.tenBit ?: (s.bitDepth > 8 && s.hdr == Hdr.NONE)
    }

    private fun keepsHdr(info: MediaInfo, codec: VCodec): Boolean =
        info.video?.hdr != Hdr.NONE && v.hdr == HdrMode.KEEP && codec in setOf(VCodec.HEVC, VCodec.AV1, VCodec.VP9)

    // endregion

    // region ---- geometry ----

    data class Size(val w: Int, val h: Int)

    private fun even(x: Double, align: Int = 2) = max(align, (x / align).roundToInt() * align)

    /** Size of the picture after crop, rotation, aspect ratio and scaling. */
    fun outputSize(info: MediaInfo = main.info): Size {
        val s = info.video ?: return Size(0, 0)
        var w = s.displayWidth.toDouble()
        var h = s.displayHeight.toDouble()
        v.crop?.takeIf { !it.isFull }?.let { w *= (it.right - it.left); h *= (it.bottom - it.top) }
        if (v.rotate % 180 != 0) w = h.also { h = w }
        if (v.aspectW > 0 && v.aspectH > 0) {
            val r = v.aspectW.toDouble() / v.aspectH
            when (v.fit) {
                FitMode.CROP -> if (w / h > r) w = h * r else h = w / r
                FitMode.PAD, FitMode.BLUR -> if (w / h > r) h = w / r else w = h * r
                FitMode.STRETCH -> { val area = w * h; w = sqrt(area * r); h = w / r }
            }
        }
        when {
            v.customWidth > 0 && v.customHeight > 0 -> { w = v.customWidth.toDouble(); h = v.customHeight.toDouble() }
            v.customWidth > 0 -> { h *= v.customWidth / w; w = v.customWidth.toDouble() }
            v.customHeight > 0 -> { w *= v.customHeight / h; h = v.customHeight.toDouble() }
            v.shortSide > 0 -> { val k = v.shortSide / min(w, h); w *= k; h *= k }
        }
        return Size(even(w), even(h))
    }

    /** H.263 only exists in a few fixed sizes, so the picture is fitted into the nearest one. */
    private fun fixedSize(codec: VCodec, s: Size): Size = if (codec != VCodec.H263) s
    else listOf(Size(176, 144), Size(352, 288), Size(704, 576)).let { all -> all.firstOrNull { it.w >= s.w && it.h >= s.h } ?: all.last() }

    // endregion

    // region ---- filters ----

    private fun n(x: Double) = String.format(Locale.ROOT, "%.4f", x).trimEnd('0').trimEnd('.')
    private fun sec(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

    private fun videoFilters(info: MediaInfo, codec: VCodec, outMs: Long, size: Size = outputSize(info)): List<String> {
        val s = info.video ?: return emptyList()
        val f = mutableListOf<String>()
        if (v.deinterlace) f += "bwdif=mode=send_frame"
        v.crop?.takeIf { !it.isFull }?.let { c ->
            val w = even(s.displayWidth * (c.right - c.left).toDouble()).coerceAtMost(s.displayWidth and 1.inv())
            val h = even(s.displayHeight * (c.bottom - c.top).toDouble()).coerceAtMost(s.displayHeight and 1.inv())
            // Autorotation has already happened here, but pixels may still be non-square.
            val sx = if (s.rotation % 180 == 0) s.sar else 1.0
            val sy = if (s.rotation % 180 != 0) s.sar else 1.0
            f += "crop=${even(w / sx)}:${even(h / sy)}:${(s.displayWidth * c.left / sx).roundToInt() and 1.inv()}:${(s.displayHeight * c.top / sy).roundToInt() and 1.inv()}"
        }
        if (v.stabilize > 0) f += "vidstabtransform=input=${filterPath(File(dir, "motion.trf"))}:smoothing=${v.stabilize}:zoom=0:optzoom=1:interpol=bicubic,unsharp=5:5:0.6:3:3:0.3"
        when (v.rotate) {
            90 -> f += "transpose=1"
            180 -> f += "hflip,vflip"
            270 -> f += "transpose=2"
        }
        if (v.flipH) f += "hflip"
        if (v.flipV) f += "vflip"

        val fitting = v.aspectW > 0 && v.aspectH > 0
        val natural = Planner.even2(if (v.rotate % 180 != 0) Size(s.displayHeight, s.displayWidth) else Size(s.displayWidth, s.displayHeight))
        val resizes = size != natural || s.sar != 1.0 || v.crop?.isFull == false || s.width % 2 != 0 || s.height % 2 != 0
        if (fitting) {
            when (v.fit) {
                FitMode.PAD -> f += "scale=${size.w}:${size.h}:force_original_aspect_ratio=decrease:force_divisible_by=2:flags=lanczos,pad=${size.w}:${size.h}:(ow-iw)/2:(oh-ih)/2"
                FitMode.CROP -> f += "scale=${size.w}:${size.h}:force_original_aspect_ratio=increase:flags=lanczos,crop=${size.w}:${size.h}"
                FitMode.STRETCH -> f += "scale=${size.w}:${size.h}:flags=lanczos"
                FitMode.BLUR -> f += "split[fitbg][fitfg];[fitbg]scale=${max(2, size.w / 8 * 2)}:${max(2, size.h / 8 * 2)}:force_original_aspect_ratio=increase,crop=${max(2, size.w / 8 * 2)}:${max(2, size.h / 8 * 2)},gblur=sigma=12,eq=brightness=-0.08,scale=${size.w}:${size.h}[fitbg2];" +
                    "[fitfg]scale=${size.w}:${size.h}:force_original_aspect_ratio=decrease:force_divisible_by=2:flags=lanczos[fitfg2];[fitbg2][fitfg2]overlay=(W-w)/2:(H-h)/2"
            }
            f += "setsar=1"
        } else if (resizes) {
            f += "scale=${size.w}:${size.h}:flags=lanczos"
            f += "setsar=1"
        }
        fixedSize(codec, size).takeIf { it != size }?.let { f += "scale=${it.w}:${it.h}:force_original_aspect_ratio=decrease:force_divisible_by=2,pad=${it.w}:${it.h}:(ow-iw)/2:(oh-ih)/2,setsar=1" }
        val tone = s.hdr != Hdr.NONE && !keepsHdr(info, codec)
        if (tone) f += toneMap(s)
        if (v.denoise) f += "hqdn3d=3:2:5:4"
        if (v.brightness != 0f || v.contrast != 1f || v.saturation != 1f)
            f += "eq=brightness=${n(v.brightness.toDouble())}:contrast=${n(v.contrast.toDouble())}:saturation=${n(v.saturation.toDouble())}"
        if (v.sharpen) f += "unsharp=5:5:0.8:3:3:0.4"
        if (v.playbackSpeed != 1f) f += "setpts=PTS/${n(v.playbackSpeed.toDouble())}"
        if (v.fps > 0) f += if (v.smoothSlowMotion) "framerate=fps=${n(v.fps)}" else "fps=${n(v.fps)}"
        else if (v.playbackSpeed > 1f && s.fps > 0) f += "fps=${n(s.fps)}"
        steadyFps(codec, outFps(info)).takeIf { it != outFps(info) }?.let { f += "fps=${n(it)}" }
        assets.subtitle?.takeIf { v.burnSubtitle != -1 }?.let { f += "subtitles=filename=${filterPath(it)}" }
        v.watermark?.let { w ->
            val m = (min(size.w, size.h) * 0.03).roundToInt()
            assets.watermark?.let { img ->
                val (x, y) = position(w.corner, m)
                // Text arrives as a picture as well, drawn by Android, so every script and emoji works.
                val lines = w.text.trim().lines().size
                val scale = if (w.imageUri != null) "${even(size.w * w.size.toDouble())}:-2" else "-2:${even((size.h * w.size * 0.32 * lines).coerceIn(14.0, size.h * 0.9))}"
                f += "null[wmbase];movie=${filterPath(img)},scale=$scale:flags=lanczos,format=rgba,colorchannelmixer=aa=${n(w.opacity.toDouble())}[wm];[wmbase][wm]overlay=$x:$y"
            }
        }
        if (!v.reverse) f += videoFades(outMs)
        return f
    }

    /** MPEG-1 knows no frame rate below 23.976, so slower video repeats its pictures, evenly where that is possible. */
    private fun steadyFps(codec: VCodec, fps: Double): Double = if (codec != VCodec.MPEG1 || fps > 23.9) fps else listOf(24.0, 25.0, 30.0).firstOrNull { it % fps == 0.0 } ?: 25.0

    private fun videoFades(outMs: Long): List<String> = buildList {
        if (v.fadeInMs > 0) add("fade=t=in:st=0:d=${sec(v.fadeInMs.toLong())}")
        if (v.fadeOutMs > 0 && outMs > v.fadeOutMs) add("fade=t=out:st=${sec(outMs - v.fadeOutMs)}:d=${sec(v.fadeOutMs.toLong())}")
    }

    private fun position(c: Corner, m: Int): Pair<String, String> = when (c) {
        Corner.TOP_LEFT -> "$m" to "$m"
        Corner.TOP_RIGHT -> "W-w-$m" to "$m"
        Corner.CENTER -> "(W-w)/2" to "(H-h)/2"
        Corner.BOTTOM_LEFT -> "$m" to "H-h-$m"
        Corner.BOTTOM_RIGHT -> "W-w-$m" to "H-h-$m"
    }

    /** HDR to SDR done in linear light, so highlights keep detail instead of looking washed out. */
    private fun toneMap(s: StreamInfo): String {
        val tin = if (s.transfer == "smpte2084") "smpte2084" else "arib-std-b67"
        return "zscale=tin=$tin:min=bt2020nc:pin=bt2020:rin=tv:t=linear:npl=${if (tin == "smpte2084") 203 else 100},format=gbrpf32le,zscale=p=bt709," +
            "tonemap=tonemap=mobius:desat=0,zscale=t=bt709:m=bt709:r=tv:p=bt709,format=yuv420p"
    }

    private fun audioFilters(outMs: Long, gain: Int = a.volume, fades: Boolean = true): List<String> {
        val f = mutableListOf<String>()
        if (v.reverse) f += "areverse"
        if (v.playbackSpeed != 1f) f += tempo(v.playbackSpeed.toDouble(), a.keepPitch)
        if (a.denoise > 0) f += "highpass=f=70,afftdn=nr=${listOf(0, 10, 18, 28)[a.denoise.coerceIn(0, 3)]}:nf=-${listOf(0, 50, 42, 35)[a.denoise.coerceIn(0, 3)]}:tn=1"
        if (a.trimSilence) f += "silenceremove=start_periods=1:start_threshold=-50dB:stop_periods=-1:stop_duration=0.6:stop_threshold=-50dB"
        if (a.normalize) f += "loudnorm=I=-16:TP=-1.5:LRA=11,aresample=48000"
        if (gain != 100) f += "volume=${n(gain / 100.0)}"
        if (gain > 100 && !a.normalize) f += "alimiter=limit=0.97:level=false"
        if (fades && a.fadeInMs > 0) f += "afade=t=in:st=0:d=${sec(a.fadeInMs.toLong())}"
        if (fades && a.fadeOutMs > 0 && outMs > a.fadeOutMs) f += "afade=t=out:st=${sec(outMs - a.fadeOutMs)}:d=${sec(a.fadeOutMs.toLong())}"
        return f
    }

    private fun tempo(speed: Double, keepPitch: Boolean): String {
        if (!keepPitch) return "aresample=48000,asetrate=${(48000 * speed).roundToInt()},aresample=48000"
        val parts = mutableListOf<String>()
        var r = speed
        while (r > 2.0) { parts += "atempo=2"; r /= 2 }
        while (r < 0.5) { parts += "atempo=0.5"; r /= 0.5 }
        parts += "atempo=${n(r)}"
        return parts.joinToString(",")
    }

    // endregion

    // region ---- encoder arguments ----

    private data class VideoArgs(val args: List<String>, val hw: Boolean, val twoPass: Boolean, val tenBit: Boolean)

    private fun estimatedKbps(info: MediaInfo, codec: VCodec, size: Size, fps: Double): Int {
        val s = info.video ?: return 2000
        return Estimator.videoKbps(codec, v.quality, size.w, size.h, fps, info.videoBitrate / 1000, s.displayWidth.toDouble() * s.displayHeight * s.fps)
    }

    /** Size guess for the finished file; null when it cannot be known before running. */
    fun estimateBytes(): Long? = runCatching {
        val info = main.info
        val outMs = (if (spec.tool in setOf(Tool.MERGE_VIDEO, Tool.MERGE_AUDIO)) sources.sumOf { it.part.lengthMs } else keepSegments(spec.trim, info.durationMs).sumOf { it.lengthMs }).let { (it / v.playbackSpeed).roundToLong() }
        if (spec.container.kind == Kind.AUDIO) {
            val s = info.audio ?: return null
            if (audioCodec.lossless) {
                val ch = if (a.channels > 0) a.channels else s.channels
                val rate = if (a.sampleRate > 0) a.sampleRate else s.sampleRate
                return (rate.toLong() * ch * 2 * outMs / 1000 * if (audioCodec == ACodec.PCM) 1.0 else 0.6).toLong()
            }
            return audioKbpsTotal(outMs).coerceAtLeast(audioKbps(s)) * outMs / 8
        }
        if (v.rate == RateMode.TARGET_SIZE && videoCodec != VCodec.COPY) return v.targetBytes
        if (copiesVideo(info)) {
            if (spec.tool == Tool.MERGE_VIDEO) return sources.sumOf { it.info.sizeBytes }
            return if (info.durationMs > 0) (info.sizeBytes.toDouble() * outMs / info.durationMs).toLong() else info.sizeBytes
        }
        val codec = if (videoCodec == VCodec.COPY) spec.container.video.first() else videoCodec
        val size = outputSize(info)
        val kbps = if (v.rate == RateMode.BITRATE) v.bitrateKbps else estimatedKbps(info, codec, size, outFps(info))
        (kbps + audioKbpsTotal(outMs)) * outMs / 8
    }.getOrNull()

    private fun outFps(info: MediaInfo): Double = (if (v.fps > 0) v.fps else (info.video?.fps ?: 30.0).takeIf { it > 0 } ?: 30.0)

    private fun audioKbpsTotal(outMs: Long): Int {
        val tracks = selectedAudio(main.info).size + spec.tracks.externalAudio.size
        if (tracks == 0 || audioCodec == ACodec.NONE) return 0
        val own = selectedAudio(main.info).sumOf { s -> if (copiesAudio(s)) (s.bitrate / 1000).toInt().takeIf { it > 0 } ?: 256 else audioKbps(s) }
        return max(own + spec.tracks.externalAudio.size * audioKbps(null), 1)
    }

    private fun audioKbps(s: StreamInfo?): Int {
        if (a.bitrateKbps in audioCodec.bitrates) return accepted(audioCodec, a.bitrateKbps, s)
        val base = audioCodec.defaultBitrate
        val ch = if (a.channels > 0) a.channels else s?.channels ?: 2
        val wanted = when {
            ch == 1 -> base * 0.6
            ch > 2 && audioCodec.maxChannels > 2 -> base * 2.2
            else -> base.toDouble()
        }
        val rates = audioCodec.bitrates.ifEmpty { return wanted.roundToInt() }
        val pick = rates.minBy { abs(it - wanted) }
        // More bits than the source had only make the file larger; a little headroom covers the second encode.
        val source = (s?.bitrate ?: 0) / 1000.0
        val enough = if (source > 0) rates.firstOrNull { it >= source * 1.15 } else null
        return accepted(audioCodec, if (enough != null) min(pick, enough) else pick, s)
    }

    /** The nearest bitrate the encoder takes: several refuse to start when it does not suit the sample rate and channels. */
    private fun accepted(c: ACodec, kbps: Int, s: StreamInfo?): Int {
        val rate = min(sampleRate(c).takeIf { it > 0 } ?: s?.sampleRate?.takeIf { it > 0 } ?: 48000, c.sampleRates.max())
        val ch = (if (a.channels > 0) a.channels else s?.channels?.takeIf { it > 0 } ?: 2).coerceAtMost(c.maxChannels)
        return when (c) {
            ACodec.OPUS -> min(kbps, 256 * ch)
            ACodec.MP2 -> if (rate < 32000) min(kbps, 160) else if (ch == 1) min(kbps, 192) else kbps
            ACodec.VORBIS -> {
                val (low, high) = when {
                    rate < 9000 -> 8 to 32
                    rate < 15000 -> 12 to 44
                    rate < 26000 -> 16 to 86
                    rate < 40000 -> 30 to 190
                    else -> (if (ch == 2) 23 else if (ch == 6) 14 else 32) to 240
                }
                kbps.coerceIn(low * ch, high * ch)
            }
            else -> kbps
        }
    }

    /** The chosen sample rate; 0 when none was chosen or the encoder does not know it. */
    private fun sampleRate(c: ACodec): Int = a.sampleRate.takeIf { it in c.sampleRates } ?: 0

    fun targetVideoKbps(outMs: Long): Int {
        val total = v.targetBytes * 8.0 / max(1L, outMs) // bits per ms == kbit/s
        val overhead = 0.985 // container headers and index
        val k = (total * overhead - audioKbpsTotal(outMs)).roundToInt()
        if (k < 30) throw PlanException(PlanException.Reason.TOO_SMALL_TARGET)
        return k
    }

    fun crfFor(codec: VCodec, quality: Int): Int {
        val s = codec.scale ?: return 23
        return (s.worst + (s.best - s.worst) * (quality.coerceIn(0, 100) / 100.0)).roundToInt()
    }

    private fun videoArgs(info: MediaInfo, codec: VCodec, size: Size, outMs: Long): VideoArgs {
        val ten = tenBit(info, codec)
        val hw = hardware(codec, size.w, size.h, ten)
        val fps = outFps(info)
        val rate = v.rate
        val out = mutableListOf<String>()
        var two = false
        if (hw != null) {
            val kbps = (tuning.videoKbps ?: when (rate) {
                RateMode.BITRATE -> v.bitrateKbps
                RateMode.TARGET_SIZE -> targetVideoKbps(outMs)
                else -> estimatedKbps(info, codec, size, fps)
            }).coerceIn(80, hw.maxKbps)
            out += listOf("-c:v", codec.hwEncoder!!, "-codec_name", hw.name, "-b:v", "${kbps}k", "-bitrate_mode", if (rate == RateMode.TARGET_SIZE) "cbr" else "vbr", "-g", "${(fps * 4).roundToInt().coerceIn(24, 300)}")
            if (caps.operatingRate > 0) out += listOf("-operating_rate", "${caps.operatingRate}")
            if (codec == VCodec.HEVC && ten) out += listOf("-profile:v", "main10")
            if (codec == VCodec.H264 && v.h264 != H264Profile.HIGH) out += listOf("-profile:v", v.h264.arg)
            out += listOf("-pix_fmt", if (ten) "p010le" else "nv12")
        } else {
            val bitrate = tuning.videoKbps ?: when (rate) {
                RateMode.BITRATE -> v.bitrateKbps
                RateMode.TARGET_SIZE -> targetVideoKbps(outMs)
                else -> null
            }
            two = rate == RateMode.TARGET_SIZE && codec.twoPass
            val q = tuning.quality ?: crfFor(codec, v.quality)
            out += listOf("-c:v", codec.encoder!!)
            when (codec) {
                VCodec.H264 -> {
                    out += listOf("-preset", v.speed.x26x, "-profile:v", v.h264.arg, "-aq-mode", "3")
                    v.h264.level?.let { out += listOf("-level", it) }
                    out += if (bitrate != null) listOf("-b:v", "${bitrate}k") else listOf("-crf", "$q")
                }
                VCodec.HEVC -> {
                    out += listOf("-preset", v.speed.x26x)
                    out += if (bitrate != null) listOf("-b:v", "${bitrate}k") else listOf("-crf", "$q")
                    out += listOf("-x265-params", "log-level=error:aq-mode=3" + if (info.video?.hdr == Hdr.HLG && ten) ":atc-sei=18" else "")
                }
                VCodec.AV1 -> {
                    out += listOf("-preset", "${v.speed.svt}", "-g", "${(fps * 8).roundToInt().coerceIn(48, 480)}", "-svtav1-params", "tune=0")
                    out += if (bitrate != null) listOf("-b:v", "${bitrate}k") else listOf("-crf", "$q")
                }
                VCodec.VP9 -> {
                    out += listOf("-deadline", "good", "-cpu-used", "${v.speed.vp9}", "-row-mt", "1", "-tile-columns", "2", "-frame-parallel", "0", "-g", "${(fps * 8).roundToInt().coerceIn(48, 480)}")
                    out += if (bitrate != null) listOf("-b:v", "${bitrate}k") else listOf("-crf", "$q", "-b:v", "0")
                }
                VCodec.VP8 -> {
                    out += listOf("-deadline", "good", "-cpu-used", "${v.speed.vp9}", "-auto-alt-ref", "1", "-lag-in-frames", "16")
                    // VP8 treats -b:v as the ceiling in quality mode.
                    val cap = (size.w.toDouble() * size.h * fps * 0.25 / 1000).roundToInt().coerceAtLeast(400)
                    out += if (bitrate != null) listOf("-b:v", "${bitrate}k") else listOf("-crf", "$q", "-b:v", "${cap}k")
                }
                VCodec.PRORES -> out += listOf("-profile:v", "2", "-vendor", "apl0", "-q:v", "$q")
                else -> {
                    out += if (bitrate != null) listOf("-b:v", "${bitrate}k") else listOf("-q:v", "$q")
                    if (codec == VCodec.XVID || codec == VCodec.DIVX) out += listOf("-vtag", codec.name)
                    if (codec == VCodec.MPEG4 || codec == VCodec.XVID || codec == VCodec.DIVX || codec == VCodec.MPEG2) out += listOf("-bf", "2")
                    out += listOf("-g", "${fps.roundToInt().coerceIn(12, 60)}")
                    // MPEG-1/2 macroblock rows allow the frame to be split over all cores.
                    if (codec == VCodec.MPEG2 && (spec.container == Container.VOB || spec.container.muxer == "mpeg")) out += listOf("-maxrate", "9000k", "-bufsize", "1835k")
                }
            }
            out += listOf("-pix_fmt", when {
                codec == VCodec.PRORES -> "yuv422p10le"
                ten || (codec == VCodec.AV1 && v.tenBit != false) -> "yuv420p10le"
                else -> "yuv420p"
            })
        }
        if (keepsHdr(info, codec)) {
            val s = info.video!!
            out += listOf("-color_primaries", s.primaries.ifEmpty { "bt2020" }, "-color_trc", s.transfer, "-colorspace", s.colorSpace.ifEmpty { "bt2020nc" }, "-color_range", "tv")
        } else if (info.video?.hdr != Hdr.NONE) {
            out += listOf("-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709", "-color_range", "tv")
        }
        if (codec == VCodec.HEVC) out += adapted(codec.probe)
        // Otherwise the encoder rounds frame times to the original frame rate, and slow motion judders.
        // For irregular video that rounding even puts two pictures on one place, and one of them is lost. Old codecs know only fixed rates.
        if ((v.playbackSpeed < 1f || info.video?.let(::uneven) == true) && v.fps <= 0 && codec in EXACT_TIMES) out += listOf("-enc_time_base:v", "demux")
        return VideoArgs(out, hw != null, two, ten)
    }

    /** Whether pictures come at irregular times. Some files give only the average, which is then none of the usual rates. */
    private fun uneven(s: StreamInfo) = s.variableFps || (s.fps > 0 && USUAL_RATES.none { abs(it - s.fps) < it * 0.0004 })

    /** What finished H.264 and HEVC need to be understood in another file type; [codec] is the name ffprobe uses. */
    private fun adapted(codec: String?): List<String> = when {
        codec == "hevc" && spec.container.isMov -> listOf("-tag:v", "hvc1")
        codec == "hevc" && spec.container == Container.AVI -> listOf("-tag:v", "HEVC")
        codec == "h264" && spec.container == Container.AVI -> listOf("-bsf:v", "h264_mp4toannexb")
        else -> emptyList()
    }

    /** Sound that fits the file type and needs no change is carried over untouched. */
    private fun copiesAudio(s: StreamInfo?): Boolean = s != null && canCopyAudio(s) && (audioCodec == ACodec.COPY ||
        (a.codec == null && a.bitrateKbps == 0 && !a.vbr && spec.tool !in setOf(Tool.CONVERT_AUDIO, Tool.EXTRACT_AUDIO)))

    private fun audioArgs(streams: List<StreamInfo?>): List<String> {
        val out = mutableListOf<String>()
        streams.forEachIndexed { i, s ->
            if (copiesAudio(s)) {
                out += listOf("-c:a:$i", "copy")
            } else {
                val c = if (audioCodec == ACodec.COPY) spec.container.audio.first() else audioCodec
                // The same kind of samples as before, for example 24 bits.
                out += listOf("-c:a:$i", s?.codec?.takeIf { c == ACodec.PCM && a.codec == null && it.startsWith("pcm_") && it in spec.container.copyAudio } ?: c.encoder!!)
                if (!c.lossless) {
                    val vbr = c.vbr
                    if (a.vbr && vbr != null) out += listOf("-q:a:$i", n(vbr.worst + (vbr.best - vbr.worst) * a.vbrQuality / 100.0))
                    else out += listOf("-b:a:$i", "${if (audioCodec == ACodec.COPY) accepted(c, c.defaultBitrate, s) else audioKbps(s)}k")
                    if (c == ACodec.OPUS) out += listOf("-vbr:a:$i", if (a.vbr) "on" else "constrained")
                    // libopus refuses unusual surround layouts unless told to map them.
                    if (c == ACodec.OPUS && (s?.channels ?: 2) > 2) out += listOf("-mapping_family:a:$i", "1")
                }
                if (sampleRate(c) > 0) out += listOf("-ar:a:$i", "${sampleRate(c)}")
                else if (c == ACodec.VORBIS && (s?.sampleRate ?: 0) > 48000) out += listOf("-ar:a:$i", "48000")
                else if (spec.container == Container.FLV && c == ACodec.MP3) out += listOf("-ar:a:$i", "44100")
                val ch = if (a.channels > 0) a.channels else 0
                if (ch in 1..c.maxChannels) out += listOf("-ac:a:$i", "$ch")
            }
        }
        return out
    }

    private fun metadataArgs(fromInput: Int?): List<String> {
        val m = spec.meta
        val out = mutableListOf<String>()
        if (!m.keep || fromInput == null) {
            out += listOf("-map_metadata", "-1", "-map_chapters", "-1")
            if (!m.keep) out += listOf("-fflags", "+bitexact")
        } else {
            out += listOf("-map_metadata", "$fromInput", "-map_chapters", if (spec.trim.segments.isEmpty() && v.playbackSpeed == 1f && !v.reverse) "$fromInput" else "-1")
            val tags = main.info.tags
            val loc = tags["location"] ?: tags["com.apple.quicktime.location.ISO6709"]
            if (m.removeLocation) listOf("location", "location-eng", "com.apple.quicktime.location.ISO6709").forEach { out += listOf("-metadata", "$it=") }
            else if (loc != null && tags["location"] == null) out += listOf("-metadata", "location=$loc")
            val date = tags["creation_time"] ?: tags["com.apple.quicktime.creationdate"]
            if (date != null) out += listOf("-metadata", "creation_time=$date")
        }
        m.edits.forEach { (k, x) -> out += listOf("-metadata", "$k=$x") }
        return out
    }

    private fun muxArgs(): List<String> = buildList {
        // Statistics written by other muxers would be wrong for the new streams.
        if (spec.container.muxer == "matroska" || spec.container.muxer == "webm")
            listOf("BPS", "BPS-eng", "NUMBER_OF_FRAMES", "NUMBER_OF_FRAMES-eng", "NUMBER_OF_BYTES", "NUMBER_OF_BYTES-eng", "DURATION", "DURATION-eng").forEach { add("-metadata:s"); add("$it=") }
        if (spec.container.isMov) addAll(listOf("-movflags", "+faststart"))
        if (spec.container == Container.F4V) addAll(listOf("-strict", "-2"))
        if (spec.container == Container.MTS || spec.container == Container.M2TS) addAll(listOf("-mpegts_m2ts_mode", "1"))
        addAll(listOf("-max_muxing_queue_size", "4096", "-f", spec.container.muxer))
    }

    // endregion

    // region ---- used by the quality search ----

    /** The picture changes this job makes, without anything that depends on the position in the timeline. */
    fun sampleFilters(info: MediaInfo, codec: VCodec, sampleMs: Long): String {
        val calm = Planner(spec.copy(video = v.copy(fadeInMs = 0, fadeOutMs = 0, stabilize = 0, burnSubtitle = -1, watermark = null, reverse = false, playbackSpeed = 1f, smoothSlowMotion = false)), sources, caps, dir, tuning)
        return calm.videoFilters(info, codec, sampleMs).joinToString(",")
    }

    fun usesTenBit(info: MediaInfo, codec: VCodec) = tenBit(info, codec)

    fun sampleEncoder(info: MediaInfo, codec: VCodec, outMs: Long): List<String> = videoArgs(info, codec, outputSize(info), outMs).args

    fun audioBytes(outMs: Long): Long = audioKbpsTotal(outMs) * outMs / 8

    // endregion

    // region ---- single input video ----

    private fun selectedAudio(info: MediaInfo): List<StreamInfo> {
        if (audioCodec == ACodec.NONE) return emptyList()
        val picked = if (spec.tracks.allAudio) info.audios else spec.tracks.audio?.let { ids -> info.audios.filter { it.index in ids } } ?: listOfNotNull(info.audio)
        return if (spec.container.multiAudio) picked else picked.take(1)
    }

    private val out: String get() = File(dir, "out.${spec.container.ext}").absolutePath

    private fun videoFile(): Plan {
        val info = main.info
        val stream = info.video ?: throw PlanException(PlanException.Reason.NO_VIDEO)
        val keep = keepSegments(spec.trim, info.durationMs)
        val srcMs = keep.sumOf { it.lengthMs }
        val outMs = (srcMs / v.playbackSpeed).roundToLong()

        if (spec.trim.lossless && spec.trim.segments.isNotEmpty() && !needsVideoFilters(info) && !needsAudioFilters()) return losslessTrim(keep)
        if (spec.trim.separateFiles && keep.size > 1) return separateSegments(keep)

        val trimmed = spec.trim.segments.isNotEmpty()
        val copy = wantsCopy && canCopyVideo(info) && !trimmed
        val codec = if (videoCodec == VCodec.COPY) spec.container.video.first() else videoCodec
        val size = outputSize(info)
        val enc = if (copy) null else videoArgs(info, codec, size, outMs)

        if (keep.size > 1) return joinSegments(keep, codec, size, enc!!, outMs)

        val seg = keep.first()
        val seek = if (trimmed) listOf("-ss", sec(seg.startMs), "-t", sec(seg.lengthMs)) else emptyList()
        val steps = mutableListOf<Step>()

        // Subtitles that will be drawn need to exist as a file first.
        if (v.stabilize > 0) steps += Step(
            decoder(info) + seek + listOf("-i", input(0), "-map", "0:${stream.index}", "-vf", "vidstabdetect=shakiness=6:accuracy=12:result=${filterPath(File(dir, "motion.trf"))}", "-f", "null", "-"),
            listOf(main.ref), srcMs, 0.6f, Phase.ANALYSING,
        )

        val filters = if (copy) emptyList() else videoFilters(info, codec, outMs, size)
        if (v.reverse && !copy) return reversed(seg, filters, enc!!, codec, size, outMs)

        val audio = selectedAudio(info)
        val hasGlobalFilter = v.fadeInMs > 0 || v.fadeOutMs > 0 || v.stabilize > 0 || v.watermark != null || v.burnSubtitle != -1
        val chunked = enc != null && !enc.twoPass && !hasGlobalFilter && info.durationMs > 0 && outMs >= RESUME_MIN_MS && codec in CHUNK_CODECS && !v.smoothSlowMotion

        if (chunked) {
            val res = ResumableVideo(outMs, 1f, listOf(main.ref), CHUNK_SECONDS, steady = v.fps > 0 || (v.playbackSpeed > 1f && stream.fps > 0)) { from, run ->
                // Rounded up, or slow motion could start with the picture that is already done.
                val srcOffset = ceil(from * v.playbackSpeed.toDouble() - 0.01).toLong()
                val start = seg.startMs + srcOffset
                val len = seg.lengthMs - srcOffset
                buildList {
                    addAll(decoder(info))
                    addAll(keepStart(info, stream, start))
                    if (start > 0) addAll(listOf("-ss", sec(start)))
                    if (trimmed || from > 0) addAll(listOf("-t", sec(len)))
                    addAll(listOf("-i", input(0), "-map", "0:${stream.index}", "-an", "-sn", "-dn"))
                    // -t counts from the first picture, which comes a little after the start here, and would let one too many in at the end.
                    val vf = (if (from > 0) listOf("setpts=PTS+${sec(srcOffset)}/TB") else emptyList()) + (if (from > 0 && trimmed) listOf("trim=end=${sec(seg.lengthMs)}") else emptyList()) + filters
                    if (vf.isNotEmpty()) addAll(listOf("-vf", vf.joinToString(",")))
                    // With open GOPs some frames before a keyframe are stored after it and would end up in the wrong piece.
                    addAll(enc!!.args.map { it.replace("log-level=error", "log-level=error:open-gop=0") })
                    // The time in this expression counts from the start of each run.
                    addAll(listOf("-fps_mode", "vfr", "-force_key_frames", "expr:gte(t,n_forced*$CHUNK_SECONDS)", "-avoid_negative_ts", "disabled"))
                    addAll(listOf("-map_metadata", "-1", "-max_muxing_queue_size", "4096", "-f", "segment", "-segment_format", "matroska", "-segment_time_delta", "0.05"))
                    // A last piece of only a few frames has no usable length and would spoil the timing, so it joins the one before.
                    val cuts = generateSequence(CHUNK_SECONDS) { it + CHUNK_SECONDS }.takeWhile { from + it * 1000L < outMs - 1500 }.toList()
                    addAll(if (cuts.isEmpty()) listOf("-segment_time", "100000") else listOf("-segment_times", cuts.joinToString(",")))
                    addAll(listOf("-segment_list", File(dir, "run$run.csv").absolutePath, "-segment_list_type", "csv", File(dir, "run${run}_%05d.mkv").absolutePath))
                }
            }
            val finish = buildList {
                addAll(listOf("-f", "concat", "-safe", "0", "-i", File(dir, "chunks.ffconcat").absolutePath))
                addAll(keepStart(info, audio.minByOrNull { it.startsLateMs }, seg.startMs)); addAll(seek); addAll(listOf("-i", input(0)))
                addAll(externalInputs(1))
                addAll(listOf("-map", "0:v:0", "-c:v", "copy") + adapted(codec.probe))
                addAll(audioAndSubs(1, 2, info, audio, outMs, null))
                addAll(metadataArgs(1)); addAll(muxArgs()); add(out)
            }
            return Plan(steps + Step(finish, listOf(main.ref) + extraRefs(), outMs, 0.08f, Phase.FINISHING), res, spec.container, spec.container.ext, enc!!.hw, false, size.w, size.h, outMs)
        }

        val head = buildList {
            if (!copy) addAll(decoder(info))
            addAll(seek); addAll(listOf("-i", input(0)))
        }
        if (enc?.twoPass == true) {
            val log = File(dir, "pass").absolutePath
            steps += Step(head + listOf("-map", "0:${stream.index}") + vf(filters) + firstPass(enc.args) + listOf("-pass", "1", "-passlogfile", log, "-an", "-sn", "-dn", "-f", "null", "-"), listOf(main.ref), outMs, 0.7f, Phase.ANALYSING)
        }
        val args = buildList {
            addAll(head)
            addAll(externalInputs(1))
            addAll(listOf("-map", "0:${stream.index}"))
            if (copy) {
                addAll(listOf("-c:v", "copy"))
                addAll(adapted(stream.codec))
            } else {
                addAll(vf(filters)); addAll(enc!!.args)
                if (enc.twoPass) addAll(listOf("-pass", "2", "-passlogfile", File(dir, "pass").absolutePath))
            }
            addAll(audioAndSubs(0, 1, info, audio, outMs, null))
            addAll(metadataArgs(0)); addAll(muxArgs()); add(out)
        }
        steps += Step(args, listOf(main.ref) + extraRefs(), outMs)
        return Plan(steps, null, spec.container, spec.container.ext, enc?.hw == true, copy, size.w, size.h, outMs)
    }

    /**
     * When only [used] is read from an MPEG stream, ffmpeg moves it to the start, away from the streams it belongs to.
     * This moves it back. Not needed once reading starts [fromMs] a place where all streams run.
     */
    private fun keepStart(info: MediaInfo, used: StreamInfo?, fromMs: Long): List<String> {
        val late = (used?.startsLateMs ?: 0) - fromMs
        return if (late > 1 && info.format in setOf("mpegts", "mpeg")) listOf("-itsoffset", sec(late)) else emptyList()
    }

    /** Added sound and subtitles as inputs; [first] is the position of the first one among the opened files. */
    private fun externalInputs(first: Int): List<String> = buildList {
        val sounds = spec.tracks.externalAudio.size
        repeat(sounds) { i -> if (a.loopExternal) addAll(listOf("-stream_loop", "-1")); addAll(listOf("-i", input(first + i))) }
        spec.tracks.externalSubtitles.indices.forEach { i -> addAll(listOf("-i", input(first + sounds + i))) }
    }

    private fun extraRefs(): List<InputRef> =
        (spec.tracks.externalAudio.map { InputRef(it.uri, it.name, kind = Kind.AUDIO) } + spec.tracks.externalSubtitles.map { InputRef(it.uri, it.name) })

    private fun vf(f: List<String>) = if (f.isEmpty()) emptyList() else listOf("-vf", f.joinToString(","))

    /** The first pass only collects statistics, so it can use a quicker preset. */
    private fun firstPass(args: List<String>) = args.toMutableList().also { l ->
        val i = l.indexOf("-preset")
        if (i >= 0 && l[i + 1] in setOf("medium", "slow", "veryslow") && "libx264" in l) l[i + 1] = "fast"
    }

    /**
     * Maps audio and subtitles. [src] is the input index of the source file, [ext] the index of the first
     * external file. [mixed] is a ready audio label from a filter graph.
     */
    private fun audioAndSubs(src: Int, ext: Int, info: MediaInfo, audio: List<StreamInfo>, outMs: Long, mixed: String?): List<String> = buildList {
        val extA = spec.tracks.externalAudio
        val replaces = extA.isNotEmpty() && (spec.tracks.mixExternal || a.originalVolume == 0)
        if (audioCodec == ACodec.NONE && extA.isEmpty()) {
            add("-an")
        } else if (mixed != null) {
            addAll(listOf("-map", mixed)); addAll(audioArgs(listOf(null)))
        } else if (replaces) {
            // External sound mixed into, or instead of, the original.
            val orig = audio.firstOrNull().takeIf { a.originalVolume > 0 }
            val f = audioFilters(outMs, gain = a.externalVolume, fades = false)
            val fade = audioFilters(outMs, 100).filter { it.startsWith("afade") }
            val extChain = (listOf("aresample=48000") + f.filter { it.startsWith("volume") || it.startsWith("alimiter") }).joinToString(",")
            if (orig != null) {
                val o = audioFilters(outMs, gain = a.originalVolume, fades = false).ifEmpty { listOf("anull") }.joinToString(",")
                addAll(listOf("-filter_complex", "[$src:${orig.index}]aresample=48000,$o[a0];[$ext:a:0]$extChain[a1];[a0][a1]amix=inputs=2:duration=first:dropout_transition=0:normalize=0,${(fade + "alimiter=limit=0.97:level=false").joinToString(",")}[aout]"))
            } else {
                addAll(listOf("-filter_complex", "[$ext:a:0]${(listOf(extChain) + fade).joinToString(",")}[aout]"))
            }
            addAll(listOf("-map", "[aout]", "-t", sec(outMs)))
            addAll(audioArgs(listOf(null)))
        } else {
            val streams = audio
            streams.forEach { addAll(listOf("-map", "$src:${it.index}")) }
            val room = if (spec.container.multiAudio) extA else if (streams.isEmpty()) extA.take(1) else emptyList()
            room.indices.forEach { addAll(listOf("-map", "${ext + it}:a:0")) }
            val codecs = audioArgs(streams + room.map { null })
            val f = audioFilters(outMs)
            streams.indices.forEach { i -> if (f.isNotEmpty() && !(codecs.windowed(2).any { it == listOf("-c:a:$i", "copy") })) addAll(listOf("-filter:a:$i", f.joinToString(","))) }
            addAll(codecs)
            streams.forEachIndexed { i, s -> addAll(trackTags("a:$i", spec.tracks.languages[s.index], spec.tracks.titles[s.index])) }
            room.forEachIndexed { i, t ->
                val k = streams.size + i
                addAll(trackTags("a:$k", t.language.ifBlank { null }, t.title.ifBlank { null }))
            }
            if (streams.isEmpty() && room.isEmpty()) add("-an")
            if (room.isNotEmpty()) addAll(listOf("-t", sec(outMs)))
        }

        // Subtitles
        val mode = spec.container.subs
        val timeShifted = v.playbackSpeed != 1f || v.reverse || spec.trim.segments.size > 1
        if (mode == SubMode.NONE || timeShifted) { add("-sn"); return@buildList }
        var si = 0
        info.subtitles.filter { (spec.tracks.allSubtitles || it.index in spec.tracks.subtitles) && spec.container.holds(it) }.forEach { s ->
            val codec = when {
                s.bitmapSubtitle -> "copy"
                mode == SubMode.MOV_TEXT -> if (s.codec == "mov_text") "copy" else "mov_text"
                mode == SubMode.WEBVTT -> if (s.codec == "webvtt") "copy" else "webvtt"
                else -> if (s.codec == "mov_text") "srt" else "copy"
            }
            addAll(listOf("-map", "$src:${s.index}", "-c:s:$si", codec))
            addAll(trackTags("s:$si", spec.tracks.languages[s.index], spec.tracks.titles[s.index]))
            si++
        }
        if (spec.container.textSubs) spec.tracks.externalSubtitles.forEachIndexed { i, t ->
            addAll(listOf("-map", "${ext + extA.size + i}:s:0", "-c:s:$si", when (mode) { SubMode.MOV_TEXT -> "mov_text"; SubMode.WEBVTT -> "webvtt"; else -> if (t.name.endsWith(".ass", true) || t.name.endsWith(".ssa", true)) "ass" else "srt" }))
            addAll(trackTags("s:$si", t.language.ifBlank { null }, t.title.ifBlank { null }))
            si++
        }
        if (si == 0) add("-sn")
        add("-dn")
    }

    /** MP4 has no place for the title of a track, and players show its handler name instead. */
    private fun trackTags(track: String, language: String?, title: String?): List<String> = buildList {
        if (language != null) { add("-metadata:s:$track"); add("language=${language.ifBlank { "und" }}") }
        if (title != null) (if (spec.container.isMov) listOf("title", "handler_name") else listOf("title")).forEach { add("-metadata:s:$track"); add("$it=$title") }
    }

    /** Several kept parts played back to back. Each part is its own seeked input, so nothing in between is decoded. */
    private fun joinSegments(keep: List<Segment>, codec: VCodec, size: Size, enc: VideoArgs, outMs: Long): Plan {
        val info = main.info
        val stream = info.video!!
        val audio = selectedAudio(info).take(1)
        val g = StringBuilder()
        keep.indices.forEach { i ->
            g.append("[$i:${stream.index}]setpts=PTS-STARTPTS[v$i];")
            if (audio.isNotEmpty()) g.append("[$i:${audio[0].index}]asetpts=PTS-STARTPTS,aresample=async=1[a$i];")
        }
        keep.indices.forEach { i -> g.append("[v$i]"); if (audio.isNotEmpty()) g.append("[a$i]") }
        g.append("concat=n=${keep.size}:v=1:a=${if (audio.isEmpty()) 0 else 1}[vj]").append(if (audio.isEmpty()) "" else "[aj]").append(';')
        g.append("[vj]").append(videoFilters(info, codec, outMs, size).ifEmpty { listOf("null") }.joinToString(",")).append("[vout]")
        if (audio.isNotEmpty()) g.append(";[aj]").append(audioFilters(outMs).ifEmpty { listOf("anull") }.joinToString(",")).append("[aout]")
        val args = buildList {
            keep.forEachIndexed { i, s -> addAll(decoder(info, keep.size)); addAll(listOf("-ss", sec(s.startMs), "-t", sec(s.lengthMs), "-i", input(i))) }
            addAll(listOf("-filter_complex", g.toString(), "-map", "[vout]")); addAll(enc.args)
            if (audio.isEmpty()) add("-an") else { addAll(listOf("-map", "[aout]")); addAll(audioArgs(listOf(audio[0].copy(codec = "")))) }
            add("-sn"); add("-dn")
            addAll(metadataArgs(0)); addAll(muxArgs()); add(out)
        }
        return Plan(listOf(Step(args, keep.map { main.ref }, outMs)), null, spec.container, spec.container.ext, enc.hw, false, size.w, size.h, outMs)
    }

    private fun losslessTrim(keep: List<Segment>): Plan {
        val info = main.info
        val streams = buildList {
            info.video?.let { add(it.index) }
            (if (audioCodec == ACodec.NONE) emptyList() else selectedAudio(info).ifEmpty { listOfNotNull(info.audio) }).forEach { add(it.index) }
        }
        val c = spec.container
        fun cut(s: Segment, i: Int, target: String) = Step(
            buildList {
                addAll(listOf("-ss", sec(s.startMs), "-t", sec(s.lengthMs), "-i", input(0)))
                streams.forEach { addAll(listOf("-map", "0:$it")) }
                addAll(listOf("-c", "copy", "-avoid_negative_ts", "make_zero"))
                addAll(adapted(info.video?.codec))
                addAll(metadataArgs(0)); addAll(muxArgs()); add(target)
            }, listOf(main.ref), s.lengthMs, 1f / keep.size, if (keep.size == 1) Phase.ENCODING else Phase.PREPARING,
        )
        val total = keep.sumOf { it.lengthMs }
        if (keep.size == 1) return Plan(listOf(cut(keep[0], 0, out)), null, c, c.ext, copiesVideo = true, outDurationMs = total)
        if (spec.trim.separateFiles) return Plan(keep.mapIndexed { i, s -> cut(s, i, File(dir, "out_%03d.${c.ext}".format(Locale.ROOT, i + 1)).absolutePath) }, null, c, c.ext, copiesVideo = true, outDurationMs = total)
        val parts = keep.indices.map { File(dir, "part_$it.${c.ext}") }
        File(dir, "parts.ffconcat").writeText("ffconcat version 1.0\n" + parts.joinToString("\n") { "file '${it.name}'" })
        val join = Step(listOf("-f", "concat", "-safe", "0", "-i", File(dir, "parts.ffconcat").absolutePath, "-i", input(0), "-map", "0", "-c", "copy") +
            adapted(info.video?.codec) + metadataArgs(1) + muxArgs() + out, listOf(main.ref), total, 0.2f, Phase.FINISHING)
        return Plan(keep.mapIndexed { i, s -> cut(s, i, parts[i].absolutePath) } + join, null, c, c.ext, copiesVideo = true, outDurationMs = total)
    }

    private fun separateSegments(keep: List<Segment>): Plan {
        val steps = keep.mapIndexed { i, s ->
            val sub = Planner(spec.copy(trim = TrimOpts(listOf(s))), sources, caps, dir, tuning, assets).videoOrAudioDirect()
            val target = File(dir, "out_%03d.${spec.container.ext}".format(Locale.ROOT, i + 1)).absolutePath
            sub.copy(args = sub.args.dropLast(1) + target, weight = s.lengthMs.toFloat() / keep.sumOf { it.lengthMs })
        }
        return Plan(steps, null, spec.container, spec.container.ext, steps.any { "-codec_name" in it.args }, outDurationMs = keep.sumOf { it.lengthMs })
    }

    private fun videoOrAudioDirect(): Step {
        if (spec.container.kind == Kind.AUDIO) return audioFile().steps.last()
        val info = main.info
        val seg = keepSegments(spec.trim, info.durationMs).first()
        val codec = if (videoCodec == VCodec.COPY) spec.container.video.first() else videoCodec
        val outMs = (seg.lengthMs / v.playbackSpeed).roundToLong()
        val size = outputSize(info)
        val enc = videoArgs(info, codec, size, outMs)
        return Step(decoder(info) + listOf("-ss", sec(seg.startMs), "-t", sec(seg.lengthMs), "-i", input(0), "-map", "0:${info.video!!.index}") + vf(videoFilters(info, codec, outMs, size)) + enc.args +
            audioAndSubs(0, 1, info, selectedAudio(info), outMs, null) + metadataArgs(0) + muxArgs() + out, listOf(main.ref), outMs)
    }

    /**
     * Reversing needs every frame in memory, which a phone does not have. Short pieces are reversed one at a
     * time and joined last-to-first instead.
     */
    private fun reversed(seg: Segment, filters: List<String>, enc: VideoArgs, codec: VCodec, size: Size, outMs: Long): Plan {
        val pixels = size.w.toLong() * size.h
        val piece = (900_000_000L / max(1L, pixels * 3 * outFps(main.info).roundToLong().coerceAtLeast(24)) * 1000 / 2).coerceIn(500, 4000)
        val count = ((seg.lengthMs + piece - 1) / piece).toInt().coerceAtLeast(1)
        val stream = main.info.video!!
        val steps = (0 until count).map { k ->
            val from = seg.startMs + k * piece
            val len = min(piece, seg.endMs - from)
            // Fades belong to the whole video: give the piece its place on the final timeline, fade, and move it back.
            val at = sec(outMs - ((from - seg.startMs + len) / v.playbackSpeed).roundToLong().coerceAtMost(outMs))
            val fades = videoFades(outMs).ifEmpty { null }?.let { listOf("setpts=PTS+$at/TB") + it + "setpts=PTS-$at/TB" }.orEmpty()
            Step(decoder(main.info) + listOf("-ss", sec(from), "-t", sec(len), "-i", input(0), "-map", "0:${stream.index}", "-an", "-sn") + vf(filters + "reverse" + fades) + enc.args + listOf("-fps_mode", "vfr", "-f", "matroska", File(dir, "rev_$k.mkv").absolutePath),
                listOf(main.ref), len, 1f / count)
        }
        File(dir, "rev.ffconcat").writeText("ffconcat version 1.0\n" + (count - 1 downTo 0).joinToString("\n") { "file 'rev_$it.mkv'" })
        val finish = buildList {
            addAll(listOf("-f", "concat", "-safe", "0", "-i", File(dir, "rev.ffconcat").absolutePath, "-ss", sec(seg.startMs), "-t", sec(seg.lengthMs), "-i", input(0)))
            addAll(externalInputs(1))
            addAll(listOf("-map", "0:v:0", "-c:v", "copy") + adapted(codec.probe))
            addAll(audioAndSubs(1, 2, main.info, selectedAudio(main.info).map { it.copy(codec = "") }, outMs, null))
            addAll(metadataArgs(1)); addAll(muxArgs()); add(out)
        }
        return Plan(steps + Step(finish, listOf(main.ref) + extraRefs(), outMs, 0.1f, Phase.FINISHING), null, spec.container, spec.container.ext, enc.hw, false, size.w, size.h, outMs)
    }

    // endregion

    // region ---- audio output ----

    private fun audioFile(): Plan {
        val info = main.info
        val stream = spec.tracks.audio?.firstOrNull()?.let { id -> info.audios.firstOrNull { it.index == id } } ?: info.audio ?: throw PlanException(PlanException.Reason.NO_AUDIO)
        val keep = keepSegments(spec.trim, info.durationMs)
        if (spec.trim.lossless && spec.trim.segments.isNotEmpty() && !needsAudioFilters() && stream.codec in spec.container.copyAudio)
            return Planner(spec.copy(tracks = spec.tracks.copy(audio = listOf(stream.index)), audio = a.copy(codec = ACodec.COPY)), listOf(main.copy(info = info.copy(streams = listOf(stream)))), caps, dir, tuning, assets).losslessTrim(keep)
        if (spec.trim.separateFiles && keep.size > 1) return separateSegments(keep)
        val outMs = (keep.sumOf { it.lengthMs } / v.playbackSpeed).roundToLong()
        // Cover art survives into formats that can hold it.
        val cover = if (spec.meta.keep && keep.size == 1 && spec.container in setOf(Container.MP3, Container.M4A, Container.M4B, Container.FLAC)) info.cover else null
        val args = buildList {
            if (keep.size > 1) {
                keep.forEachIndexed { i, s -> addAll(listOf("-ss", sec(s.startMs), "-t", sec(s.lengthMs), "-i", input(i))) }
                val g = keep.indices.joinToString("") { "[$it:${stream.index}]" } + "concat=n=${keep.size}:v=0:a=1," + audioFilters(outMs).ifEmpty { listOf("anull") }.joinToString(",") + "[aout]"
                addAll(listOf("-filter_complex", g, "-map", "[aout]")); addAll(audioArgs(listOf(stream.copy(codec = ""))))
            } else {
                if (spec.trim.segments.isNotEmpty()) addAll(listOf("-ss", sec(keep[0].startMs), "-t", sec(keep[0].lengthMs)))
                addAll(listOf("-i", input(0), "-map", "0:${stream.index}"))
                val c = audioArgs(listOf(stream))
                val f = audioFilters(outMs)
                if (f.isNotEmpty() && "copy" !in c) addAll(listOf("-filter:a:0", f.joinToString(",")))
                addAll(c)
            }
            if (cover != null) addAll(listOf("-map", "0:${cover.index}", "-c:v", "copy", "-disposition:v:0", "attached_pic")) else add("-vn")
            add("-sn"); add("-dn")
            addAll(metadataArgs(0))
            if (spec.container == Container.MP3) addAll(listOf("-id3v2_version", "3"))
            if (spec.container == Container.WAV) addAll(listOf("-rf64", "auto"))
            addAll(muxArgs()); add(out)
        }
        return Plan(listOf(Step(args, if (keep.size > 1) keep.map { main.ref } else listOf(main.ref), outMs)), null, spec.container, spec.container.ext, outDurationMs = outMs)
    }

    private fun mergeAudio(): Plan {
        val xf = spec.merge.crossfadeMs.toLong()
        val streams = sources.map { it.info.audio ?: throw PlanException(PlanException.Reason.NO_AUDIO) }
        val total = sources.sumOf { it.part.lengthMs }
        val same = sources.none { it.ref.changed } && streams.map { Triple(it.codec, it.sampleRate, it.channels) }.distinct().size == 1
        if (spec.merge.lossless && same && xf == 0L && streams[0].codec in spec.container.copyAudio && !needsAudioFilters()) return losslessConcat(total)
        val rate = if (a.sampleRate > 0) a.sampleRate else 48000
        val layout = if (a.channels == 1 || streams.all { it.channels == 1 }) "mono" else "stereo"
        val g = StringBuilder()
        streams.forEachIndexed { i, s -> g.append("[$i:${s.index}]aresample=$rate,aformat=sample_fmts=fltp:channel_layouts=$layout[a$i];") }
        val outMs = if (xf > 0) total - xf * (sources.size - 1) else total
        if (xf > 0) {
            var last = "a0"
            for (i in 1 until sources.size) { g.append("[$last][a$i]acrossfade=d=${sec(xf)}:c1=tri:c2=tri[x$i];"); last = "x$i" }
            g.append("[$last]")
        } else {
            sources.indices.forEach { g.append("[a$it]") }
            g.append("concat=n=${sources.size}:v=0:a=1,")
        }
        g.append(audioFilters(outMs).ifEmpty { listOf("anull") }.joinToString(",")).append("[aout]")
        val args = buildList {
            sources.forEachIndexed { i, s -> addAll(partInput(s, i)) }
            addAll(listOf("-filter_complex", g.toString(), "-map", "[aout]")); addAll(audioArgs(listOf(streams[0].copy(codec = ""))))
            add("-vn"); addAll(metadataArgs(null)); addAll(muxArgs()); add(out)
        }
        return Plan(listOf(Step(args, sources.map { it.ref }, outMs)), null, spec.container, spec.container.ext, outDurationMs = outMs)
    }

    // endregion

    // region ---- merge ----

    /** True when the files can be joined without re-encoding. */
    fun canMergeLossless(): Boolean = sources.none { it.ref.changed } && sources.map { s ->
        val x = s.info.video ?: return false
        listOf(x.codec, x.profile, x.width, x.height, x.pixFmt, x.rotation, x.transfer, s.info.audio?.codec, s.info.audio?.sampleRate, s.info.audio?.channels)
    }.distinct().size == 1 && sources[0].info.video!!.codec in spec.container.copyVideo && (sources[0].info.audio?.codec?.let { it in spec.container.copyAudio } ?: true)

    private fun partInput(s: Source, i: Int): List<String> = (if (s.ref.fromMs > 0 || s.ref.untilMs > 0) listOf("-ss", sec(s.part.startMs), "-t", sec(s.part.lengthMs)) else emptyList()) + listOf("-i", input(i))

    private fun losslessConcat(total: Long): Plan {
        // The list is completed by the runner, which knows the descriptors.
        val args = listOf("-protocol_whitelist", "file,fd,pipe", "-f", "concat", "-safe", "0", "-i", CONCAT_TOKEN, "-map", "0:v:0?", "-map", "0:a:0?", "-c", "copy") +
            adapted(sources[0].info.video?.codec) + metadataArgs(null) + muxArgs() + out
        return Plan(listOf(Step(args, sources.map { it.ref }, total)), null, spec.container, spec.container.ext, copiesVideo = true, outDurationMs = total)
    }

    private fun mergeVideo(): Plan {
        val infos = sources.map { it.info }
        val vids = infos.map { it.video ?: throw PlanException(PlanException.Reason.NO_VIDEO) }
        val lengths = sources.map { it.part.lengthMs }
        val total = lengths.sum()
        val mode = spec.merge.mode
        if (spec.merge.lossless && mode == MergeMode.SEQUENCE && !tuning.forceReencode && !needsVideoFilters(infos[0]) && !needsAudioFilters() && spec.tracks.externalAudio.isEmpty() && canMergeLossless())
            return losslessConcat(total)

        val codec = if (videoCodec == VCodec.COPY) spec.container.video.first() else videoCodec
        // HDR survives only if every clip has it in the same flavour.
        val hdr = vids.map { it.hdr }.distinct().singleOrNull()
        val infoForEnc = if (hdr == null || hdr == Hdr.NONE) infos[0].copy(streams = infos[0].streams.map { it.copy(hdr = Hdr.NONE) }) else infos[0]
        val keepHdr = hdr != null && hdr != Hdr.NONE && keepsHdr(infos[0], codec)
        val fps = steadyFps(codec, if (v.fps > 0) v.fps else vids.maxOf { it.fps }.coerceIn(10.0, 60.0))

        // Canvas: the largest clip decides, unless a size or shape was picked.
        val biggest = vids.maxBy { it.displayWidth.toLong() * it.displayHeight }
        val base = outputSize(infos[vids.indexOf(biggest)])
        val n = sources.size
        val g = StringBuilder()
        val outMs: Long
        val size: Size
        fun norm(i: Int, w: Int, h: Int, extra: String = "") {
            val tone = if (vids[i].hdr != Hdr.NONE && !keepHdr) toneMap(vids[i]) + "," else ""
            val pad = if (v.fit == FitMode.CROP) "scale=$w:$h:force_original_aspect_ratio=increase:flags=bicubic,crop=$w:$h"
            else "scale=$w:$h:force_original_aspect_ratio=decrease:force_divisible_by=2:flags=bicubic,pad=$w:$h:(ow-iw)/2:(oh-ih)/2"
            g.append("[$i:${vids[i].index}]$pad,setsar=1,${tone}fps=${n(fps)},format=${if (keepHdr) "yuv420p10le" else "yuv420p"},settb=AVTB,setpts=PTS-STARTPTS$extra[v$i];")
        }
        fun audio(i: Int, ms: Long, wait: Long = 0) {
            val s = infos[i].audio.takeIf { !sources[i].ref.muted }
            if (s != null) g.append("[$i:${s.index}]aresample=48000:async=1,aformat=sample_fmts=fltp:channel_layouts=stereo,asetpts=PTS-STARTPTS,${if (wait > 0) "adelay=$wait:all=1," else ""}apad=whole_dur=${sec(ms)},atrim=duration=${sec(ms)}[a$i];")
            else g.append("anullsrc=r=48000:cl=stereo,atrim=duration=${sec(ms)}[a$i];")
        }
        val withAudio = audioCodec != ACodec.NONE && a.originalVolume > 0 && sources.any { it.info.audio != null && !it.ref.muted }

        when (mode) {
            MergeMode.SEQUENCE -> {
                size = base
                val shortest = lengths.min()
                val xf = min(spec.merge.crossfadeMs.toLong(), shortest / 3)
                sources.indices.forEach { i -> norm(i, size.w, size.h); if (withAudio) audio(i, lengths[i]) }
                if (xf > 0) {
                    var vl = "v0"; var al = "a0"; var at = lengths[0]
                    for (i in 1 until n) {
                        g.append("[$vl][v$i]xfade=transition=fade:duration=${sec(xf)}:offset=${sec(at - xf)}[vx$i];"); vl = "vx$i"
                        if (withAudio) { g.append("[$al][a$i]acrossfade=d=${sec(xf)}[ax$i];"); al = "ax$i" }
                        at += lengths[i] - xf
                    }
                    g.append("[$vl]null[vj]"); if (withAudio) g.append(";[$al]anull[aj]")
                    outMs = at
                } else {
                    sources.indices.forEach { i -> g.append("[v$i]"); if (withAudio) g.append("[a$i]") }
                    g.append("concat=n=$n:v=1:a=${if (withAudio) 1 else 0}[vj]"); if (withAudio) g.append("[aj]")
                    outMs = total
                }
            }
            else -> {
                val turns = spec.merge.takeTurns
                outMs = if (turns) total else lengths.max()
                val cols = when (mode) { MergeMode.SIDE_BY_SIDE -> n; MergeMode.TOP_BOTTOM -> 1; else -> kotlin.math.ceil(sqrt(n.toDouble())).toInt() }
                val rows = (n + cols - 1) / cols
                // Keep the finished picture within what phones can encode and play.
                val limit = if (v.shortSide > 0 || v.customWidth > 0) 4096 else 2560
                val k = min(1.0, min(limit.toDouble() / (base.w * cols), limit.toDouble() / (base.h * rows)))
                val cw = even(base.w * k); val ch = even(base.h * k)
                size = Size(cw * cols, ch * rows)
                sources.indices.forEach { i ->
                    val wait = if (turns) lengths.take(i).sum() else 0L
                    val padMs = outMs - wait - lengths[i]
                    norm(i, cw, ch, (if (wait > 0) ",tpad=start_mode=clone:start_duration=${sec(wait)}" else "") + if (padMs > 40) ",tpad=stop_mode=clone:stop_duration=${sec(padMs)}" else "")
                    if (withAudio) audio(i, outMs, wait)
                }
                sources.indices.forEach { g.append("[v$it]") }
                val layout = sources.indices.joinToString("|") { "${(it % cols) * cw}_${(it / cols) * ch}" }
                g.append("xstack=inputs=$n:layout=$layout:fill=black[vj]")
                if (withAudio) { g.append(";"); sources.indices.forEach { g.append("[a$it]") }; g.append("amix=inputs=$n:duration=longest:normalize=0,alimiter=limit=0.97:level=false[aj]") }
            }
        }
        // Rotation, speed and the other single-clip options do not apply here; music does.
        val ext = spec.tracks.externalAudio.firstOrNull()
        var alabel: String? = if (withAudio) "[aj]" else null
        if (alabel != null) { g.append(";[aj]${(audioFilters(outMs, a.originalVolume * a.volume / 100, fades = ext == null)).ifEmpty { listOf("anull") }.joinToString(",")}[am]"); alabel = "[am]" }
        if (ext != null) {
            g.append(";[$n:a:0]aresample=48000,aformat=channel_layouts=stereo,volume=${n(a.externalVolume / 100.0)},apad=whole_dur=${sec(outMs)},atrim=duration=${sec(outMs)}[ex]")
            alabel = if (alabel != null) { g.append(";$alabel[ex]amix=inputs=2:duration=first:normalize=0,alimiter=limit=0.97:level=false[amx]"); "[amx]" } else "[ex]"
        }
        val enc = videoArgs(infoForEnc, codec, size, outMs)
        val args = buildList {
            sources.indices.forEach { addAll(decoder(infos[it], n)); addAll(partInput(sources[it], it)) }
            if (ext != null) { if (a.loopExternal) addAll(listOf("-stream_loop", "-1")); addAll(listOf("-i", input(n))) }
            addAll(listOf("-filter_complex", g.toString(), "-map", "[vj]")); addAll(enc.args.let { if (enc.twoPass) it else it })
            if (alabel != null) { addAll(listOf("-map", alabel)); addAll(audioArgs(listOf(null))) } else add("-an")
            addAll(listOf("-t", sec(outMs)))
            addAll(metadataArgs(null)); addAll(muxArgs()); add(out)
        }
        return Plan(listOf(Step(args, sources.map { it.ref } + listOfNotNull(ext?.let { InputRef(it.uri, it.name, kind = Kind.AUDIO) }), outMs)), null, spec.container, spec.container.ext, enc.hw, false, size.w, size.h, outMs)
    }

    // endregion

    // region ---- other tools ----

    private fun split(): Plan {
        val info = main.info
        if (info.video == null && info.audio == null) throw PlanException(PlanException.Reason.NO_VIDEO)
        val every = if (spec.split.parts > 1) (info.durationMs + spec.split.parts - 1) / spec.split.parts else spec.split.everyMs
        val count = ((info.durationMs + every - 1) / max(1L, every)).toInt()
        if (count < 2) throw PlanException(PlanException.Reason.NOTHING_TO_DO)
        val segs = (0 until count).map { Segment(it * every, min((it + 1) * every, info.durationMs)) }.filter { it.lengthMs > 200 }
        val s = spec.copy(trim = TrimOpts(segs, lossless = spec.trim.lossless, separateFiles = true))
        return Planner(s.copy(tool = if (info.video == null) Tool.TRIM_AUDIO else Tool.TRIM_VIDEO), sources, caps, dir, tuning, assets).plan()
    }

    private fun animation(): Plan {
        val info = main.info
        val s = info.video ?: throw PlanException(PlanException.Reason.NO_VIDEO)
        val seg = keepSegments(spec.trim, info.durationMs).first()
        val g = spec.gif
        val outMs = (seg.lengthMs / v.playbackSpeed).roundToLong()
        val size = Planner(spec.copy(video = v.copy(shortSide = 0, customWidth = min(g.width, outputSize(info).w), customHeight = 0)), sources, caps, dir).outputSize(info)
        val chain = Planner(spec.copy(video = v.copy(fps = g.fps.toDouble(), customWidth = size.w, customHeight = size.h, shortSide = 0, hdr = HdrMode.TO_SDR)), sources, caps, dir, tuning, assets).videoFilters(info, VCodec.H264, outMs, size)
        val head = decoder(info) + listOf("-ss", sec(seg.startMs), "-t", sec(seg.lengthMs), "-i", input(0))
        val file = File(dir, "out.${spec.container.ext}").absolutePath
        if (spec.container == Container.WEBP) return Plan(listOf(Step(
            head + listOf("-map", "0:${s.index}", "-vf", chain.joinToString(","), "-an", "-c:v", "libwebp_anim", "-q:v", "${v.quality}", "-compression_level", "4", "-loop", if (g.loop) "0" else "1", "-f", "webp", file),
            listOf(main.ref), outMs)), null, spec.container, "webp", outWidth = size.w, outHeight = size.h, outDurationMs = outMs)
        val pal = File(dir, "palette.png").absolutePath
        return Plan(listOf(
            Step(head + listOf("-map", "0:${s.index}", "-vf", (chain + "palettegen=max_colors=${g.colors}:stats_mode=diff").joinToString(","), "-frames:v", "1", "-update", "1", pal), listOf(main.ref), outMs, 0.5f, Phase.ANALYSING),
            Step(head + listOf("-i", pal, "-filter_complex", "[0:${s.index}]${chain.joinToString(",")}[x];[x][1:v]paletteuse=dither=${if (g.dither) "sierra2_4a" else "none"}:diff_mode=rectangle", "-loop", if (g.loop) "0" else "-1", "-f", "gif", file), listOf(main.ref), outMs),
        ), null, spec.container, "gif", outWidth = size.w, outHeight = size.h, outDurationMs = outMs)
    }

    private fun frames(): Plan {
        val info = main.info
        val s = info.video ?: throw PlanException(PlanException.Reason.NO_VIDEO)
        val f = spec.frames
        val ext = if (f.png) "png" else "jpg"
        val chain = videoFilters(info, VCodec.H264, info.durationMs)
        val q = if (f.png) emptyList() else listOf("-q:v", "2")
        if (f.single) return Plan(listOf(Step(listOf("-ss", sec(f.atMs), "-i", input(0), "-map", "0:${s.index}") + vf(chain) + listOf("-frames:v", "1", "-update", "1") + q + File(dir, "out.$ext").absolutePath, listOf(main.ref), 40)), null, spec.container, ext)
        val seg = keepSegments(spec.trim, info.durationMs).first()
        return Plan(listOf(Step(
            decoder(info) + listOf("-ss", sec(seg.startMs), "-t", sec(seg.lengthMs), "-i", input(0), "-map", "0:${s.index}", "-vf", (chain + "fps=1000/${f.everyMs}:round=up").joinToString(",")) + q + File(dir, "out_%05d.$ext").absolutePath,
            listOf(main.ref), seg.lengthMs)), null, spec.container, ext, outDurationMs = seg.lengthMs)
    }

    private fun tags(): Plan {
        val info = main.info
        val c = spec.container
        val art = assets.cover
        val args = buildList {
            addAll(listOf("-i", input(0)))
            if (art != null) addAll(listOf("-i", art.absolutePath))
            if (info.video != null || art == null) addAll(listOf("-map", "0:v?"))
            addAll(listOf("-map", "0:a?", "-map", "0:s?"))
            if (art != null) addAll(listOf("-map", "1:v"))
            addAll(listOf("-c", "copy"))
            if (art != null) addAll(listOf("-disposition:v:${if (info.video != null) 1 else 0}", "attached_pic"))
            if (info.video?.codec == "hevc" && c.isMov) addAll(listOf("-tag:v:0", "hvc1"))
            addAll(metadataArgs(0))
            if (c == Container.MP3) addAll(listOf("-id3v2_version", "3"))
            addAll(muxArgs()); add(out)
        }
        return Plan(listOf(Step(args, listOf(main.ref), info.durationMs)), null, c, c.ext, copiesVideo = true, outDurationMs = info.durationMs)
    }

    private fun repair(): Plan {
        val info = main.info
        val c = spec.container
        val copy = !tuning.forceReencode
        val args = buildList {
            addAll(listOf("-err_detect", "ignore_err", "-fflags", "+genpts+igndts+discardcorrupt", "-i", input(0), "-map", "0:v:0?", "-map", "0:a?"))
            if (copy) {
                addAll(listOf("-c", "copy"))
                addAll(adapted(info.video?.codec))
            } else {
                if (info.video != null) addAll(videoArgs(info, videoCodec.takeIf { it != VCodec.COPY } ?: c.video.first(), outputSize(info), info.durationMs).args)
                addAll(listOf("-c:a", c.audio.first().encoder!!, "-af", "aresample=async=1:first_pts=0"))
            }
            addAll(metadataArgs(0)); addAll(muxArgs()); add(out)
        }
        return Plan(listOf(Step(args, listOf(main.ref), info.durationMs)), null, c, c.ext, copiesVideo = copy, outDurationMs = info.durationMs)
    }

    private fun command(): Plan {
        val words = splitCommand(spec.command).let { if (it.firstOrNull() == "ffmpeg") it.drop(1) else it }
        val outWord = words.firstOrNull { it.startsWith("{out}") } ?: throw PlanException(PlanException.Reason.BAD_COMMAND)
        val ext = outWord.removePrefix("{out}").removePrefix(".").ifEmpty { "mp4" }
        if (words.none { it == "{in}" || it == "{in1}" }) throw PlanException(PlanException.Reason.BAD_COMMAND)
        // Left to itself ffmpeg takes the phone's chip for H.264 and HEVC, at a bitrate of 200 kbit/s.
        val output = words.lastIndexOf("-i") + 2
        val choice = words.withIndex().firstOrNull { (i, w) -> i >= output && w.matches(Regex("-(c|codec)(:v.*)?|-vcodec")) }?.index
        val chosen = words.toMutableList()
        if (choice != null) chosen.getOrNull(choice + 1)?.let { PLAIN_NAMES[it] }?.let { chosen[choice + 1] = it }
        else if ("-vn" !in words && ext in setOf("mp4", "m4v", "mov", "mkv", "f4v")) chosen.addAll(words.indexOf(outWord), listOf("-c:v", "libx264"))
        val args = chosen.map { w ->
            val m = Regex("""\{in(\d*)\}""").matchEntire(w)
            when {
                m != null -> input(((m.groupValues[1].toIntOrNull() ?: 1) - 1).coerceIn(0, sources.lastIndex))
                w == outWord -> File(dir, "out.$ext").absolutePath
                else -> w
            }
        }
        return Plan(listOf(Step(args, sources.map { it.ref }, main.info.durationMs)), null, Container.fromExt(ext) ?: spec.container, ext, outDurationMs = main.info.durationMs)
    }

    // endregion

    companion object {
        const val CONCAT_TOKEN = "\u0001concat"
        const val CHUNK_SECONDS = 20
        /** Below this an interrupted job is quick to redo from the start. */
        const val RESUME_MIN_MS = 60_000L
        private const val HW_DECODER = "_mediacodec"
        private val PLAIN_NAMES = mapOf("h264" to "libx264", "hevc" to "libx265", "h265" to "libx265", "vp9" to "libvpx-vp9", "vp8" to "libvpx", "av1" to "libsvtav1")
        private val INDEXED = setOf("mp4", "matroska", "mpegts")

        fun usesHardwareDecoder(args: List<String>) = args.take(args.lastIndexOf("-i").coerceAtLeast(0)).any { it.endsWith(HW_DECODER) }

        private val CHUNK_CODECS = setOf(VCodec.H264, VCodec.HEVC, VCodec.AV1, VCodec.VP9)
        private val USUAL_RATES = listOf(10.0, 12.0, 12.5, 15.0, 20.0, 23.976, 24.0, 25.0, 29.97, 30.0, 48.0, 50.0, 59.94, 60.0, 90.0, 100.0, 119.88, 120.0, 240.0)
        /** Codecs that can show a picture at any moment instead of at fixed steps. */
        private val EXACT_TIMES = CHUNK_CODECS + VCodec.VP8

        private fun even2(s: Size) = Size(s.w and 1.inv(), s.h and 1.inv())

        /** The parts that end up in the output, in order. */
        fun keepSegments(t: TrimOpts, durationMs: Long): List<Segment> {
            val end = if (durationMs > 0) durationMs else Long.MAX_VALUE / 4
            val clean = t.segments.map { Segment(it.startMs.coerceIn(0, end), it.endMs.coerceIn(0, end)) }.filter { it.lengthMs > 0 }
            if (clean.isEmpty()) return listOf(Segment(0, end))
            if (!t.remove) return clean
            val result = mutableListOf<Segment>()
            var at = 0L
            clean.sortedBy { it.startMs }.forEach { s ->
                if (s.startMs > at) result += Segment(at, s.startMs)
                at = max(at, s.endMs)
            }
            if (at < end) result += Segment(at, end)
            return result.filter { it.lengthMs >= 40 }.ifEmpty { throw PlanException(PlanException.Reason.NOTHING_TO_DO) }
        }

        /** Splits a command line the way a shell would, honouring quotes. */
        fun splitCommand(s: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var quote = 0.toChar()
            var has = false
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    quote != 0.toChar() -> if (c == quote) quote = 0.toChar() else if (c == '\\' && quote == '"' && i + 1 < s.length) cur.append(s[++i]) else cur.append(c)
                    c == '"' || c == '\'' -> { quote = c; has = true }
                    c == '\\' && i + 1 < s.length -> { cur.append(s[++i]); has = true }
                    c.isWhitespace() -> if (cur.isNotEmpty() || has) { out += cur.toString(); cur.clear(); has = false }
                    else -> cur.append(c)
                }
                i++
            }
            if (cur.isNotEmpty() || has) out += cur.toString()
            return out
        }
    }
}
