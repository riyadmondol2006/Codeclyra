package com.riyadm.codeclyra.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.riyadm.codeclyra.App
import com.riyadm.codeclyra.data.JobState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps conversions running with the screen off, and shows their progress. */
class TranscodeService : LifecycleService() {
    private val graph get() = (application as App).graph
    private val queue get() = graph.queue
    private val wake by lazy { (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codeclyra:encode").apply { setReferenceCounted(false) } }
    private var wakeUntil = 0L
    private var foreground = false
    private var newest = 0
    private var watcher: Job? = null
    private var shown: List<Any?> = emptyList()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        newest = startId
        // Only once: from Android 15 on every further call is checked again, and refused while the app is in the background.
        if (!foreground && !goForeground()) { stopSelfResult(startId); return START_NOT_STICKY }
        when (intent?.action) {
            ACTION_PAUSE -> queue.pause()
            ACTION_RESUME -> queue.resume()
            ACTION_CANCEL -> { intent.getStringExtra(EXTRA_ID)?.let(queue::cancel); queue.work() }
            // Started by the queue, or restarted by the system after the process was killed.
            else -> queue.work()
        }
        stayAwake()
        show()
        if (watcher == null) watcher = lifecycleScope.launch { watch() }
        return START_STICKY
    }

    private fun goForeground(): Boolean = try {
        val (job, waiting) = situation()
        val note = graph.notifications.progress(job, queue.progress.value?.second, waiting)
        // Not ServiceCompat: up to core 1.20 it strips the media processing type, and Android then refuses to start.
        when {
            Build.VERSION.SDK_INT >= 35 -> startForeground(Notifications.ID_PROGRESS, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 29 -> startForeground(Notifications.ID_PROGRESS, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(Notifications.ID_PROGRESS, note)
        }
        foreground = true
        graph.notifications.hideWaiting()
        true
    } catch (e: Exception) {
        // Android refused a background start. The queue is safe; ask the user to come back.
        Log.w("TranscodeService", "foreground start refused", e)
        if (queue.hasWaiting) graph.notifications.showWaiting()
        false
    }

    private suspend fun watch() {
        while (true) {
            // Refused when another start is on its way. Stopping regardless would crash the app, because that start expects a notification.
            if (!queue.busy.value && stopSelfResult(newest)) return
            stayAwake()
            show()
            delay(1000)
        }
    }

    private fun situation() = queue.progress.value?.first?.let { graph.store[it] } to graph.store.jobs.value.count { it.state == JobState.QUEUED }

    private fun show() {
        val p = queue.progress.value?.second
        val (job, waiting) = situation()
        val now = listOf(job?.id, job?.state, p?.phase, p?.fraction?.times(100)?.toInt(), p?.etaMs?.div(5000), waiting)
        if (now == shown) return
        shown = now
        graph.notifications.update(job, p, waiting)
    }

    /** Extended bit by bit, so it covers work of any length yet never outlives a hang. A paused job lets the phone sleep. */
    private fun stayAwake() {
        val now = SystemClock.elapsedRealtime()
        if (!queue.busy.value || queue.paused.value) letSleep()
        else if (now > wakeUntil - WAKE_MS / 2) { wake.acquire(WAKE_MS); wakeUntil = now + WAKE_MS }
    }

    private fun letSleep() {
        wakeUntil = 0
        if (wake.isHeld) wake.release()
    }

    /** Android 15 and later allow about six hours of this work per day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        // The watcher could otherwise post the progress notification again after the service is gone.
        watcher?.cancel()
        queue.holdForLater()
        graph.notifications.showWaiting()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        letSleep()
        super.onDestroy()
    }

    companion object {
        const val ACTION_RUN = "run"
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
        const val ACTION_CANCEL = "cancel"
        const val EXTRA_ID = "id"
        private const val WAKE_MS = 10 * 60 * 1000L

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, TranscodeService::class.java).setAction(ACTION_RUN))
    }
}
