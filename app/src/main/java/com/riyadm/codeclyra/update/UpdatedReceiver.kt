package com.riyadm.codeclyra.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.riyadm.codeclyra.App
import com.riyadm.codeclyra.BuildConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The first thing that runs in a new version. Speaks up only when the update was started inside the app. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val graph = (context.applicationContext as App).graph
        val pending = goAsync()
        graph.scope.launch {
            try {
                if (graph.settings.state.first { it.loaded }.updatingTo == BuildConfig.VERSION_CODE) graph.notifications.showUpdated(BuildConfig.VERSION_NAME)
                graph.settings.updateNow { it.copy(updatingTo = 0) }
            } finally { pending.finish() }
        }
    }
}
