package com.riyadm.codeclyra.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.GALLERY_DOCUMENTS
import com.riyadm.codeclyra.data.OutputFile
import com.riyadm.codeclyra.data.Publisher
import com.riyadm.codeclyra.data.galleryUri
import java.io.File

fun shareFiles(c: Context, files: List<OutputFile>) {
    if (files.isEmpty()) return
    val uris = ArrayList(files.map { it.uri.toUri() })
    val type = files.map { it.mime }.distinct().singleOrNull() ?: files.map { it.mime.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    // The grant has to be explicit from Android 18 on, and the clip carries it to the chosen app.
    i.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    launch(c, Intent.createChooser(i, null))
}

fun openFile(c: Context, f: OutputFile) = launch(c, Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(f.uri.toUri(), f.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))

private fun launch(c: Context, i: Intent) = try { c.startActivity(i) } catch (_: Exception) { toast(c, R.string.no_app) }

/** The page where Android lets people choose how much this app may do in the background. Asking for it directly is reserved for other kinds of apps on Google Play. */
fun openBatterySettings(c: Context) {
    val app = "package:${c.packageName}".toUri()
    // Android 12 and later open the battery page itself, everything else the app's page that leads to it.
    runCatching { c.startActivity(Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL", app)) }
        .onFailure { launch(c, Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) }
}

fun toast(c: Context, res: Int) = Toast.makeText(c, res, Toast.LENGTH_SHORT).show()

/** Whether Android can delete this file for us, now or after asking the user. */
fun canDelete(uri: String): Boolean {
    val u = uri.toUri()
    return u.authority == MediaStore.AUTHORITY || (u.authority?.endsWith(".documents") == true)
}

/**
 * Deletes files, asking through Android's own dialog where that is required.
 * [onDone] receives the addresses that are gone.
 */
@Composable
fun rememberDeleter(onDone: (List<String>) -> Unit): (List<String>) -> Unit {
    val c = LocalContext.current
    val done by rememberUpdatedState(onDone)
    // Saved, because turning the phone while Android's dialog is open recreates this screen.
    val pending = rememberSaveable { mutableStateOf(emptyList<String>()) }
    val again = remember { arrayOfNulls<(List<String>) -> Unit>(1) }
    val confirm = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val asked = pending.value
        pending.value = emptyList()
        if (r.resultCode == Activity.RESULT_OK) {
            // The dialog has deleted them already.
            done(asked)
        }
    }
    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val asked = pending.value
        pending.value = emptyList()
        if (ok) again[0]?.invoke(asked) else toast(c, R.string.delete_failed)
    }
    return remember(c) {
        val run: (List<String>) -> Unit = run@{ uris ->
            val gone = mutableListOf<String>()
            val ask = mutableListOf<Pair<String, Uri>>()
            uris.forEach { s ->
                val u = s.toUri()
                val m = galleryUri(c, u) ?: u
                try {
                    if (deleteNow(c, u, m)) gone += s
                } catch (_: SecurityException) {
                    if (m.authority == MediaStore.AUTHORITY) ask += s to m
                } catch (_: Exception) {
                }
            }
            if (gone.isNotEmpty()) done(gone)
            // Android 10 also offers to allow single files, but then it only takes them out of the gallery and leaves
            // them on the phone. With the storage permission, which comes with reading and needs no new question, it deletes them.
            if (Build.VERSION.SDK_INT == 29 && ask.isNotEmpty() && ContextCompat.checkSelfPermission(c, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                pending.value = ask.map { it.first }
                storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return@run
            }
            val sender = if (ask.isEmpty() || Build.VERSION.SDK_INT < 30) null else runCatching { MediaStore.createDeleteRequest(c.contentResolver, ask.map { it.second }).intentSender }.getOrNull()
            if (sender != null) {
                pending.value = ask.map { it.first }
                runCatching { confirm.launch(IntentSenderRequest.Builder(sender).build()) }.onFailure { pending.value = emptyList(); toast(c, R.string.delete_failed) }
            } else if (gone.size < uris.size) toast(c, R.string.delete_failed)
        }
        again[0] = run
        run
    }
}

private fun deleteNow(c: Context, u: Uri, gallery: Uri): Boolean {
    // Android 11 and later ask about gallery files in one dialog, so those skip the direct way.
    if (DocumentsContract.isDocumentUri(c, u) && (gallery == u || Build.VERSION.SDK_INT < 30 || u.authority != GALLERY_DOCUMENTS)) try {
        return DocumentsContract.deleteDocument(c.contentResolver, u)
    } catch (e: SecurityException) {
        // The file browser lends the right to delete only until the app is closed. After that the gallery can still ask.
        if (gallery == u) throw e
    }
    return deleteFile(c, gallery)
}

private fun deleteFile(c: Context, u: Uri): Boolean {
    val path = ownPath(c, u)
    val ok = c.contentResolver.delete(u, null, null) > 0
    // Before Android 10 results are plain files, and the gallery has to be told that one is gone.
    if (ok && path != null) MediaScannerConnection.scanFile(c, arrayOf(path.path), null, null)
    return ok
}

/** The plain file behind an address of this app's own provider, which is how results are stored before Android 10. */
private fun ownPath(c: Context, u: Uri): File? {
    if (u.authority != "${c.packageName}.files" || u.pathSegments.firstOrNull() != "external") return null
    return File(Environment.getExternalStorageDirectory(), u.pathSegments.drop(1).joinToString("/"))
}

/** Renames a finished file; returns its new name, or null when Android refused. */
fun renameFile(c: Context, f: OutputFile, name: String): OutputFile? {
    val full = Publisher.sanitize(name) + "." + f.name.substringAfterLast('.')
    if (full == f.name) return f
    val u = f.uri.toUri()
    return runCatching {
        val old = ownPath(c, u)
        when {
            old != null -> {
                val new = File(old.parentFile, full)
                // Android would silently replace a file that already has this name.
                if (new.exists() || !old.renameTo(new)) return@runCatching null
                MediaScannerConnection.scanFile(c, arrayOf(old.path, new.path), null, null)
                f.copy(uri = FileProvider.getUriForFile(c, "${c.packageName}.files", new).toString(), name = full)
            }
            DocumentsContract.isDocumentUri(c, u) -> DocumentsContract.renameDocument(c.contentResolver, u, full)?.let { f.copy(uri = it.toString(), name = shownName(c, it) ?: full) }
            c.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, full) }, null, null) > 0 -> f.copy(name = shownName(c, u) ?: full)
            else -> null
        }
    }.getOrNull()
}

/** Android adds a number when the name was taken. */
private fun shownName(c: Context, u: Uri): String? = runCatching { c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()

fun exists(c: Context, uri: String): Boolean = runCatching { c.contentResolver.openFileDescriptor(uri.toUri(), "r")?.use { true } ?: false }.getOrDefault(false)
