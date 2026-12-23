package com.riyadm.codeclyra.engine

import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.MediaInfo
import com.riyadm.codeclyra.media.VCodec
import java.io.File
import java.util.Locale
import kotlin.math.roundToLong

/** What the phone's hardware encoder for one codec can do. */
data class HwEncoder(
    val codec: VCodec,
    val name: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val align: Int = 2,
    val maxKbps: Int = 100_000,
    val tenBit: Boolean = false,
) {
    fun fits(w: Int, h: Int) = maxOf(w, h) <= maxOf(maxWidth, maxHeight) && minOf(w, h) <= maxOf(minOf(maxWidth, maxHeight), 1088) &&
        minOf(w, h) >= 96
}

/** What the phone's hardware decoder for one format can read. [codec] is the name ffprobe uses for the format. */
data class HwDecoder(val codec: String, val maxWidth: Int, val maxHeight: Int, val tenBit: Boolean = false, /** How many can run at the same time. */ val instances: Int = 3) {
    fun fits(w: Int, h: Int) = maxOf(w, h) <= maxOf(maxWidth, maxHeight) && minOf(w, h) <= maxOf(minOf(maxWidth, maxHeight), 1088)
}

data class Caps(
    val hardware: Map<VCodec, HwEncoder> = emptyMap(),
    val decoders: Map<String, HwDecoder> = emptyMap(),
    /** Asks the codec chips to run at full speed instead of at playback speed. 0 leaves the choice to the phone. */
    val operatingRate: Int = 0,
)

enum class Phase { PREPARING, ANALYSING, ENCODING, FINISHING }

/** One ffmpeg run. Input files appear in [args] as [input] tokens and are swapped for descriptors at launch. */
data class Step(
    val args: List<String>,
    val inputs: List<InputRef>,
    /** Length of the output timeline, for progress. */
    val durationMs: Long,
    val weight: Float = 1f,
    val phase: Phase = Phase.ENCODING,
)

/**
 * A long video encode written as a row of short finished pieces. If Android stops the app, only the
 * piece in progress is lost: the next run continues after the last finished one.
 */
data class ResumableVideo(
    val durationMs: Long,
    val weight: Float,
    val inputs: List<InputRef>,
    val chunkSeconds: Int,
    /** Pictures leave at a fixed rate, so the length ffmpeg gives for the last one of a piece is right. */
    val steady: Boolean = true,
    val build: (fromMs: Long, runIndex: Int) -> List<String>,
)

/** One finished piece of a [ResumableVideo], with its place on the timeline in seconds. */
data class Piece(val file: String, val start: Double, val end: Double)

/**
 * The pieces listed by all runs, in order. The end of a piece is only a guess when pictures come at irregular
 * times, and could move the next piece away from its sound, so pieces are placed by their starts. A run lists its
 * first piece as starting at 0; [firstPicture] looks up the real time in the file. Also for the very first one,
 * because the picture of many files starts a little after their sound.
 */
inline fun pieces(runs: List<List<String>>, usable: (String) -> Boolean, firstPicture: (String) -> Double): List<Piece> {
    val out = mutableListOf<Piece>()
    for (lines in runs) {
        var first = true
        for (line in lines) {
            val (name, start, end) = line.split(',').takeIf { it.size == 3 } ?: continue
            val listed = start.toDoubleOrNull() ?: continue
            val until = end.toDoubleOrNull() ?: continue
            // A run that found no pictures left lists an empty file.
            if (until <= listed || !usable(name)) continue
            val at = if (first) firstPicture(name) else listed
            first = false
            out += Piece(name, at, until)
        }
    }
    return out
}

/** Joining moves the first piece to the very start; this puts the video back to where its [first] one belongs. */
fun Step.startingWith(first: Piece): Step = if (first.start < 0.001) this else copy(args = listOf("-itsoffset", String.format(Locale.ROOT, "%.6f", first.start)) + args)

/** The list that makes ffmpeg read all pieces as one video. */
fun concatList(all: List<Piece>) = "ffconcat version 1.0\n" + all.withIndex().joinToString("") { (i, p) ->
    "file '${p.file}'\n" + String.format(Locale.ROOT, "duration %.6f\n", (all.getOrNull(i + 1)?.start ?: p.end) - p.start)
}

/** Where the next run goes on after [last]. [lastPicture] gives the time of the last picture in a file. */
inline fun ResumableVideo.continueAt(last: Piece?, lastPicture: (String) -> Double): Long = when {
    last == null -> 0
    steady -> (last.end * 1000).toLong()
    // Nothing between this picture and the next is lost or shown twice, however long this one lasts.
    else -> (lastPicture(last.file) * 1000).roundToLong() + 1
}

data class Plan(
    val steps: List<Step>,
    val resumable: ResumableVideo? = null,
    val container: Container,
    /** Extension of the produced files; can differ from the container for pictures. */
    val ext: String,
    val usesHardware: Boolean = false,
    val copiesVideo: Boolean = false,
    val outWidth: Int = 0,
    val outHeight: Int = 0,
    val outDurationMs: Long = 0,
) {
    /** True when the phone's decoder chip reads the source, so a failure may be its fault. */
    val decodesOnHardware: Boolean get() = (steps.map { it.args } + listOfNotNull(resumable?.build?.invoke(0, 0))).any { Planner.usesHardwareDecoder(it) }
}

data class Source(val ref: InputRef, val info: MediaInfo) {
    /** What joining uses of this file. */
    val part get() = ref.part(info.durationMs)
}

/** Decisions taken while a job runs: search results and fallbacks after a failure. */
data class Tuning(
    val forceSoftware: Boolean = false,
    val forceReencode: Boolean = false,
    val quality: Int? = null,
    val videoKbps: Int? = null,
    /** The decoder chip failed on this file before. */
    val softwareDecoding: Boolean = false,
)

class PlanException(val reason: Reason, message: String = reason.name) : Exception(message) {
    enum class Reason { NO_VIDEO, NO_AUDIO, NOTHING_TO_DO, TOO_SMALL_TARGET, NEED_TWO_FILES, BAD_COMMAND }
}

const val INPUT_TOKEN = "\u0001in:"
fun input(i: Int) = INPUT_TOKEN + i

/**
 * Escapes a path for use inside a filter description. ffmpeg unescapes twice: first the whole graph,
 * then each option value.
 */
fun filterPath(p: String): String = escape(escape(p, "\\':"), "\\',[];")
fun filterPath(f: File): String = filterPath(f.absolutePath)

private fun escape(s: String, special: String) = buildString { s.forEach { if (it in special) append('\\'); append(it) } }
