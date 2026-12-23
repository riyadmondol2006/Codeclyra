package com.riyadm.codeclyra.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import com.riyadm.codeclyra.data.AppJson
import com.riyadm.codeclyra.data.AppSettings
import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobError
import com.riyadm.codeclyra.data.JobProgress
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.data.OutputFile
import com.riyadm.codeclyra.data.Publisher
import com.riyadm.codeclyra.media.Container
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.RateMode
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.media.VCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class JobFailure(val error: JobError, val log: String = "") : Exception(error.name)

/** Runs one job from probing to the published file, including retries and picking up after an interruption. */
class JobRunner(private val context: Context, private val ff: Ffmpeg, private val publisher: Publisher) {

    /** Choices that must stay the same if the job is continued later, or the pieces would not match. */
    @Serializable
    private data class Saved(val quality: Int? = null, val kbps: Int? = null, val software: Boolean = false, val reencode: Boolean = false, val score: Double? = null, val searched: Boolean = false, val softwareDecoding: Boolean = false)

    fun workDir(id: String) = File(context.noBackupFilesDir, "work/$id")

    fun cleanUp(keep: Set<String>) {
        File(context.noBackupFilesDir, "work").listFiles()?.filter { it.name !in keep }?.forEach { it.deleteRecursively() }
    }

    suspend fun run(job: Job, settings: AppSettings, onProgress: (JobProgress) -> Unit): Job = withContext(Dispatchers.IO) {
        val dir = workDir(job.id).apply { mkdirs() }
        val began = System.currentTimeMillis()
        try {
            onProgress(JobProgress())
            val spec = readableSubtitles(job.spec, dir)
            val sources = spec.inputs.map { Source(it, probe(it)) }
            val inBytes = sources.sumOf { it.info.sizeBytes.takeIf { b -> b > 0 } ?: it.ref.size }
            val planner = Planner(spec, sources, DeviceCaps.caps, dir)
            // Room for the working copy and the saved one, less what an earlier run already wrote.
            val need = (planner.estimateBytes() ?: inBytes) * 2 + 60_000_000 - dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            if (context.filesDir.usableSpace < need) throw JobFailure(JobError.NO_SPACE)
            val assets = prepareAssets(spec, sources, dir)

            val done = execute(job, spec, sources, assets, dir, onProgress)
            if (done.keptOriginal) {
                dir.deleteRecursively()
                return@withContext job.copy(state = JobState.KEPT_ORIGINAL, finishedAt = System.currentTimeMillis(), tookMs = System.currentTimeMillis() - began, inputBytes = inBytes, outputBytes = done.predicted, score = done.score, interrupted = false)
            }
            onProgress(JobProgress(Phase.FINISHING, 0.99f))
            val outputs = save(job, spec, sources, done, settings)
            dir.deleteRecursively()
            job.copy(
                state = JobState.DONE, finishedAt = System.currentTimeMillis(), tookMs = System.currentTimeMillis() - began, outputs = outputs,
                inputBytes = inBytes, outputBytes = outputs.sumOf { it.size }, score = done.score, fellBack = done.fellBack, error = null, log = "", interrupted = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val f = classify(e)
            // Hours of finished work are worth keeping when all that is missing is room or a place to save.
            val failed = job.copy(state = JobState.FAILED, error = f.error, log = f.log.takeLast(6000), finishedAt = System.currentTimeMillis(), tookMs = System.currentTimeMillis() - began)
            if (!failed.canContinue) dir.deleteRecursively()
            failed
        }
    }

    private suspend fun probe(ref: InputRef) = try {
        ff.probeWithLength(ref)
    } catch (e: FfmpegException) {
        throw JobFailure(if ("moov atom" in e.log || "Invalid data" in e.log) JobError.CORRUPT else JobError.UNREADABLE, e.log)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw JobFailure(JobError.UNREADABLE, e.toString())
    }

    private class Executed(val files: List<File>, val plan: Plan?, val score: Double?, val fellBack: Boolean, val keptOriginal: Boolean = false, val predicted: Long = 0)

    private suspend fun execute(job: Job, spec: JobSpec, sources: List<Source>, assets: Planner.Assets, dir: File, onProgress: (JobProgress) -> Unit): Executed {
        val savedFile = File(dir, "choices.json")
        var saved = runCatching { AppJson.decodeFromString(Saved.serializer(), savedFile.readText()) }
            .getOrElse { spec.measured?.let { Saved(it.quality, it.videoKbps, score = it.score, searched = true) } ?: Saved() }
        fun keep(s: Saved) { saved = s; savedFile.writeText(AppJson.encodeToString(Saved.serializer(), s)) }
        var target = spec.video.targetBytes
        var sizeTries = 0
        var kills = 0
        var searchShare = 0f

        while (true) {
            var current = if (target != spec.video.targetBytes) spec.copy(video = spec.video.copy(targetBytes = target)) else spec
            var tuning = Tuning(saved.software, saved.reencode, saved.quality, saved.kbps, saved.softwareDecoding)
            val probePlanner = Planner(current, sources, DeviceCaps.caps, dir, tuning, assets)
            val smart = spec.video.rate == RateMode.SMART && spec.container.video.isNotEmpty() && spec.tool !in NO_SEARCH && probePlanner.videoCodec.let { it != VCodec.COPY && it.scale != null }
            var plan: Plan? = null
            try {
                if (smart && !saved.searched) {
                    searchShare = 0.25f
                    val r = SmartSearch(ff, DeviceCaps.caps, ff.queueControl).find(current, sources.first(), File(dir, "search"), tuning) { onProgress(JobProgress(Phase.ANALYSING, it * searchShare)) }
                    File(dir, "search").deleteRecursively()
                    if (r.pointless && spec.keepIfLarger) return Executed(emptyList(), null, r.score, saved.software, true, r.predictedTotalBytes)
                    keep(saved.copy(quality = r.quality, kbps = r.videoKbps, score = r.score, searched = true))
                    tuning = tuning.copy(quality = r.quality, videoKbps = r.videoKbps)
                } else if (smart) searchShare = 0.02f

                plan = Planner(current, sources, DeviceCaps.caps, dir, tuning, assets).plan()
                runPlan(plan, dir, searchShare, onProgress)
                val files = dir.listFiles { f -> f.name.startsWith("out.") || f.name.startsWith("out_") }.orEmpty().filter { it.length() > 0 }.sortedBy { it.name }
                if (files.isEmpty()) throw FfmpegException(0, "ffmpeg finished without writing a file")
                if (plan.usesHardware) checkPictures(files, plan)

                val total = files.sumOf { it.length() }
                // Encoders miss a size target by a little; aim lower and run again until it fits.
                if (spec.video.rate == RateMode.TARGET_SIZE && !plan.copiesVideo && total > spec.video.targetBytes) {
                    // The encoder is already at its lowest quality, so no setting would make this fit.
                    if (sizeTries == 3) throw JobFailure(JobError.TARGET_TOO_SMALL)
                    sizeTries++
                    target = (target * (spec.video.targetBytes.toDouble() / total) * (1 - 0.025 * sizeTries)).toLong()
                    clearOutputs(dir, chunks = true)
                    continue
                }
                val inBytes = sources.sumOf { it.info.sizeBytes }
                if (spec.keepIfLarger && spec.tool == Tool.COMPRESS && inBytes in 1..total) return Executed(emptyList(), plan, saved.score, saved.software, true, total)
                return Executed(files, plan, saved.score, saved.software)
            } catch (e: FfmpegException) {
                if (NO_SPACE_LOG.containsMatchIn(e.log)) throw e
                // Android ended the process to free memory. That says nothing about the codec, so go on from the last piece.
                if (e.exitCode == KILLED) { if (++kills > 3) throw e else continue }
                val usedHardware = plan?.usesHardware ?: probePlanner.let { p -> spec.container.video.isNotEmpty() && p.videoCodec != VCodec.COPY && p.outputSize().let { p.hardware(p.videoCodec, it.w, it.h, p.usesTenBit(sources.first().info, p.videoCodec)) } != null }
                Log.w("Codeclyra", "Run failed (${e.exitCode}), trying another way: ${e.log.takeLast(400)}")
                when {
                    // The finished pieces stay valid, because both decoders deliver the same pictures. A command runs only as it was typed.
                    spec.tool != Tool.COMMAND && plan?.decodesOnHardware == true && !saved.softwareDecoding -> { clearOutputs(dir); keep(saved.copy(softwareDecoding = true)) }
                    usedHardware && !saved.software -> { clearOutputs(dir, chunks = true); keep(Saved(software = true, reencode = saved.reencode)) }
                    plan != null && !saved.reencode -> { clearOutputs(dir, chunks = true); keep(saved.copy(reencode = true)) }
                    else -> throw e
                }
            }
        }
    }

    /** Some chips report success although they wrote no pictures, or stopped early. */
    private suspend fun checkPictures(files: List<File>, plan: Plan) {
        for (f in files.take(3)) {
            val v = ff.probe(InputRef(Uri.fromFile(f).toString(), f.name, f.length())).video ?: throw FfmpegException(0, "The video chip wrote no pictures")
            if (files.size == 1 && v.durationMs in 1 until plan.outDurationMs / 2) throw FfmpegException(0, "The video chip stopped after ${v.durationMs} of ${plan.outDurationMs} ms")
        }
    }

    private suspend fun runPlan(plan: Plan, dir: File, startAt: Float, onProgress: (JobProgress) -> Unit) {
        val total = plan.steps.sumOf { it.weight.toDouble() }.toFloat() + (plan.resumable?.weight ?: 0f)
        var before = 0f
        val meter = Meter()
        fun report(phase: Phase, part: Float, weight: Float, p: EncodeProgress) {
            val f = startAt + (1 - startAt) * ((before + weight * part.coerceIn(0f, 1f)) / total)
            onProgress(JobProgress(phase, f.coerceIn(0f, 1f), p.speed, p.fps, meter.eta(f), p.totalBytes))
        }
        suspend fun step(s: Step) {
            ff.run(s.args, s.inputs, dir, control = ff.queueControl) { report(s.phase, if (s.durationMs > 0) it.outTimeMs.toFloat() / s.durationMs else 0f, s.weight, it) }
            before += s.weight
        }
        val r = plan.resumable
        if (r == null) { plan.steps.forEach { step(it) }; return }

        plan.steps.dropLast(1).forEach { step(it) }
        val first = encodeInPieces(r, dir) { ms, p -> report(Phase.ENCODING, ms.toFloat() / r.durationMs, r.weight, p) }
        before += r.weight
        step(plan.steps.last().startingWith(first))
    }

    private suspend fun pieces(dir: File): List<Piece> {
        val lists = dir.listFiles { f -> f.name.matches(RUN_LIST) }.orEmpty().sortedBy { it.name.removePrefix("run").removeSuffix(".csv").toInt() }
        return pieces(lists.map { it.readLines() }, { File(dir, it).length() > 0 }) { pictureTimes(File(dir, it)).min() }
    }

    /** When the pictures of a piece are shown, in seconds. */
    private suspend fun pictureTimes(f: File): List<Double> =
        ff.probeRaw(listOf("-select_streams", "v:0", "-show_entries", "packet=pts_time", "-of", "csv=p=0", f.absolutePath), emptyList())
            .lineSequence().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }.toList().ifEmpty { throw FfmpegException(0, "Piece ${f.name} has no pictures") }

    /** Returns the first piece. */
    private suspend fun encodeInPieces(r: ResumableVideo, dir: File, onProgress: (Long, EncodeProgress) -> Unit): Piece {
        val marker = File(dir, "video.done")
        if (!marker.exists()) {
            val have = pieces(dir)
            val from = r.continueAt(have.lastOrNull()) { pictureTimes(File(dir, it)).max() }
            if (from < r.durationMs - 60) {
                val run = (dir.listFiles { f -> f.name.matches(RUN_LIST) }?.size ?: 0)
                ff.run(r.build(from, run), r.inputs, dir, control = ff.queueControl) {
                    val at = if (it.outTimeMs < from) from + it.outTimeMs else it.outTimeMs
                    // ffmpeg counts the pieces from before as work of this run.
                    onProgress(at, if (from > 0 && it.outTimeMs > from) it.copy(speed = it.speed * (at - from) / at) else it)
                }
            }
            marker.createNewFile()
        }
        val all = pieces(dir)
        if (all.isEmpty()) throw FfmpegException(0, "No video pieces were written")
        File(dir, "chunks.ffconcat").writeText(concatList(all))
        return all.first()
    }

    private fun clearOutputs(dir: File, chunks: Boolean = false) {
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("out.") || f.name.startsWith("out_") || f.name.startsWith("pass") || (chunks && (f.name.startsWith("run") || f.name == "video.done"))) f.delete()
        }
    }

    private suspend fun prepareAssets(spec: JobSpec, sources: List<Source>, dir: File): Planner.Assets {
        fun copy(uri: String, name: String): File = File(dir, name).also { f ->
            if (!f.exists()) (context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw JobFailure(JobError.UNREADABLE, uri)).use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        val w = spec.video.watermark
        val image = w?.let { File(dir, "watermark.png") }
        if (w != null && image != null && !image.exists()) {
            // Any picture the phone can open becomes a PNG that ffmpeg can open.
            val bmp = if (w.imageUri != null) context.contentResolver.openInputStream(Uri.parse(w.imageUri))?.use { android.graphics.BitmapFactory.decodeStream(it) } ?: throw JobFailure(JobError.UNREADABLE, w.imageUri)
            else drawText(w.text.trim())
            image.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        val sub = when {
            spec.video.burnSubtitle == -2 -> spec.tracks.externalSubtitles.firstOrNull()?.let { copy(it.uri, "burn." + it.name.substringAfterLast('.', "srt").lowercase()) }
            spec.video.burnSubtitle >= 0 -> File(dir, "burn.ass").also { f ->
                if (!f.exists()) ff.run(listOf("-i", input(0), "-map", "0:${spec.video.burnSubtitle}", f.absolutePath), listOf(sources.first().ref), dir)
            }
            else -> null
        }
        val cover = spec.meta.coverUri?.let { copy(it, "cover.jpg") }
        return Planner.Assets(image, sub, cover)
    }

    /** Added subtitle files that are not in Unicode are rewritten into the work folder. */
    private fun readableSubtitles(spec: JobSpec, dir: File): JobSpec = if (spec.tracks.externalSubtitles.isEmpty()) spec else spec.copy(tracks = spec.tracks.copy(externalSubtitles = spec.tracks.externalSubtitles.mapIndexed { i, t ->
        val bytes = context.contentResolver.openInputStream(Uri.parse(t.uri))?.use { it.readUpTo(MAX_SUBTITLE) } ?: throw JobFailure(JobError.UNREADABLE, t.uri)
        val text = if (bytes.size > MAX_SUBTITLE) null else SubtitleText.toUtf8(bytes, listOf(t.language, context.resources.configuration.locales[0].language))
        if (text == null) t else t.copy(uri = Uri.fromFile(File(dir, "text_$i.${t.name.substringAfterLast('.', "srt").lowercase()}").apply { writeBytes(text) }).toString())
    }))

    /** Stops soon after [limit], so that a video picked by mistake is not read into memory. */
    private fun java.io.InputStream.readUpTo(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(1 shl 16)
        while (out.size() <= limit) { val n = read(part); if (n < 0) break; out.write(part, 0, n) }
        return out.toByteArray()
    }

    private fun drawText(text: String): android.graphics.Bitmap {
        val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 120f; color = android.graphics.Color.WHITE; typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            setShadowLayer(8f, 0f, 4f, 0xB0000000.toInt())
        }
        val width = text.lines().maxOf { android.text.Layout.getDesiredWidth(it, paint) }.toInt().coerceIn(1, 6000) + 24
        @Suppress("DEPRECATION")
        val layout = android.text.StaticLayout(text, paint, width, android.text.Layout.Alignment.ALIGN_NORMAL, 1f, 0f, true)
        return android.graphics.Bitmap.createBitmap(width + 24, layout.height + 24, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
            android.graphics.Canvas(b).apply { translate(12f, 12f); layout.draw(this) }
        }
    }

    private fun save(job: Job, spec: JobSpec, sources: List<Source>, done: Executed, settings: AppSettings): List<OutputFile> {
        val first = sources.first()
        val plan = done.plan
        val kind = if ((plan?.container ?: spec.container).kind == Kind.AUDIO) Kind.AUDIO else Kind.VIDEO
        val res = plan?.takeIf { it.outWidth > 0 }?.let { "${minOf(it.outWidth, it.outHeight)}p" }.orEmpty()
        val base = spec.outputName.ifBlank {
            Publisher.fromPattern(settings.namePattern, first.ref.baseName, SUFFIX[spec.tool] ?: "", res, spec.video.codec?.takeIf { it != VCodec.COPY }?.name?.lowercase().orEmpty())
        }
        val date = if (settings.keepDates && spec.meta.keep) sourceDate(first) else null
        return done.files.mapIndexed { i, f ->
            val name = if (done.files.size > 1) "${base}_%0${done.files.size.toString().length}d".format(Locale.ROOT, i + 1) else base
            try {
                publisher.publish(f, name, kind, settings, first.ref, if (done.files.size == 1) plan?.outDurationMs ?: 0 else 0, date)
            } catch (e: java.io.IOException) {
                throw JobFailure(if (context.filesDir.usableSpace < 20_000_000) JobError.NO_SPACE else JobError.CANNOT_SAVE, e.toString())
            }
        }
    }

    private fun sourceDate(s: Source): Long? {
        val t = s.info.tags["creation_time"] ?: s.info.tags["com.apple.quicktime.creationdate"]
        if (t != null) for (p in listOf("yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss")) {
            runCatching {
                SimpleDateFormat(p, Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(t.take(if ("SSS" in p) 23 else 19))!!.time
            }.getOrNull()?.takeIf { it > 315_532_800_000 }?.let { return it }
        }
        return runCatching {
            context.contentResolver.query(Uri.parse(s.ref.uri), null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                // The gallery counts in seconds, file providers in milliseconds.
                val media = c.getColumnIndex("date_modified"); val document = c.getColumnIndex("last_modified")
                if (media >= 0) c.getLong(media) * 1000 else if (document >= 0) c.getLong(document) else null
            }
        }.getOrNull()?.takeIf { it > 0 }
    }

    private fun classify(e: Throwable): JobFailure = when (e) {
        is JobFailure -> e
        is PlanException -> JobFailure(when (e.reason) {
            PlanException.Reason.NO_VIDEO -> JobError.NO_VIDEO
            PlanException.Reason.NO_AUDIO -> JobError.NO_AUDIO
            PlanException.Reason.NOTHING_TO_DO -> JobError.NOTHING_TO_DO
            PlanException.Reason.TOO_SMALL_TARGET -> JobError.TARGET_TOO_SMALL
            PlanException.Reason.NEED_TWO_FILES -> JobError.NEED_TWO_FILES
            PlanException.Reason.BAD_COMMAND -> JobError.BAD_COMMAND
        })
        is FfmpegException -> JobFailure(when {
            NO_SPACE_LOG.containsMatchIn(e.log) -> JobError.NO_SPACE
            Regex("moov atom not found|Invalid data found|End of file|error reading header", RegexOption.IGNORE_CASE).containsMatchIn(e.log) -> JobError.CORRUPT
            Regex("Decoder .* not found|Unknown decoder|codec none|unsupported codec|no decoder", RegexOption.IGNORE_CASE).containsMatchIn(e.log) -> JobError.UNSUPPORTED
            Regex("Permission denied|No such file", RegexOption.IGNORE_CASE).containsMatchIn(e.log) -> JobError.UNREADABLE
            else -> JobError.UNKNOWN
        }, e.log)
        is SecurityException, is java.io.FileNotFoundException -> JobFailure(JobError.UNREADABLE, e.toString())
        else -> JobFailure(JobError.UNKNOWN, e.toString() + e.stackTrace.take(12).joinToString("") { "\n  at $it" })
    }

    /** Remaining time from the recent pace, which follows easy and hard scenes better than the overall average. */
    private class Meter {
        private val points = ArrayDeque<Pair<Long, Float>>()
        fun eta(f: Float): Long {
            val now = System.nanoTime() / 1_000_000
            points.addLast(now to f)
            while (points.size > 2 && now - points.first().first > 25_000) points.removeFirst()
            val (t0, f0) = points.first()
            if (now - t0 < 2500 || f - f0 <= 0.0005f) return -1
            return ((1 - f) / (f - f0) * (now - t0)).toLong()
        }
    }

    companion object {
        private val NO_SEARCH = setOf(Tool.MERGE_VIDEO, Tool.GIF, Tool.FRAMES, Tool.TAGS, Tool.REPAIR, Tool.COMMAND, Tool.SPLIT)
        private const val KILLED = 128 + 9
        private const val MAX_SUBTITLE = 20_000_000
        private val RUN_LIST = Regex("run\\d+\\.csv")
        private val NO_SPACE_LOG = Regex("No space left|ENOSPC", RegexOption.IGNORE_CASE)
        val SUFFIX = mapOf(
            Tool.COMPRESS to "compressed", Tool.CONVERT to "converted", Tool.EXTRACT_AUDIO to "audio", Tool.TRIM_VIDEO to "cut", Tool.TRIM_AUDIO to "cut",
            Tool.MERGE_VIDEO to "merged", Tool.MERGE_AUDIO to "merged", Tool.CROP to "cropped", Tool.SPEED to "speed", Tool.SPLIT to "part", Tool.GIF to "clip", Tool.FRAMES to "frame",
            Tool.STABILIZE to "steady", Tool.SUBTITLES to "subs", Tool.WATERMARK to "marked", Tool.REPLACE_AUDIO to "sound", Tool.CONVERT_AUDIO to "converted", Tool.CLEAN_AUDIO to "clean",
            Tool.TAGS to "tagged", Tool.REPAIR to "repaired", Tool.COMMAND to "custom",
        )
        val Container.isPicture get() = this == Container.GIF || this == Container.WEBP
    }
}
