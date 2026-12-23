package com.riyadm.codeclyra.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.riyadm.codeclyra.MainActivity
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.Job
import com.riyadm.codeclyra.data.JobProgress
import com.riyadm.codeclyra.data.JobState
import com.riyadm.codeclyra.data.Settings
import com.riyadm.codeclyra.engine.Phase
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.formatEta

class Notifications(private val context: Context, private val settings: Settings) {
    private val manager = NotificationManagerCompat.from(context)

    init {
        if (Build.VERSION.SDK_INT >= 26) {
            val m = context.getSystemService(NotificationManager::class.java)
            m.createNotificationChannel(NotificationChannel(CH_PROGRESS, context.getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            m.createNotificationChannel(NotificationChannel(CH_RESULT, context.getString(R.string.channel_results), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun open(tab: String) = PendingIntent.getActivity(context, tab.hashCode(), Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(name: String, id: String) = PendingIntent.getService(context, (name + id).hashCode(), Intent(context, TranscodeService::class.java).setAction(name).putExtra(TranscodeService.EXTRA_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun progress(job: Job?, p: JobProgress?, waiting: Int): Notification {
        val pct = ((p?.fraction ?: 0f) * 100).toInt().coerceIn(0, 100)
        val paused = job?.state == JobState.PAUSED
        val line = buildList {
            when {
                paused -> add(context.getString(R.string.state_paused))
                p?.phase == Phase.ANALYSING -> add(context.getString(R.string.phase_analysing))
                p?.phase == Phase.FINISHING -> add(context.getString(R.string.phase_finishing))
            }
            if (!paused && (p?.etaMs ?: -1) > 0) add(context.getString(R.string.time_left, formatEta(context, p!!.etaMs)))
            if (waiting > 0) add(context.resources.getQuantityString(R.plurals.more_waiting, waiting, waiting))
        }.joinToString("  ·  ")
        val b = NotificationCompat.Builder(context, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_clyra)
            .setContentTitle(job?.title?.ifEmpty { null } ?: context.getString(R.string.preparing))
            .setContentText(line)
            .setContentIntent(open(MainActivity.TAB_QUEUE))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setRequestPromotedOngoing(true)
        if (job != null && p != null) {
            b.setShortCriticalText("$pct%")
            if (Build.VERSION.SDK_INT >= 36) b.setStyle(NotificationCompat.ProgressStyle().addProgressSegment(NotificationCompat.ProgressStyle.Segment(100)).setProgress(pct))
            else b.setProgress(100, pct, pct == 0)
            b.addAction(0, context.getString(if (paused) R.string.resume else R.string.pause), action(if (paused) TranscodeService.ACTION_RESUME else TranscodeService.ACTION_PAUSE, job.id))
            b.addAction(0, context.getString(R.string.cancel), action(TranscodeService.ACTION_CANCEL, job.id))
        } else b.setProgress(0, 0, true)
        return b.build()
    }

    private val allowed get() = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun update(job: Job?, p: JobProgress?, waiting: Int) {
        if (allowed) manager.notify(ID_PROGRESS, progress(job, p, waiting))
    }

    @SuppressLint("MissingPermission")
    fun showResult(job: Job) {
        if (!allowed) return
        val text = when (job.state) {
            JobState.DONE -> if (job.inputBytes > 0 && job.outputBytes in 1 until job.inputBytes) "${formatBytes(job.inputBytes)}  →  ${formatBytes(job.outputBytes)}" else formatBytes(job.outputBytes)
            JobState.KEPT_ORIGINAL -> context.getString(R.string.kept_original_short)
            else -> context.getString(R.string.state_failed)
        }.let { t -> job.outputs.firstOrNull { it.elsewhere }?.let { "$t\n" + context.getString(R.string.saved_elsewhere, it.location) } ?: t }
        manager.notify(job.id.hashCode(), NotificationCompat.Builder(context, CH_RESULT)
            .setSmallIcon(R.drawable.ic_stat_clyra)
            .setContentTitle(job.outputs.firstOrNull()?.name ?: job.title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(if (job.state == JobState.DONE) MainActivity.TAB_LIBRARY else MainActivity.TAB_QUEUE))
            .setAutoCancel(true).setGroup("results").setSilent(!settings.state.value.resultSound)
            .build())
    }

    @SuppressLint("MissingPermission")
    fun showWaiting() {
        if (!allowed) return
        manager.notify(ID_WAITING, NotificationCompat.Builder(context, CH_RESULT)
            .setSmallIcon(R.drawable.ic_stat_clyra)
            .setContentTitle(context.getString(R.string.waiting_title))
            .setContentText(context.getString(R.string.waiting_text))
            .setContentIntent(open(MainActivity.TAB_QUEUE)).setAutoCancel(true).build())
    }

    /** The app closes while Android replaces it, so this is the way back in. */
    @SuppressLint("MissingPermission")
    fun showUpdated(version: String) {
        if (!allowed) return
        manager.notify(ID_UPDATED, NotificationCompat.Builder(context, CH_RESULT)
            .setSmallIcon(R.drawable.ic_stat_clyra)
            .setContentTitle(context.getString(R.string.update_done, version))
            .setContentText(context.getString(R.string.update_done_text))
            .setContentIntent(open(MainActivity.TAB_TOOLS)).setAutoCancel(true).build())
    }

    fun hideWaiting() = manager.cancel(ID_WAITING)

    companion object {
        const val ID_PROGRESS = 1
        const val ID_WAITING = 2
        private const val ID_UPDATED = 3
        private const val CH_PROGRESS = "progress"
        private const val CH_RESULT = "results"
    }
}
