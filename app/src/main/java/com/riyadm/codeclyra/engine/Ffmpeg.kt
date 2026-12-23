package com.riyadm.codeclyra.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.MediaInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import kotlin.concurrent.thread

data class EncodeProgress(val outTimeMs: Long, val speed: Float, val fps: Float, val totalBytes: Long)

class FfmpegException(val exitCode: Int, val log: String) : Exception("ffmpeg exited with $exitCode")

/** Runs the bundled ffmpeg and ffprobe programs. Each run is its own process, so a codec crash cannot take the app down. */
class Ffmpeg(private val context: Context) {
    private val libDir = context.applicationInfo.nativeLibraryDir

    /** Pauses and resumes the runs of one owner. The queue has its own, so a quality preview can never be mistaken for a job. */
    class Control {
        private var pid = 0
        private var paused = false

        @Synchronized
        internal fun attach(p: Int) { pid = p; if (paused) NativeExec.signal(p, NativeExec.SIGSTOP) }

        @Synchronized
        internal fun detach() { pid = 0 }

        /** Freezes the running encode in place; nothing is lost and the CPU goes idle. */
        @Synchronized
        fun pause() { paused = true; if (pid > 0) NativeExec.signal(pid, NativeExec.SIGSTOP) }

        @Synchronized
        fun resume() { paused = false; if (pid > 0) NativeExec.signal(pid, NativeExec.SIGCONT) }
    }

    val queueControl = Control()

    private val env: Array<ByteArray> by lazy {
        val conf = File(context.filesDir, "fonts.conf")
        val cache = File(context.cacheDir, "fontconfig").apply { mkdirs() }
        conf.writeText(
            """<?xml version="1.0"?><!DOCTYPE fontconfig SYSTEM "fonts.dtd"><fontconfig>
              <dir>/system/fonts</dir><dir>/product/fonts</dir><cachedir>${cache.absolutePath}</cachedir>
              <match target="pattern"><edit name="family" mode="append_last"><string>Roboto</string></edit></match>
              </fontconfig>""",
        )
        (System.getenv() + mapOf(
            "LD_LIBRARY_PATH" to libDir,
            "HOME" to context.filesDir.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath,
            "XDG_CACHE_HOME" to context.cacheDir.absolutePath,
            "FONTCONFIG_FILE" to conf.absolutePath,
            "SVT_LOG" to "1",
        )).map { "${it.key}=${it.value}".encodeToByteArray() }.toTypedArray()
    }

    private class Opened(val fds: List<ParcelFileDescriptor>, val temp: List<File>) : AutoCloseable {
        override fun close() {
            fds.forEach { runCatching { it.close() } }
            temp.forEach { it.delete() }
        }
    }

    /** Some providers (cloud drives) hand out pipes. Those cannot be seeked, so they are copied first. */
    private fun open(ref: InputRef, temp: MutableList<File>): ParcelFileDescriptor {
        val uri = Uri.parse(ref.uri)
        val pfd = if (uri.scheme == "file" || uri.scheme == null) ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        else original(uri) ?: context.contentResolver.openFileDescriptor(uri, "r") ?: throw java.io.FileNotFoundException(ref.uri)
        try {
            Os.lseek(pfd.fileDescriptor, 0, OsConstants.SEEK_SET)
            return pfd
        } catch (_: ErrnoException) {
            val f = File.createTempFile("stream", ".bin", context.cacheDir)
            temp += f
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { i -> f.outputStream().use { i.copyTo(it, 1 shl 18) } }
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    /** Android blanks the GPS position in media files unless the original is asked for by name. */
    private fun original(uri: Uri): ParcelFileDescriptor? {
        if (Build.VERSION.SDK_INT < 29 || uri.authority != MediaStore.AUTHORITY) return null
        if (context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching { context.contentResolver.openFileDescriptor(MediaStore.setRequireOriginal(uri), "r") }.getOrNull()
    }

    private fun resolve(args: List<String>, fds: List<ParcelFileDescriptor>, dir: File?): List<String> = buildList {
        var i = 0
        while (i < args.size) {
            val x = args[i]
            val next = args.getOrNull(i + 1)
            when {
                x == "-i" && next?.startsWith(INPUT_TOKEN) == true -> {
                    addAll(listOf("-fd", "${fds[next.removePrefix(INPUT_TOKEN).toInt()].fd}", "-i", "fd:")); i++
                }
                x == Planner.CONCAT_TOKEN -> {
                    val list = File(dir ?: context.cacheDir, "inputs.ffconcat")
                    list.writeText("ffconcat version 1.0\n" + fds.joinToString("\n") { "file 'fd:'\noption fd ${it.fd}" })
                    add(list.absolutePath)
                }
                else -> add(x)
            }
            i++
        }
    }

    private suspend fun launch(
        program: String,
        args: List<String>,
        inputs: List<InputRef>,
        dir: File?,
        nice: Int,
        control: Control?,
        onStdout: (InputStream) -> Unit,
        onStderr: (InputStream) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val temp = mutableListOf<File>()
        val opened = mutableListOf<ParcelFileDescriptor>()
        Opened(opened, temp).use {
            inputs.forEach { opened += open(it, temp) }
            val argv = listOf("$libDir/$program") + resolve(args, opened, dir)
            val pipes = IntArray(2)
            val pid = NativeExec.spawn(argv.map { it.encodeToByteArray() }.toTypedArray(), env, opened.map { it.fd }.toIntArray(), pipes, nice)
            if (pid <= 0) throw FfmpegException(pid, "Could not start $program (errno ${-pid})")
            control?.attach(pid)
            val exit = CompletableDeferred<Int>()
            val outT = thread(name = "ff-out") { runCatching { ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.adoptFd(pipes[0])).use(onStdout) } }
            val errT = thread(name = "ff-err") { runCatching { ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.adoptFd(pipes[1])).use(onStderr) } }
            thread(name = "ff-wait") {
                outT.join(); errT.join()
                // Before the exit is collected, because afterwards the number may belong to another process.
                control?.detach()
                exit.complete(NativeExec.waitFor(pid))
            }
            try {
                if (argv.none { it.endsWith("_mediacodec") }) return@use exit.await()
                // A codec chip that hangs never reports an error, so a run that stopped working is ended here.
                val usage = Usage()
                fun proc(name: String) = runCatching { File("/proc/$pid/$name").readText() }.getOrNull()
                while (true) {
                    withTimeoutOrNull(STALL_CHECK_MS) { exit.await() }?.let { return@use it }
                    if (usage.stalled(proc("stat") ?: continue, proc("io"))) { NativeExec.signal(pid, NativeExec.SIGKILL); exit.await(); return@use STALLED }
                }
                @Suppress("UNREACHABLE_CODE") 0
            } catch (e: CancellationException) {
                NativeExec.signal(pid, NativeExec.SIGKILL)
                withContext(NonCancellable) { exit.await() }
                throw e
            }
        }
    }

    /**
     * Notices a run that no longer does anything. Copying pictures to and from the chip always takes some processor
     * time, and a run that waits for a slow file, for example from a cloud drive, still gets a part of it now and then.
     */
    internal class Usage {
        private var ticks = 0L
        private var read = 0L
        /** Checks in a row, not time: a clock would go on while the phone sleeps. */
        private var idle = 0

        /** To be called every [STALL_CHECK_MS] with /proc/pid/stat and /proc/pid/io. A phone may hide the second one. */
        fun stalled(stat: String, io: String?): Boolean {
            val s = stat.substringAfterLast(')').trim().split(' ')
            val now = (s[11].toLongOrNull() ?: return false) + (s[12].toLongOrNull() ?: return false)
            val bytes = io?.lineSequence()?.firstOrNull { it.startsWith("rchar:") }?.substringAfter(':')?.trim()?.toLongOrNull()
            // Percent of one core. Asking a chip that hangs over and over again takes a little as well.
            val limit = if (bytes == null) 2 else 5
            val busy = now - ticks > STALL_CHECK_MS / 1000 * limit || bytes != null && bytes - read > 16_384
            ticks = now
            read = bytes ?: 0
            idle = if (busy || s[0] == "T") 0 else idle + 1 // T: paused by the user
            return idle * STALL_CHECK_MS >= STALL_MS
        }
    }

    /** Runs ffmpeg and throws [FfmpegException] with the end of its log when it fails. Returns the log otherwise. */
    suspend fun run(
        args: List<String>,
        inputs: List<InputRef> = emptyList(),
        dir: File? = null,
        logLevel: String = "warning",
        control: Control? = null,
        onProgress: (EncodeProgress) -> Unit = {},
    ): String {
        val log = ArrayDeque<String>()
        val code = launch(
            "libffmpeg_cli.so",
            listOf("-hide_banner", "-nostdin", "-y", "-v", logLevel, "-nostats", "-stats_period", "0.4", "-progress", "pipe:1") + args,
            inputs, dir, NICE, control,
            onStdout = { s -> readProgress(s, onProgress) },
            onStderr = { s ->
                s.bufferedReader().forEachLine {
                    synchronized(log) { log.addLast(it.take(600)); if (log.size > 160) log.removeFirst() }
                }
            },
        )
        val text = synchronized(log) { log.joinToString("\n") }
        if (code != 0) throw FfmpegException(code, text)
        return text
    }

    /** Runs ffmpeg with raw data on stdout, for example decoded audio. */
    suspend fun read(args: List<String>, inputs: List<InputRef>, consume: (InputStream) -> Unit) {
        launch("libffmpeg_cli.so", listOf("-hide_banner", "-nostdin", "-v", "error") + args, inputs, null, 2, null, consume) { it.readBytes() }
    }

    suspend fun probe(ref: InputRef): MediaInfo {
        var out = ""
        var err = ""
        val code = launch("libffprobe_cli.so", ProbeParser.ARGS + listOf("-i", input(0)), listOf(ref), null, 0, null,
            { out = it.bufferedReader().readText() }, { err = it.bufferedReader().readText().takeLast(4000) })
        if (code != 0 || out.isBlank()) throw FfmpegException(code, err)
        val info = ProbeParser.parse(out, ref.size)
        if (info.streams.isEmpty()) throw FfmpegException(1, err.ifEmpty { "No streams found" })
        return info
    }

    suspend fun probeRaw(args: List<String>, inputs: List<InputRef>): String {
        var out = ""
        launch("libffprobe_cli.so", listOf("-v", "error") + args, inputs, null, 0, null, { out = it.bufferedReader().readText() }, { it.readBytes() })
        return out
    }

    private fun readProgress(s: InputStream, cb: (EncodeProgress) -> Unit) {
        var time = 0L; var speed = 0f; var fps = 0f; var size = 0L
        s.bufferedReader().forEachLine { line ->
            val v = line.substringAfter('=', "").trim()
            when (line.substringBefore('=')) {
                "out_time_us" -> v.toLongOrNull()?.let { time = it / 1000 }
                "speed" -> speed = v.removeSuffix("x").trim().toFloatOrNull() ?: speed
                "fps" -> fps = v.toFloatOrNull() ?: fps
                "total_size" -> size = v.toLongOrNull() ?: size
                "progress" -> cb(EncodeProgress(time.coerceAtLeast(0), speed, fps, size))
            }
        }
    }

    private companion object {
        /** Slightly below normal, so the interface stays smooth while encoding. */
        const val NICE = 5
        const val STALL_CHECK_MS = 5_000L
        const val STALL_MS = 45_000L
        /** Exit code for a run that was ended because it no longer did anything. */
        const val STALLED = -1000
    }
}
