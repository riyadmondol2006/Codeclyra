package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.VCodec
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class SmartResult(
    /** Encoder quality value, for software encoders. */
    val quality: Int?,
    /** Bitrate, for hardware encoders. */
    val videoKbps: Int?,
    /** VMAF score measured on the samples, 0..100. */
    val score: Double,
    val predictedVideoBytes: Long,
    val predictedTotalBytes: Long,
    val sourceBytes: Long,
    val reference: File,
    val encoded: File,
    val probes: List<QualitySearch.Probe> = emptyList(),
) {
    /** The source is already so small that encoding it again would only lose quality. */
    val pointless get() = sourceBytes > 0 && predictedTotalBytes > sourceBytes * 0.95
}

/** Finds x so that score(x) hits the target, assuming the score falls as x rises. Pure maths, easy to test. */
class QualitySearch(private val lo: Double, private val hi: Double, private val target: Double, private val tolerance: Double, private val step: Double) {
    data class Probe(val x: Double, val score: Double)

    val probes = mutableListOf<Probe>()

    /** Next value to try, or null when the answer is good enough. */
    fun next(first: Double): Double? {
        if (probes.isEmpty()) return snap(first)
        if (probes.any { abs(it.score - target) <= tolerance }) return null
        val good = probes.filter { it.score >= target }.maxByOrNull { it.x }
        val bad = probes.filter { it.score < target }.minByOrNull { it.x }
        // Video chips have a lowest bitrate. Below it nothing changes any more, neither the picture nor the size.
        if (good != null && bad == null && probes.size > 1) {
            val before = probes.filter { it.x < good.x }.maxByOrNull { it.x }
            if (before != null && good.x - before.x >= step * 4 && good.score < 98 && before.score - good.score < 0.4) return null
        }
        val wanted = loss(target)
        val x = when {
            good != null && bad != null -> {
                if (bad.x - good.x <= step * 1.01) return null
                good.x + (bad.x - good.x) * ((wanted - loss(good.score)) / (loss(bad.score) - loss(good.score))).coerceIn(0.1, 0.9)
            }
            // Only one side known: step towards the other, using the slope measured so far.
            good != null -> { if (good.x >= hi) return null; good.x + maxOf(step * 2, (wanted - loss(good.score)) / slope()) }
            else -> { if (bad!!.x <= lo) return null; bad.x - maxOf(step * 2, (loss(bad.score) - wanted) / slope()) }
        }.let(::snap)
        return x.takeIf { p -> probes.none { abs(it.x - p) < step * 0.5 } }
    }

    fun best(): Probe = probes.filter { it.score >= target - tolerance }.maxByOrNull { it.x } ?: probes.maxBy { it.score }

    /**
     * The score itself is flat near 100 and steep further down, which misleads any straight line drawn through it.
     * The logarithm of what is missing to 100 grows almost evenly instead, for every encoder and video measured.
     */
    private fun loss(score: Double) = ln((100 - score).coerceAtLeast(0.0) + 0.5)

    /** Growth of [loss] per unit of x. Differs a lot between encoders and videos, so two results beat any constant. */
    private fun slope(): Double {
        val a = probes.minBy { it.x }; val b = probes.maxBy { it.x }
        val usual = SLOPE / step
        return if (b.x > a.x) ((loss(b.score) - loss(a.score)) / (b.x - a.x)).coerceIn(usual / 5, usual * 4) else usual
    }

    private fun snap(x: Double) = ((x / step).roundToInt() * step).coerceIn(lo, hi)

    private companion object { const val SLOPE = 0.13 }
}

/**
 * Finds the smallest file that still looks like the original.
 *
 * Fixed settings waste space on easy videos and damage hard ones. This encodes a few short samples at
 * different strengths, compares each with the source using VMAF (a model of how people see video quality),
 * and homes in on the strength that lands on the wanted score. Usually two to four tries are enough.
 */
class SmartSearch(private val ff: Ffmpeg, private val caps: Caps, private val control: Ffmpeg.Control? = null) {

    suspend fun find(spec: JobSpec, source: Source, dir: File, tuning: Tuning = Tuning(), onProgress: (Float) -> Unit = {}): SmartResult {
        dir.mkdirs()
        val base = Planner(spec, listOf(source), caps, dir, tuning)
        val info = source.info
        val stream = info.video ?: throw PlanException(PlanException.Reason.NO_VIDEO)
        val keep = Planner.keepSegments(spec.trim, info.durationMs)
        val srcMs = keep.sumOf { it.lengthMs }
        val outMs = (srcMs / spec.video.playbackSpeed).roundToLong()
        val codec = base.videoCodec.takeIf { it != VCodec.COPY } ?: spec.container.video.first()
        val size = base.outputSize(info)

        // 1. Collect samples from across the video into one near-lossless reference clip.
        // About six seconds in total: enough for a stable score, short enough to wait for.
        val count = when { srcMs <= 8_000 -> 1; srcMs < 2 * 60_000 -> 3; srcMs < 15 * 60_000 -> 4; else -> 5 }
        val len = if (count == 1) min(srcMs, 6_000L) else 6_000L / count
        val ref = File(dir, "reference.mkv")
        val clips = (0 until count).map { i ->
            val at = if (count == 1) (srcMs - len) / 2 else srcMs * (2 * i + 1) / (2 * count) - len / 2
            positionInSource(keep, at.coerceAtLeast(0))
        }
        val sampler = base.sampleFilters(info, codec, len).ifEmpty { "null" }
        val ten = base.usesTenBit(info, codec)
        var chip = base.sampleDecoder(count)
        /** Reads the samples straight from the source. */
        suspend fun samples(end: String, output: List<String>, progress: (EncodeProgress) -> Unit) {
            val graph = clips.indices.joinToString(";") { "[$it:${stream.index}]setpts=PTS-STARTPTS,$sampler[s$it]" } + ";" + clips.indices.joinToString("") { "[s$it]" } + "concat=n=$count:v=1:a=0$end[ref]"
            suspend fun run() = ff.run(clips.flatMapIndexed { i, ms -> chip + listOf("-ss", s(ms), "-t", s(len), "-i", input(i)) } + listOf("-filter_complex", graph, "-map", "[ref]") + output,
                clips.map { source.ref }, dir, control = control, onProgress = progress)
            try {
                run()
            } catch (e: FfmpegException) {
                if (chip.isEmpty()) throw e
                chip = emptyList(); run()
            }
        }
        // The quality model describes a 1080p screen, so larger pictures are compared at that size. A copy that small is
        // also quick to write; the trials then read the source itself, which is faster than a huge copy and loses nothing.
        val large = min(size.w, size.h) > 1080
        val down = if (!large) "" else if (size.w > size.h) ",scale=-2:1080:flags=bicubic" else ",scale=1080:-2:flags=bicubic"
        samples(down, listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", "4", "-pix_fmt", if (ten) "yuv420p10le" else "yuv420p", "-fps_mode", "vfr", ref.absolutePath)) {
            onProgress(0.2f * (it.outTimeMs.toFloat() / (len * count)).coerceAtMost(1f))
        }
        onProgress(0.2f)

        // 2. Search. Hardware encoders take a bitrate, so their axis is "halvings of the starting bitrate".
        val hw = base.hardware(codec, size.w, size.h, ten)
        val fps = (if (spec.video.fps > 0) spec.video.fps else stream.fps).takeIf { it > 0 } ?: 30.0
        val startKbps = Estimator.videoKbps(codec, 66, size.w, size.h, fps, info.videoBitrate / 1000, stream.displayWidth.toDouble() * stream.displayHeight * stream.fps)
        val scale = codec.scale!!
        val target = spec.video.smartScore.toDouble()
        val search = if (hw != null) QualitySearch(-3.0, 3.2, target, 0.8, 0.125)
        else QualitySearch(min(scale.best, scale.worst).toDouble(), max(scale.best, scale.worst).toDouble(), target, 0.7, 1.0)
        val first = if (hw != null) 0.0 else scale.default + (93 - target) * 0.55
        val files = HashMap<Double, File>()
        var x = search.next(first)
        while (x != null && search.probes.size < MAX_PROBES) {
            val out = File(dir, "try${search.probes.size}.mkv")
            val t = if (hw != null) tuning.copy(videoKbps = kbps(startKbps, x)) else tuning.copy(quality = x.roundToInt())
            val enc = Planner(spec, listOf(source), caps, dir, t).sampleEncoder(info, codec, outMs)
            val n = search.probes.size
            val output = enc + listOf("-fps_mode", "vfr", "-an", "-f", "matroska", out.absolutePath)
            val report: (EncodeProgress) -> Unit = { onProgress(0.2f + 0.8f * (n + 0.7f * (it.outTimeMs.toFloat() / (len * count)).coerceAtMost(1f)) / MAX_PROBES) }
            if (large) samples("", output, report)
            else ff.run(listOf("-i", input(0), "-map", "0:v:0") + output, listOf(com.riyadm.codeclyra.media.InputRef(android.net.Uri.fromFile(ref).toString(), "reference")), dir, control = control, onProgress = report)
            // The chip reads the trial as well, so the processor only has to compare.
            val trial = stream.copy(index = 0, codec = codec.probe, width = size.w, height = size.h, pixFmt = if (ten) "yuv420p10le" else "yuv420p", interlaced = false, transfer = "")
            val reader = Planner(spec, listOf(source.copy(info = info.copy(format = "matroska", streams = listOf(trial)))), caps, dir, tuning).sampleDecoder(1)
            search.probes += QualitySearch.Probe(x, try { vmaf(out, reader, ref, down, fps, dir) } catch (e: FfmpegException) { if (reader.isEmpty()) throw e else vmaf(out, emptyList(), ref, down, fps, dir) })
            files[x] = out
            onProgress(0.2f + 0.8f * (n + 1f) / MAX_PROBES)
            x = search.next(first)
        }

        // 3. Scale the winner up to the whole video.
        val best = search.best()
        val file = files.getValue(best.x)
        val video = predict(file, fps, outMs, codec)
        val audioBytes = base.audioBytes(outMs)
        files.values.filter { it != file }.forEach { it.delete() }
        return SmartResult(
            quality = if (hw == null) best.x.roundToInt() else null,
            videoKbps = if (hw != null) kbps(startKbps, best.x) else null,
            score = best.score, predictedVideoBytes = video, predictedTotalBytes = video + audioBytes,
            sourceBytes = if (info.durationMs > 0) (info.sizeBytes.toDouble() * srcMs / info.durationMs).toLong() else info.sizeBytes,
            reference = ref, encoded = file, probes = search.probes.toList(),
        )
    }

    private fun kbps(start: Int, x: Double) = (start * 2.0.pow(-x)).roundToInt().coerceAtLeast(60)

    /** Maps a time on the output timeline to the source when parts have been cut out. */
    private fun positionInSource(keep: List<com.riyadm.codeclyra.media.Segment>, at: Long): Long {
        var left = at
        keep.forEach { if (left < it.lengthMs) return it.startMs + left; left -= it.lengthMs }
        return keep.last().startMs
    }

    private suspend fun vmaf(test: File, reader: List<String>, ref: File, down: String, fps: Double, dir: File): Double {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val log = File(dir, "vmaf.json")
        // About six pictures a second are judged. The others of the trial are never looked at, so they are not scaled either;
        // copies of the judged ones take their place, because the model needs every picture of the original to see the motion.
        val every = if (fps > 40) 10 else 5
        ff.run(reader + listOf("-i", test.absolutePath, "-i", ref.absolutePath, "-filter_complex",
            "[0:v]select='not(mod(n,$every))'$down,setpts=N*$every/30/TB,fps=30,format=yuv420p[t];[1:v]setpts=N/30/TB,format=yuv420p[r];[t][r]libvmaf=n_threads=$threads:n_subsample=$every:log_fmt=json:log_path=${filterPath(log)}",
            "-an", "-f", "null", "-"), dir = dir, control = control)
        val mean = Regex(""""vmaf"\s*:\s*\{[^}]*"mean"\s*:\s*([0-9.]+)""").findAll(log.readText()).lastOrNull()?.groupValues?.get(1)?.toDoubleOrNull()
        return mean ?: throw FfmpegException(0, "VMAF produced no score")
    }

    /**
     * Samples have far more keyframes per second than a finished video, and keyframes are large. Counting
     * them separately keeps the size prediction honest.
     */
    private suspend fun predict(file: File, fps: Double, outMs: Long, codec: VCodec): Long {
        val rows = ff.probeRaw(listOf("-select_streams", "v:0", "-show_entries", "packet=size,flags", "-of", "csv=p=0", file.absolutePath), emptyList())
            .lineSequence().mapNotNull { l -> l.split(',').takeIf { it.size >= 2 }?.let { (it[0].toLongOrNull() ?: return@mapNotNull null) to it[1].startsWith("K") } }.toList()
        if (rows.isEmpty()) return file.length()
        val keys = rows.filter { it.second }.map { it.first }
        val rest = rows.filterNot { it.second }.map { it.first }
        val frames = outMs / 1000.0 * fps
        if (frames <= rows.size * 1.2) return rows.sumOf { it.first }
        val gopSeconds = if (codec == VCodec.AV1 || codec == VCodec.VP9) 8.0 else 250 / fps
        val nKeys = max(1.0, outMs / 1000.0 / min(gopSeconds, 6.0))
        val avgKey = if (keys.isEmpty()) 0.0 else keys.average()
        val avgRest = if (rest.isEmpty()) avgKey else rest.average()
        return (nKeys * avgKey + (frames - nKeys).coerceAtLeast(0.0) * avgRest).toLong()
    }

    private fun s(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

    private companion object { const val MAX_PROBES = 5 }
}
