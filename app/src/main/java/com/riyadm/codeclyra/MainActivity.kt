package com.riyadm.codeclyra

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.media.Tool
import com.riyadm.codeclyra.ui.ClyraApp
import com.riyadm.codeclyra.ui.theme.ClyraTheme
import com.riyadm.codeclyra.ui.theme.isDark

/** Something that asked the app to open in a particular place. */
sealed interface Entry {
    data class Files(val uris: List<Uri>) : Entry
    data class Tab(val name: String) : Entry
    data class Start(val tool: Tool) : Entry
}

class MainActivity : AppCompatActivity() {
    private val graph get() = (application as App).graph
    private var entry by mutableStateOf<Entry?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // Before the first layout: turned on later, a start during a rotation keeps the system's own margins as well.
        enableEdgeToEdge()
        splash.setKeepOnScreenCondition { !graph.settings.state.value.loaded }
        if (savedInstanceState == null) entry = read(intent)
        setContent {
            val s by graph.settings.state.collectAsStateWithLifecycle()
            val dark = isDark(s.theme)
            LaunchedEffect(dark) {
                val bars = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, 0x801B1B1B.toInt())
                enableEdgeToEdge(bars, bars)
            }
            val busy by graph.queue.busy.collectAsStateWithLifecycle()
            LaunchedEffect(busy, s.keepScreenOn) {
                if (busy && s.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            ClyraTheme(s.theme, s.dynamicColor) { ClyraApp(graph, entry) { entry = null } }
        }
    }

    override fun onStart() {
        super.onStart()
        graph.updater.checkNow()
        // Work that was cut short continues as soon as the app is visible again. Asking while it runs brings a refused service back.
        // Not before the first screen is drawn: that can take a slow phone longer than Android gives a service to show itself, and it then ends the app.
        Looper.myQueue().addIdleHandler { if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) graph.queue.start(); false }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        entry = read(intent)
    }

    private fun read(i: Intent?): Entry? {
        // Reopened from the list of recent apps: Android repeats the old request, but the files in it can no longer be read.
        if (i == null || i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        i.getStringExtra(EXTRA_TAB)?.let { return Entry.Tab(it) }
        i.action?.takeIf { it.startsWith("codeclyra.") }?.let { a -> Tool.entries.firstOrNull { it.name == a.removePrefix("codeclyra.") }?.let { return Entry.Start(it) } }
        val uris = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            else -> emptyList()
        }
        // Only files handed over by another app; never a path into this app's own storage.
        return uris.filter { it.scheme == "content" }.takeIf { it.isNotEmpty() }?.let { Entry.Files(it) }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_TOOLS = "tools"
        const val TAB_QUEUE = "queue"
        const val TAB_LIBRARY = "library"
    }
}
