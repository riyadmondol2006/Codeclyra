package com.riyadm.codeclyra

import android.app.Application
import com.riyadm.codeclyra.data.Access
import com.riyadm.codeclyra.data.JobStore
import com.riyadm.codeclyra.data.MediaLibrary
import com.riyadm.codeclyra.data.Publisher
import com.riyadm.codeclyra.data.Settings
import com.riyadm.codeclyra.data.settingsStore
import com.riyadm.codeclyra.engine.Ffmpeg
import com.riyadm.codeclyra.engine.JobRunner
import com.riyadm.codeclyra.engine.Previews
import com.riyadm.codeclyra.service.Notifications
import com.riyadm.codeclyra.service.Queue
import com.riyadm.codeclyra.service.RunnerEngine
import com.riyadm.codeclyra.service.TranscodeService
import com.riyadm.codeclyra.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class App : Application() {
    val graph by lazy { Graph(this) }

    override fun onCreate() {
        super.onCreate()
        if (!android.os.Process.is64Bit()) com.riyadm.codeclyra.media.Encoders.missing = setOf(com.riyadm.codeclyra.media.VCodec.AV1)
        // After killing the app Android starts it again, but often stops the service at once until the app is opened. Say so instead of leaving the work undone in silence.
        graph.scope.launch { delay(5000); if (graph.queue.hasWaiting && !graph.queue.busy.value) graph.notifications.showWaiting() }
    }
}

/** The app's long-lived objects. */
class Graph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(app.settingsStore, scope)
    val store = JobStore(File(app.filesDir, "jobs.json"), scope)
    val ffmpeg = Ffmpeg(app)
    val previews = Previews(app, ffmpeg)
    val library = MediaLibrary(app)
    private val publisher = Publisher(app)
    val runner = JobRunner(app, ffmpeg, publisher)
    val notifications = Notifications(app, settings)
    val queue = Queue(scope, store, RunnerEngine(scope, settings, ffmpeg, runner, publisher, Access(app))) { TranscodeService.start(app) }
    val updater = Updater(app, settings, scope) { queue.busy.value }

    init {
        // Not in the service, which may start after a short job has ended or stop before the last one is announced.
        scope.launch { queue.finished.collect { notifications.showResult(it) } }
        val started = System.currentTimeMillis()
        // Whole videos copied from a cloud drive, left behind when the app was killed while reading them.
        scope.launch(Dispatchers.IO) { app.cacheDir.listFiles { f -> f.name.startsWith("stream") && f.name.endsWith(".bin") && f.lastModified() < started - 60_000 }?.forEach { it.delete() } }
    }
}
