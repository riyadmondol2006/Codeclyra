package com.riyadm.codeclyra.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import com.riyadm.codeclyra.media.JobSpec
import java.util.concurrent.ConcurrentHashMap

/** Every file a job reads, apart from the result of earlier steps. */
fun JobSpec.uris(): List<String> = (inputs.map { it.uri } + tracks.externalAudio.map { it.uri } + tracks.externalSubtitles.map { it.uri } + listOfNotNull(meta.coverUri, video.watermark?.imageUri)).distinct()

/**
 * Holds on to files that belong to other apps for as long as a job may need them.
 *
 * A file that was shared to the app is only readable until the screen that received it closes, and a job
 * can wait in the queue for hours. Where the other app offers lasting access it is taken, which survives a
 * restart of the phone. Otherwise the app passes its access on to itself, which lasts until the phone restarts.
 */
class Access(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val own: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Must run while the screen that received the files is still open. */
    fun keep(uris: Collection<String>, folder: String) {
        uris.map { it.toUri() }.filter { it.scheme == ContentResolver.SCHEME_CONTENT }.forEachIndexed { i, u ->
            // Android remembers 512 of these per app and forgets the oldest, which would be the output folder.
            if (i % 100 == 0) refresh(folder)
            runCatching { resolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            runCatching { context.grantUriPermission(context.packageName, u, Intent.FLAG_GRANT_READ_URI_PERMISSION); own += u.toString() }
        }
    }

    private fun refresh(folder: String) {
        if (folder.isNotEmpty()) runCatching { resolver.takePersistableUriPermission(folder.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
    }

    /** Lets go of files that no job in [used] refers to any more. Recent ones stay, because they may belong to a job being set up. */
    fun release(used: Set<String>) {
        val before = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        runCatching {
            resolver.persistedUriPermissions.filter { !it.isWritePermission && it.persistedTime < before && it.uri.toString() !in used }
                .forEach { p -> runCatching { resolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        }
        if (Build.VERSION.SDK_INT >= 26) own.filter { it !in used }.forEach { u ->
            own -= u
            // Lasting access shares its record with this one, and is handled above.
            if (resolver.persistedUriPermissions.none { it.uri.toString() == u }) runCatching { context.revokeUriPermission(context.packageName, u.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}

const val GALLERY_DOCUMENTS = "com.android.providers.media.documents"
private const val PICKER_ON_DEVICE = "com.android.providers.media.photopicker"

/**
 * The gallery entry behind an address from a file browser or the photo picker, or null. Only gallery entries
 * tell their folder, and only they can be offered for deletion.
 */
fun galleryUri(c: Context, uri: Uri): Uri? = when {
    uri.authority == MediaStore.AUTHORITY -> when {
        uri.pathSegments.firstOrNull()?.startsWith("picker") != true -> uri
        // The photo picker hides the folder, but for files on the phone the number is that of the gallery entry.
        PICKER_ON_DEVICE in uri.pathSegments -> uri.lastPathSegment?.toLongOrNull()?.let { ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, it) }
        else -> null
    }
    !runCatching { DocumentsContract.isDocumentUri(c, uri) }.getOrDefault(false) -> null
    // Android 10 cannot look these up, but their names say it all.
    uri.authority == GALLERY_DOCUMENTS && Build.VERSION.SDK_INT < 30 -> galleryEntry(DocumentsContract.getDocumentId(uri))
        ?.let { (type, id) -> ContentUris.withAppendedId(if (type == "video") MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id) }
    Build.VERSION.SDK_INT >= 29 -> runCatching { MediaStore.getMediaUri(c, uri)?.let { typed(c, it) } }.getOrNull()
    else -> null
}

/** Android only lets people allow the deletion of an entry that is addressed as a video or as audio, not as a plain file. */
private fun typed(c: Context, uri: Uri): Uri {
    val (volume, shelf, id) = uri.pathSegments.takeIf { it.size == 3 } ?: return uri
    if (Build.VERSION.SDK_INT < 29 || shelf != "file") return uri
    val base = when (c.contentResolver.getType(uri)?.substringBefore('/')) {
        "video" -> MediaStore.Video.Media.getContentUri(volume)
        "audio" -> MediaStore.Audio.Media.getContentUri(volume)
        else -> return uri
    }
    return ContentUris.withAppendedId(base, id.toLong())
}

/** Splits the name of a gallery document such as "video:28". */
internal fun galleryEntry(document: String): Pair<String, Long>? {
    val type = document.substringBefore(':', "").takeIf { it == "video" || it == "audio" } ?: return null
    return document.substringAfter(':').toLongOrNull()?.let { type to it }
}
