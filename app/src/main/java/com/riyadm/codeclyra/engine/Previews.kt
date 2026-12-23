package com.riyadm.codeclyra.engine

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import com.riyadm.codeclyra.media.MediaInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** Thumbnails, film strips, waveforms and cached probes for the screens. */
class Previews(private val context: Context, private val ff: Ffmpeg) {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val gate = Semaphore(4)
    private val probes = LruCache<String, MediaInfo>(64)

    suspend fun probe(ref: InputRef): MediaInfo = probes.get(ref.uri) ?: ff.probeWithLength(ref).also { probes.put(ref.uri, it) }

    fun cached(uri: String, px: Int): Bitmap? = cache.get("$uri@$px")

    suspend fun thumbnail(ref: InputRef, px: Int): Bitmap? {
        val key = "${ref.uri}@$px"
        cache.get(key)?.let { return it }
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                cache.get(key) ?: (system(ref, px) ?: if (ref.kind == Kind.VIDEO) frame(ref, 0, px) else null)?.also { cache.put(key, it) }
            }
        }
    }

    private fun system(ref: InputRef, px: Int): Bitmap? {
        val uri = Uri.parse(ref.uri)
        if (Build.VERSION.SDK_INT >= 29 && uri.scheme == ContentResolver.SCHEME_CONTENT) {
            runCatching { return context.contentResolver.loadThumbnail(uri, Size(px, px), null) }
        } else if (uri.authority == MediaStore.AUTHORITY && ref.kind == Kind.VIDEO) {
            @Suppress("DEPRECATION")
            runCatching { MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, uri.lastPathSegment!!.toLong(), MediaStore.Video.Thumbnails.MINI_KIND, null)?.let { return it } }
        }
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            if (ref.kind == Kind.AUDIO) r.embeddedPicture?.let { decode(it, px) }
            else if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px) else r.frameAtTime
        } catch (_: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    private fun decode(b: ByteArray, px: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        val s = max(1, max(o.outWidth, o.outHeight) / px)
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    /** One picture, decoded by ffmpeg, so it also works for formats the phone cannot open. */
    suspend fun frame(ref: InputRef, atMs: Long, px: Int, filters: String = ""): Bitmap? = try {
        var bytes = ByteArray(0)
        val vf = listOf(filters, "scale='min($px,iw)':-2").filter { it.isNotEmpty() }.joinToString(",")
        ff.read(listOf("-ss", sec(atMs), "-i", input(0), "-map", "0:v:0", "-frames:v", "1", "-vf", vf, "-c:v", "mjpeg", "-q:v", "3", "-pix_fmt", "yuvj420p", "-f", "image2pipe", "pipe:1"), listOf(ref)) { bytes = it.readBytes() }
        if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Evenly spaced pictures for the trimming timeline, delivered as they become ready. */
    suspend fun filmstrip(ref: InputRef, durationMs: Long, count: Int, height: Int, onFrame: (Int, Bitmap) -> Unit) = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        var usable = runCatching { r.setDataSource(context, Uri.parse(ref.uri)); true }.getOrDefault(false)
        try {
            for (i in 0 until count) {
                kotlinx.coroutines.yield()
                val at = durationMs * (2 * i + 1) / (2 * count)
                val bmp = if (usable) runCatching {
                    if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, height * 2, height) else r.getFrameAtTime(at * 1000)
                }.getOrNull() else null
                if (bmp == null) usable = false
                (bmp ?: frame(ref, at, height * 2))?.let { onFrame(i, it) }
            }
        } finally {
            runCatching { r.release() }
        }
    }

    /** Loudness peaks between 0 and 1. Decoding is streamed, so long recordings do not fill the memory. */
    suspend fun waveform(ref: InputRef, durationMs: Long, buckets: Int): FloatArray {
        val out = FloatArray(buckets)
        val rate = if (durationMs > 30 * 60_000) 2000 else 8000
        val perBucket = max(1.0, durationMs / 1000.0 * rate / buckets)
        ff.read(listOf("-i", input(0), "-map", "0:a:0", "-ac", "1", "-ar", "$rate", "-c:a", "pcm_s16le", "-f", "s16le", "pipe:1"), listOf(ref)) { s ->
            val buf = ByteArray(1 shl 16)
            var n = 0L
            var carry = -1
            while (true) {
                val got = s.read(buf); if (got < 0) break
                var i = 0
                if (carry >= 0 && got > 0) { val v = (carry or (buf[0].toInt() shl 8)).toShort(); put(out, n++, perBucket, v); i = 1; carry = -1 }
                while (i + 1 < got) { put(out, n++, perBucket, ((buf[i].toInt() and 255) or (buf[i + 1].toInt() shl 8)).toShort()); i += 2 }
                if (i < got) carry = buf[i].toInt() and 255
            }
        }
        val top = out.max().coerceAtLeast(0.02f)
        for (i in out.indices) out[i] = out[i] / top
        return out
    }

    private fun put(o: FloatArray, n: Long, per: Double, v: Short) {
        val b = (n / per).toInt()
        if (b < o.size) o[b] = max(o[b], abs(v.toInt()) / 32768f)
    }

    /** Keyframe times near a position; lossless cuts can only start there. */
    suspend fun keyframesAround(ref: InputRef, atMs: Long, windowMs: Long = 15_000): List<Long> = runCatching {
        ff.probeRaw(listOf("-select_streams", "v:0", "-skip_frame", "nokey", "-read_intervals", "${sec(max(0, atMs - windowMs))}%${sec(atMs + windowMs)}", "-show_entries", "frame=pts_time", "-of", "csv=p=0", "-i", input(0)), listOf(ref))
            .lineSequence().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull()?.let { t -> (t * 1000).toLong() } }.distinct().sorted().toList()
    }.getOrDefault(emptyList())

    fun file(name: String) = File(context.cacheDir, "preview/$name").apply { parentFile?.mkdirs() }

    private fun sec(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
}
