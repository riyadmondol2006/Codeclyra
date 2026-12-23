package com.riyadm.codeclyra.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.riyadm.codeclyra.engine.JobFailure
import com.riyadm.codeclyra.media.InputRef
import com.riyadm.codeclyra.media.Kind
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Moves finished files from the work folder to where the user wants them. */
class Publisher(private val context: Context) {
    private val resolver get() = context.contentResolver

    /** What the job in progress has saved so far; the queue clears it once the job is recorded as finished. */
    val journal = Journal(File(context.noBackupFilesDir, "publishing.json"))

    @Volatile private var stopped = false
    private var writing: Uri? = null

    fun begin(job: String) { journal.begin(job); stopped = false }

    /** Breaks off a copy that is under way. */
    fun stop() { stopped = true }

    /** Removes everything the current job has saved. */
    fun takeBack() {
        val e = journal.entry ?: return
        (e.done.map { it.uri } + e.open).filter { it.isNotEmpty() }.forEach { delete(it.toUri()) }
        journal.clear()
    }

    private class Item(val file: File, val name: String, val mime: String, val kind: Kind, val image: Boolean, val durationMs: Long, val dateMs: Long?) {
        val size = file.length()
        fun hasPictures(): Boolean = kind != Kind.AUDIO && runCatching {
            val r = MediaMetadataRetriever()
            try { r.setDataSource(file.path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != null || r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == null } finally { r.release() }
        }.getOrDefault(true)
        fun saved(uri: Uri, name: String?, place: String) = OutputFile(uri.toString(), name ?: this.name, size, mime, kind, durationMs, place)
    }

    private sealed interface Place
    private data class Tree(val uri: Uri) : Place
    private data class Shelved(val spot: Spot) : Place
    private data class Folder(val dir: File) : Place

    fun publish(file: File, name: String, kind: Kind, settings: AppSettings, original: InputRef?, durationMs: Long, dateMs: Long?): OutputFile {
        val ext = file.extension.lowercase(Locale.ROOT)
        val image = ext in IMAGES
        // Android takes every .mp4 for a video, also one that holds only sound.
        val shelved = if (ext == "mp4") Kind.VIDEO else kind
        val item = Item(file, "${sanitize(name)}.$ext", mimeFor(ext, shelved, image), shelved, image, durationMs, dateMs)
        val chosen = when (settings.saveTo) {
            SaveTo.FOLDER -> settings.folderUri.takeIf { it.isNotEmpty() }?.let { Tree(it.toUri()) }
            SaveTo.NEXT_TO_ORIGINAL -> original?.let(::besides)
            SaveTo.DEFAULT -> null
        }
        // The work may have taken hours, so a removed SD card or a folder that takes no new files must not cost the result.
        var last: Exception? = null
        for (place in (listOfNotNull(chosen) + usual(item, ext)).distinct()) {
            if (stopped) throw CancellationException("Stopped while saving")
            try {
                val out = when (place) {
                    is Tree -> intoTree(item, place.uri)
                    is Shelved -> if (Build.VERSION.SDK_INT >= 29) intoMediaStore(item, place.spot) else continue
                    is Folder -> intoFolder(item, place.dir)
                }.copy(kind = kind, elsewhere = settings.saveTo != SaveTo.DEFAULT && place != chosen)
                writing = null
                journal.closed(out)
                return out
            } catch (e: Exception) {
                writing?.let(::delete)
                writing = null
                journal.dropped()
                if (e is CancellationException) throw e
                last = e
            }
        }
        journal.failed()
        if (last != null && outOfSpace(last)) throw JobFailure(JobError.NO_SPACE, last.toString())
        throw IOException("Could not save ${item.name}: $last", last)
    }

    /** Where files go when nothing else was chosen, followed by places that accept anything. */
    private fun usual(item: Item, ext: String): List<Place> {
        val dir = when {
            item.image -> "${Environment.DIRECTORY_PICTURES}/$APP_DIR"
            item.kind == Kind.AUDIO -> "${if (ext == "m4r") Environment.DIRECTORY_RINGTONES else Environment.DIRECTORY_MUSIC}/$APP_DIR"
            else -> "${Environment.DIRECTORY_MOVIES}/$APP_DIR"
        }
        // Android does not accept some types (such as VOB) as media. Downloads takes any file.
        if (Build.VERSION.SDK_INT >= 29) return listOf(Shelved(Spot(MediaStore.VOLUME_EXTERNAL_PRIMARY, dir)), Shelved(Spot(MediaStore.VOLUME_EXTERNAL_PRIMARY, "${Environment.DIRECTORY_DOWNLOADS}/$APP_DIR", any = true)))
        @Suppress("DEPRECATION")
        val shared = File(Environment.getExternalStorageDirectory(), dir)
        // Without the storage permission only the app's own folder is left. File managers can still open it on these versions.
        return listOfNotNull(Folder(shared), context.getExternalFilesDir(null)?.let { Folder(File(it, dir)) })
    }

    // region ---- the three ways to write ----

    private fun started(uri: Uri) { writing = uri; journal.opened(uri.toString()) }

    private fun intoTree(item: Item, uri: Uri): OutputFile {
        val tree = DocumentFile.fromTreeUri(context, uri)
        if (tree == null || !tree.exists() || !tree.canWrite()) throw IOException("The chosen folder is gone")
        val names = HashSet<String>()
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree.uri, DocumentsContract.getDocumentId(tree.uri)), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { while (it.moveToNext()) it.getString(0)?.let { n -> names += n.lowercase(Locale.ROOT) } }
        val free = uniqueName(item.name) { it.lowercase(Locale.ROOT) in names }
        // A generic type stops the provider from adding a second extension.
        val type = if (MimeTypeMap.getSingleton().getExtensionFromMimeType(item.mime) == item.file.extension.lowercase(Locale.ROOT)) item.mime else "application/octet-stream"
        val doc = tree.createFile(type, free) ?: throw IOException("Cannot create a file in the chosen folder")
        started(doc.uri)
        copy(item.file, doc.uri)
        return item.saved(doc.uri, doc.name ?: free, tree.name.orEmpty())
    }

    @RequiresApi(29)
    private fun intoMediaStore(item: Item, spot: Spot): OutputFile {
        val base = when (shelf(spot.dir, item.kind, item.image, spot.any)) {
            Shelf.IMAGES -> MediaStore.Images.Media.getContentUri(spot.volume)
            Shelf.AUDIO -> MediaStore.Audio.Media.getContentUri(spot.volume)
            Shelf.VIDEO -> MediaStore.Video.Media.getContentUri(spot.volume)
            Shelf.DOWNLOADS -> MediaStore.Downloads.getContentUri(spot.volume)
            null -> throw IOException("${spot.dir} cannot hold this type of file")
        }
        fun insert(name: String) = resolver.insert(base, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (spot.any) "application/octet-stream" else item.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, spot.dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })
        fun show(uri: Uri, name: String?) = resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0); if (name != null) put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null)

        // Android numbers equal names itself but gives up after about thirty of them.
        val uri = (try { insert(item.name) } catch (_: IllegalStateException) { insert(stamped(item.name)) }) ?: throw IOException("Could not create ${item.name}")
        started(uri)
        copy(item.file, uri)
        val shown = try { show(uri, null) } catch (_: IllegalStateException) { show(uri, stamped(item.name)) }
        if (shown == 0) throw IOException("${item.name} disappeared while it was saved")

        var out = item.saved(uri, null, spot.dir)
        var path: String? = null
        runCatching {
            // The second address finds the file in whatever list Android has put it by now.
            for (at in listOf(uri, MediaStore.Files.getContentUri(spot.volume, ContentUris.parseId(uri)))) if (path == null) resolver.query(at, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA), null, null, null)?.use {
                if (it.moveToFirst()) { out = item.saved(uri, it.getString(0), spot.dir); path = it.getString(1) }
            }
        }
        // Galleries sort by file date, so give the copy the age of the original.
        val real = path
        if (item.dateMs != null && real != null) runCatching { File(real).setLastModified(item.dateMs) }
        if (real != null && base == MediaStore.Video.Media.getContentUri(spot.volume) && !item.hasPictures()) {
            // Android sees that this .mp4 holds only sound and moves it to its audio list, where it has another address.
            val moved = CompletableFuture<Uri?>()
            MediaScannerConnection.scanFile(context, arrayOf(real), null) { _, now -> moved.complete(now) }
            runCatching { moved.get(10, TimeUnit.SECONDS) }.getOrNull()?.let { out = out.copy(uri = it.toString()) }
        } else if (item.dateMs != null && real != null) MediaScannerConnection.scanFile(context, arrayOf(real), null, null)
        return out
    }

    private fun intoFolder(item: Item, dir: File): OutputFile {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create $dir")
        val f = File(dir, uniqueName(item.name) { File(dir, it).exists() })
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        started(uri)
        copy(item.file, ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY))
        if (item.dateMs != null) f.setLastModified(item.dateMs)
        MediaScannerConnection.scanFile(context, arrayOf(f.path), arrayOf(item.mime), null)
        @Suppress("DEPRECATION")
        return item.saved(uri, f.name, dir.path.removePrefix(Environment.getExternalStorageDirectory().path + "/"))
    }

    // endregion

    private fun copy(from: File, to: Uri) = copy(from, resolver.openFileDescriptor(to, "w") ?: throw IOException("Cannot write to $to"))

    private fun copy(from: File, to: ParcelFileDescriptor) = ParcelFileDescriptor.AutoCloseOutputStream(to).use { o ->
        FileInputStream(from).use { i ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                if (stopped) throw CancellationException("Stopped while saving")
                val n = i.read(buffer)
                if (n < 0) break
                o.write(buffer, 0, n)
            }
        }
        // The work folder is deleted next, so the copy has to be on the disk by now. Pipes from cloud folders have no such notion.
        try { Os.fsync(to.fileDescriptor) } catch (e: ErrnoException) { if (e.errno != OsConstants.EINVAL && e.errno != OsConstants.EROFS && e.errno != OsConstants.ENOTSUP) throw IOException(e.message, e) }
        val written = to.statSize
        if (written in 0 until from.length()) throw IOException("Only $written of ${from.length()} bytes were saved")
    }

    private fun delete(uri: Uri) {
        runCatching { if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.deleteDocument(resolver, uri) else resolver.delete(uri, null, null) }
    }

    // region ---- the folder of the original ----

    private fun besides(ref: InputRef): Place? {
        val uri = ref.uri.toUri()
        val document = runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)
        val fromId = if (document && uri.authority == "com.android.externalstorage.documents") spotFromDocument(DocumentsContract.getDocumentId(uri)) else null
        if (Build.VERSION.SDK_INT >= 29) {
            val known = galleryUri(context, uri)?.let { m ->
                runCatching {
                    resolver.query(m, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0)?.trimEnd('/')?.takeIf { d -> d.isNotEmpty() }?.let { d -> Spot(it.getString(1) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY, d) } else null
                    }
                }.getOrNull()
            }
            return (known ?: fromId)?.let(::Shelved)
        }
        @Suppress("DEPRECATION")
        val dir = if (fromId != null) File(Environment.getExternalStorageDirectory(), fromId.dir).takeIf { fromId.volume == PRIMARY }
        else runCatching {
            resolver.query(galleryUri(context, uri) ?: uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0)?.let { p -> File(p).parentFile } else null }
        }.getOrNull()
        return dir?.takeIf { it.canWrite() }?.let(::Folder)
    }

    // endregion

    /** A folder on one of the phone's drives, as MediaStore names them. */
    internal data class Spot(val volume: String, val dir: String, /** Store it as a plain file instead of as media. */ val any: Boolean = false)

    internal enum class Shelf { IMAGES, AUDIO, VIDEO, DOWNLOADS }

    companion object {
        const val APP_DIR = "Codeclyra"
        internal const val PRIMARY = "external_primary"
        private val IMAGES = setOf("gif", "webp", "jpg", "png")
        private val AUDIO_DIRS = setOf("Music", "Ringtones", "Podcasts", "Audiobooks", "Recordings", "Alarms", "Notifications")

        /** The part of MediaStore that may hold this kind of file in [dir], or null when Android would refuse it. */
        internal fun shelf(dir: String, kind: Kind, image: Boolean, any: Boolean = false): Shelf? {
            val top = dir.substringBefore('/')
            return when {
                top == "Download" -> Shelf.DOWNLOADS
                any -> null
                image -> Shelf.IMAGES.takeIf { top == "Pictures" || top == "DCIM" }
                kind == Kind.AUDIO -> Shelf.AUDIO.takeIf { top in AUDIO_DIRS }
                else -> Shelf.VIDEO.takeIf { top == "Movies" || top == "DCIM" || top == "Pictures" }
            }
        }

        /** Reads the folder out of a file browser id such as "1A2B-3C4D:DCIM/Camera/clip.mp4". */
        internal fun spotFromDocument(id: String): Spot? {
            val drive = id.substringBefore(':', "")
            val dir = id.substringAfter(':', "").substringBeforeLast('/', "")
            return if (drive.isEmpty() || dir.isEmpty()) null else Spot(if (drive == "primary") PRIMARY else drive.lowercase(Locale.ROOT), dir)
        }

        internal fun outOfSpace(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(8).any { "ENOSPC" in it.message.orEmpty() || "No space left" in it.message.orEmpty() }

        fun mimeFor(ext: String, kind: Kind, image: Boolean = false, lookup: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }): String {
            when (ext) {
                "m4a", "m4b" -> return "audio/mp4"
                // With audio/mp4 Android would rename the file to .m4r.m4a.
                "m4r" -> return "audio/x-m4r"
                "mka" -> return "audio/x-matroska"
                "opus", "ogg" -> return "audio/ogg"
                "3gp" -> return "video/3gpp"
                "ts" -> return "video/mp2ts"
                "mts", "m2ts" -> return "video/x-$ext"
            }
            val prefix = if (image) "image/" else if (kind == Kind.AUDIO) "audio/" else "video/"
            return lookup(ext)?.takeIf { it.startsWith(prefix) } ?: "${prefix}x-$ext"
        }

        fun sanitize(s: String): String {
            val clean = s.map { if (it in "\\/:*?\"<>|" || it.code < 32 || it.code == 127) '_' else it }.joinToString("").trim().trimStart('.')
            // File systems count bytes, and names in many scripts use three per letter.
            var out = clean.ifEmpty { "output" }
            // An emoji is two chars; half of one is not a valid name.
            out = shorten(out, 200)
            return out.trimEnd()
        }

        fun uniqueName(full: String, taken: (String) -> Boolean): String {
            if (!taken(full)) return full
            return (1..9999).asSequence().map { numbered(full, " ($it)") }.firstOrNull { !taken(it) } ?: stamped(full)
        }

        private fun numbered(full: String, mark: String): String {
            val dot = full.lastIndexOf('.').takeIf { it > 0 } ?: full.length
            return full.substring(0, dot) + mark + full.substring(dot)
        }

        private fun stamped(full: String) = numbered(full, SimpleDateFormat("_yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date()))

        fun fromPattern(pattern: String, name: String, tool: String, res: String, codec: String): String {
            val now = Date()
            // An empty part takes the separator in front of it along.
            fun String.fill(key: String, value: String) = if (value.isEmpty()) replace(Regex("[_ -]*\\{$key\\}"), "") else replace("{$key}", value)
            return pattern.fill("tool", tool).fill("res", res).fill("codec", codec)
                .fill("date", SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(now)).fill("time", SimpleDateFormat("HH-mm-ss", Locale.ROOT).format(now))
                // The name goes in last, so that its own dashes and braces stay as they are.
                .trim('_', ' ', '-').let { it.replace("{name}", shorten(name, 190 - it.replace("{name}", "").encodeToByteArray().size)) }.ifBlank { name }
        }

        /** Cuts whole characters off the end until the text fits. Long names lose their own end this way, not what the pattern adds. */
        private fun shorten(text: String, bytes: Int): String {
            var out = text
            while (out.encodeToByteArray().size > bytes) out = out.dropLast(if (out.length > 1 && out[out.length - 1].isLowSurrogate() && out[out.length - 2].isHighSurrogate()) 2 else 1)
            return out
        }
    }
}
