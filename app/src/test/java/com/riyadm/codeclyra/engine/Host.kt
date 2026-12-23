package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.Hdr
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.MediaInfo
import com.riyadm.codeclyra.media.StreamInfo
import com.riyadm.codeclyra.media.StreamType
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit

// ---- Files that only exist on paper ----

fun video(w: Int = 1920, h: Int = 1080, codec: String = "h264", index: Int = 0, fps: Double = 30.0, rotation: Int = 0, sar: Double = 1.0, bits: Int = 8, hdr: Hdr = Hdr.NONE, bitrate: Long = 8_000_000) = StreamInfo(
    index, StreamType.VIDEO, codec, width = w, height = h, fps = fps, rotation = rotation, sar = sar, bitDepth = bits, hdr = hdr, bitrate = bitrate,
    pixFmt = if (bits > 8) "yuv420p10le" else "yuv420p", transfer = when (hdr) { Hdr.HLG -> "arib-std-b67"; Hdr.PQ, Hdr.DOLBY -> "smpte2084"; Hdr.NONE -> "" }, primaries = if (hdr != Hdr.NONE) "bt2020" else "",
)

fun audio(index: Int = 1, codec: String = "aac", channels: Int = 2, bitrate: Long = 128_000, language: String = "", default: Boolean = false) =
    StreamInfo(index, StreamType.AUDIO, codec, sampleRate = 48000, channels = channels, bitrate = bitrate, language = language, isDefault = default)

fun subtitle(index: Int, codec: String) = StreamInfo(index, StreamType.SUBTITLE, codec)

fun info(vararg s: StreamInfo, ms: Long = 60_000, tags: Map<String, String> = emptyMap()) = MediaInfo("mov,mp4,m4a", durationMs = ms, sizeBytes = 60_000_000, bitrate = 8_000_000, streams = s.toList(), tags = tags)

fun ref(name: String = "clip.mp4") = InputRef("content://media/$name", name, 60_000_000)

fun planner(spec: JobSpec, vararg infos: MediaInfo, caps: Caps = Caps(), dir: File = File("/work"), tuning: Tuning = Tuning(), assets: Planner.Assets = Planner.Assets()) =
    Planner(spec, infos.mapIndexed { i, x -> Source(spec.inputs.getOrElse(i) { ref() }, x) }, caps, dir, tuning, assets)

/** The value after [flag], or null when the flag is absent. */
fun List<String>.after(flag: String): String? = indexOf(flag).takeIf { it >= 0 }?.let { getOrNull(it + 1) }
fun List<String>.allAfter(flag: String): List<String> = indices.filter { this[it] == flag && it + 1 < size }.map { this[it + 1] }

// ---- Real files, made and read with the ffmpeg of this computer ----

object Host {
    private fun find(name: String) = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, name) }.firstOrNull { it.canExecute() }?.path
    private val ffmpeg = find("ffmpeg")
    private val ffprobe = find("ffprobe")
    private val encoders by lazy { call(ffmpeg!!, listOf("-hide_banner", "-encoders")).second }

    /** Skips the test on computers without ffmpeg, or with one that lacks an encoder. */
    fun need(vararg names: String) {
        assumeTrue("ffmpeg is not installed", ffmpeg != null && ffprobe != null)
        names.forEach { assumeTrue("ffmpeg has no $it", " $it " in encoders) }
    }

    private fun call(program: String, args: List<String>, dir: File? = null): Pair<Int, String> {
        val p = ProcessBuilder(listOf(program) + args).directory(dir).redirectErrorStream(true).redirectInput(File("/dev/null")).start()
        val text = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(60, TimeUnit.SECONDS)) p.destroyForcibly()
        return p.exitValue() to text
    }

    fun ffmpeg(vararg args: String) = ffmpeg(args.toList())

    fun ffmpeg(args: List<String>): String {
        val (code, text) = call(ffmpeg!!, listOf("-hide_banner", "-nostdin", "-y", "-v", "warning") + args)
        assertEquals("ffmpeg ${args.joinToString(" ")}\n$text", 0, code)
        return text
    }

    fun probe(f: File): MediaInfo = ProbeParser.parse(call(ffprobe!!, ProbeParser.ARGS + f.path).second, f.length())

    /** Runs ffmpeg the way the app does, with plain paths in place of descriptors. */
    fun run(args: List<String>, inputs: List<InputRef>, dir: File) = ffmpeg(args.map { a ->
        when {
            a.startsWith(INPUT_TOKEN) -> inputs[a.removePrefix(INPUT_TOKEN).toInt()].uri
            a == Planner.CONCAT_TOKEN -> File(dir, "inputs.ffconcat").also { f -> f.writeText("ffconcat version 1.0\n" + inputs.joinToString("\n") { "file '${it.uri}'" }) }.path
            else -> a
        }
    })

    /**
     * Works through a plan. [stopAfter] cuts the resumable part off once, after that many pieces, or after
     * [stopAt] seconds, the way a decoder chip that gives up does.
     */
    fun run(plan: Plan, dir: File, stopAfter: Int = 0, stopAt: Double = 0.0): List<File> {
        val r = plan.resumable
        plan.steps.dropLast(if (r != null) 1 else 0).forEach { run(it.args, it.inputs, dir) }
        if (r != null) {
            run(r.build(0, 0).let { if (stopAt > 0) listOf("-t", "$stopAt") + it else it }, r.inputs, dir)
            fun goOn() = run(r.build(r.continueAt(pieces(dir).last()) { times(File(dir, it)).max() }, 1), r.inputs, dir)
            if (stopAt > 0) goOn()
            if (stopAfter > 0) {
                // Pretend the app was killed: later pieces were never written.
                val list = File(dir, "run0.csv")
                list.writeText(list.readLines().take(stopAfter).joinToString("\n") + "\n")
                goOn()
            }
            File(dir, "chunks.ffconcat").writeText(concatList(pieces(dir)))
            plan.steps.last().startingWith(pieces(dir).first()).let { run(it.args, it.inputs, dir) }
        }
        return dir.listFiles { f -> f.name.startsWith("out.") || f.name.startsWith("out_") }.orEmpty().sortedBy { it.name }
    }

    private fun pieces(dir: File) = pieces(listOf("run0.csv", "run1.csv").map { File(dir, it) }.filter { it.exists() }.map { it.readLines() }, { File(dir, it).length() > 0 }) { times(File(dir, it)).min() }

    /** When the frames are shown, in seconds. */
    fun times(f: File): List<Double> = call(ffprobe!!, listOf("-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time", "-of", "csv=p=0", f.path)).second
        .lineSequence().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }.toList().sorted()

    /** How long after the sound the picture starts, in seconds. */
    fun pictureAfterSound(f: File): Double {
        fun first(stream: String) = call(ffprobe!!, listOf("-v", "error", "-select_streams", stream, "-show_entries", "packet=pts_time", "-of", "csv=p=0", f.path)).second.lineSequence().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }.min()
        return first("v:0") - first("a:0")
    }

    /** The longest time between two frames, in seconds. */
    fun longestFrame(f: File): Double = times(f).zipWithNext { a, b -> b - a }.max()

    fun frames(f: File): Int = call(ffprobe!!, listOf("-v", "error", "-count_packets", "-select_streams", "v:0", "-show_entries", "stream=nb_read_packets", "-of", "csv=p=0", f.path)).second.lineSequence().first { it.isNotBlank() }.trim().trimEnd(',').toInt()

    /** Average brightness of each frame, 0..255. */
    fun brightness(f: File, filter: String = ""): List<Double> = call(ffmpeg!!, listOf("-v", "error", "-i", f.path, "-vf", "${filter}signalstats,metadata=print:key=lavfi.signalstats.YAVG:file=-", "-an", "-f", "null", "-")).second
        .lineSequence().mapNotNull { it.substringAfter("YAVG=", "").toDoubleOrNull() }.toList()

    /** Loudness of a stretch of sound in dB, very low for silence. */
    fun loudness(f: File, from: Double, length: Double): Double = Regex("mean_volume: (-?[0-9.]+|-inf)").find(call(ffmpeg!!, listOf("-ss", "$from", "-t", "$length", "-i", f.path, "-vn", "-af", "volumedetect", "-f", "null", "-")).second)?.groupValues?.get(1)?.toDoubleOrNull() ?: -99.0
}
