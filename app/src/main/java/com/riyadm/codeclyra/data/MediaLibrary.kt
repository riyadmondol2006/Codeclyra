package com.riyadm.codeclyra.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LibraryItem(
    val uri: Uri,
    val name: String,
    val size: Long,
    val durationMs: Long,
    val dateMs: Long,
    val width: Int,
    val height: Int,
    val folderId: String,
    val folder: String,
    val artist: String,
    val kind: Kind,
) {
    fun toRef() = InputRef(uri.toString(), name, size, durationMs, kind)
}

data class LibraryFolder(val id: String, val name: String, val count: Int, val cover: LibraryItem)

class MediaLibrary(private val context: Context) {

    suspend fun load(kind: Kind): List<LibraryItem> = withContext(Dispatchers.IO) {
        val base = if (kind == Kind.VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val modern = Build.VERSION.SDK_INT >= 29
        val cols = buildList {
            addAll(listOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, "duration"))
            if (kind == Kind.VIDEO) addAll(listOfNotNull(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, "orientation".takeIf { Build.VERSION.SDK_INT >= 30 })) else add(MediaStore.Audio.Media.ARTIST)
            if (modern) addAll(listOf("bucket_id", "bucket_display_name")) else add(MediaStore.MediaColumns.DATA)
        }
        val out = mutableListOf<LibraryItem>()
        runCatching {
            context.contentResolver.query(base, cols.toTypedArray(), "${MediaStore.MediaColumns.SIZE} > 0", null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
                fun col(n: String) = c.getColumnIndex(n)
                val id = col(MediaStore.MediaColumns._ID); val name = col(MediaStore.MediaColumns.DISPLAY_NAME); val size = col(MediaStore.MediaColumns.SIZE)
                val date = col(MediaStore.MediaColumns.DATE_MODIFIED); val dur = col("duration"); val w = col(MediaStore.MediaColumns.WIDTH); val h = col(MediaStore.MediaColumns.HEIGHT); val turn = col("orientation")
                val artist = col(MediaStore.Audio.Media.ARTIST); val bid = col("bucket_id"); val bname = col("bucket_display_name"); val data = col(MediaStore.MediaColumns.DATA)
                while (c.moveToNext()) {
                    // The gallery stores the size before turning.
                    val (across, down) = if (turn >= 0 && c.getInt(turn) % 180 != 0) h to w else w to h
                    val parent = if (data >= 0) c.getString(data)?.substringBeforeLast('/', "") else null
                    out += LibraryItem(
                        uri = ContentUris.withAppendedId(base, c.getLong(id)),
                        name = c.getString(name) ?: "?", size = c.getLong(size), durationMs = if (dur >= 0) c.getLong(dur) else 0, dateMs = c.getLong(date) * 1000,
                        width = if (across >= 0) c.getInt(across) else 0, height = if (down >= 0) c.getInt(down) else 0,
                        folderId = (if (bid >= 0) c.getString(bid) else parent) ?: "", folder = (if (bname >= 0) c.getString(bname) else parent?.substringAfterLast('/')) ?: "/",
                        artist = if (artist >= 0) c.getString(artist)?.takeIf { it != "<unknown>" }.orEmpty() else "", kind = kind,
                    )
                }
            }
        }
        out
    }

    /** Describes a file that came from the system picker, another app or a share. */
    suspend fun describe(uri: Uri): InputRef = withContext(Dispatchers.IO) {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = 0L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) { it.getString(0)?.let { n -> name = n }; if (!it.isNull(1)) size = it.getLong(1) }
            }
        }
        if (size == 0L) runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { size = it.statSize.coerceAtLeast(0) } }
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val ext = name.substringAfterLast('.', "").lowercase()
        val audio = mime.startsWith("audio/") || (!mime.startsWith("video/") && ext in AUDIO_EXT)
        InputRef(uri.toString(), name, size, 0, if (audio) Kind.AUDIO else Kind.VIDEO)
    }

    companion object {
        val AUDIO_EXT = setOf("flac", "ogg", "oga", "aac", "mp3", "mp2", "wma", "amr", "wav", "m4a", "m4b", "m4r", "opus", "ac3", "eac3", "aiff", "aif", "mka", "ape", "wv", "dts", "caf")
    }
}
