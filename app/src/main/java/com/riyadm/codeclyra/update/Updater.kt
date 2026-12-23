package com.riyadm.codeclyra.update

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import com.riyadm.codeclyra.BuildConfig
import com.riyadm.codeclyra.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY, INSTALLING }
enum class UpdateProblem { OFFLINE, DOWNLOAD, SIGNATURE, INSTALL, BUSY }

data class UpdateState(val phase: UpdatePhase = UpdatePhase.IDLE, val info: UpdateInfo? = null, val size: Long = 0, val loaded: Long = 0, val problem: UpdateProblem? = null)

/**
 * Looks for new versions among the releases on GitHub, and installs them.
 *
 * The only things ever requested are the description of the newest release, once a day, and the APK after the person
 * asked for it. Nothing about them or their files is sent. The APK must match the checksum in the description and carry
 * the signature of the installed app before Android gets to see it.
 */
class Updater(private val app: Context, private val settings: Settings, private val scope: CoroutineScope, private val busy: () -> Boolean) {
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state
    private val folder = File(app.cacheDir, "update")
    private var work: Job? = null

    private val installed = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                    runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { back(UpdateProblem.INSTALL) }
                }
                PackageInstaller.STATUS_SUCCESS -> Unit // Android ends the old version in this moment.
                PackageInstaller.STATUS_FAILURE_ABORTED -> back(null)
                PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> back(UpdateProblem.SIGNATURE)
                else -> back(UpdateProblem.INSTALL)
            }
        }
    }

    init {
        ContextCompat.registerReceiver(app, installed, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun back(problem: UpdateProblem?) = _state.update { it.copy(phase = UpdatePhase.READY, problem = problem) }

    /** Runs when the app is opened. Asks at most once a day, and only when that is wanted. */
    fun checkNow() {
        scope.launch {
            val s = settings.state.first { it.loaded }
            if (!s.autoUpdate) return@launch
            // What was found earlier is offered again without asking GitHub again.
            offer(s.foundUpdate)?.let { _state.compareAndSet(UpdateState(), it) }
            if (System.currentTimeMillis() - s.lastUpdateCheck !in 0..DAY_MS) check(byHand = false)
        }
    }

    fun check(byHand: Boolean = true) {
        val before = _state.value
        if (before.phase !in setOf(UpdatePhase.IDLE, UpdatePhase.UP_TO_DATE, UpdatePhase.AVAILABLE)) return
        // Nobody asked for the daily check, so it shows only when it finds something.
        val during = if (byHand) UpdateState(UpdatePhase.CHECKING) else before
        _state.value = during
        scope.launch(Dispatchers.IO) {
            val after = try {
                val text = connect(BuildConfig.UPDATE_URL).run { try { inputStream.bufferedReader().use { r -> CharArray(MAX_TEXT).let { b -> var n = 0; while (n < b.size) { val k = r.read(b, n, b.size - n); if (k < 0) break; n += k }; String(b, 0, n) } } } finally { disconnect() } }
                UpdateInfo.parse(text) ?: throw IOException("Not a release description")
                val offer = offer(text)
                settings.update { it.copy(lastUpdateCheck = System.currentTimeMillis(), foundUpdate = if (offer != null) text else "") }
                offer ?: UpdateState(if (byHand) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (byHand) UpdateState(UpdatePhase.IDLE, problem = UpdateProblem.OFFLINE) else before
            }
            // Unless a download of the version found earlier has begun in the meantime.
            _state.compareAndSet(during, after)
        }
    }

    /** What to show for the release described by [text], or null when it is not newer or does not run on this phone. */
    private fun offer(text: String): UpdateState? {
        val info = UpdateInfo.parse(text)?.takeIf { it.versionCode > BuildConfig.VERSION_CODE } ?: return null
        return info.fileFor(abis())?.let { UpdateState(UpdatePhase.AVAILABLE, info, it.size) }
    }

    /** Downloads the new version and then offers it to Android. */
    fun download() {
        val info = _state.value.info ?: return
        val file = info.fileFor(abis()) ?: return
        if (_state.value.phase !in setOf(UpdatePhase.AVAILABLE, UpdatePhase.READY)) return
        val apk = File(folder, "codeclyra.apk")
        _state.value = UpdateState(UpdatePhase.DOWNLOADING, info, file.size)
        work = scope.launch(Dispatchers.IO) {
            try {
                folder.deleteRecursively(); folder.mkdirs()
                val hash = MessageDigest.getInstance("SHA-256")
                val c = connect(file.url)
                try {
                    c.inputStream.use { from -> apk.outputStream().use { to ->
                        val part = ByteArray(1 shl 16)
                        var done = 0L; var shown = 0L
                        while (true) {
                            if (!isActive) throw CancellationException()
                            val n = from.read(part); if (n < 0) break
                            to.write(part, 0, n); hash.update(part, 0, n); done += n
                            if (done > file.size) throw IOException("Longer than announced")
                            if (done - shown > file.size / 200) { shown = done; _state.update { it.copy(loaded = done) } }
                        }
                    } }
                } finally { c.disconnect() }
                if (hash.digest().joinToString("") { "%02x".format(it) } != file.sha256) throw IOException("The checksum does not match")
                val problem = if (belongsHere(apk, info)) null else UpdateProblem.SIGNATURE
                _state.value = UpdateState(if (problem == null) UpdatePhase.READY else UpdatePhase.AVAILABLE, info, file.size, file.size, problem)
                if (problem == null) install()
            } catch (_: Exception) {
                folder.deleteRecursively()
                // A cancelled download has set its own state already.
                if (isActive) _state.value = UpdateState(UpdatePhase.AVAILABLE, info, file.size, problem = UpdateProblem.DOWNLOAD)
            }
        }
    }

    fun cancel() {
        work?.cancel()
        _state.update { UpdateState(UpdatePhase.AVAILABLE, it.info, it.size) }
    }

    /** False when Android first wants permission for this app to install others. */
    fun mayInstall() = Build.VERSION.SDK_INT < 26 || app.packageManager.canRequestPackageInstalls()

    /** Hands the downloaded APK to Android, which asks the person and then replaces this app. */
    fun install() {
        val apk = File(folder, "codeclyra.apk")
        if (_state.value.phase != UpdatePhase.READY || !apk.exists()) return
        // Replacing the app ends everything it is doing.
        if (busy()) { back(UpdateProblem.BUSY); return }
        if (!mayInstall()) { back(null); return }
        _state.update { it.copy(phase = UpdatePhase.INSTALLING, problem = null) }
        scope.launch(Dispatchers.IO) {
            try {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName); setSize(apk.length())
                    // After the first update from inside the app, Android may skip its question.
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { s ->
                    s.openWrite("codeclyra", 0, apk.length()).use { to -> apk.inputStream().use { it.copyTo(to, 1 shl 16) }; s.fsync(to) }
                    @SuppressLint("InlinedApi") val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    settings.updateNow { it.copy(updatingTo = _state.value.info?.versionCode ?: 0) }
                    s.commit(PendingIntent.getBroadcast(app, id, Intent(ACTION).setPackage(app.packageName), flags).intentSender)
                }
            } catch (_: Exception) { back(UpdateProblem.INSTALL) }
        }
    }

    /** The right app, the announced version, and signed by the same person as this one. */
    @Suppress("DEPRECATION")
    private fun belongsHere(apk: File, info: UpdateInfo): Boolean = runCatching {
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        fun signers(p: PackageInfo) = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures).orEmpty().map { it.toCharsString() }.toSet()
        val new = app.packageManager.getPackageArchiveInfo(apk.path, flag) ?: return false
        new.packageName == app.packageName && PackageInfoCompat.getLongVersionCode(new) == info.versionCode.toLong() &&
            signers(new).let { it.isNotEmpty() && it == signers(app.packageManager.getPackageInfo(app.packageName, flag)) }
    }.getOrDefault(false)

    private fun abis() = (if (android.os.Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).toList()

    /** Follows the redirects of GitHub's download addresses, but never to an unprotected one. */
    private fun connect(address: String): HttpURLConnection {
        var url = URL(address)
        repeat(6) {
            if (url.protocol != "https" && !BuildConfig.DEBUG) throw IOException("Not a protected address")
            val c = url.openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000; c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Codeclyra")
            when (val code = c.responseCode) {
                in 300..399 -> { url = URL(url, c.getHeaderField("Location") ?: throw IOException("Redirect without address")); c.disconnect() }
                200 -> return c
                else -> { c.disconnect(); throw IOException("HTTP $code") }
            }
        }
        throw IOException("Too many redirects")
    }

    private companion object {
        const val ACTION = "com.riyadm.codeclyra.UPDATE_STATUS"
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val MAX_TEXT = 100_000
    }
}
