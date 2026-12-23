package com.riyadm.codeclyra.ui.screens

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riyadm.codeclyra.BuildConfig
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.ui.LocalGraph
import com.riyadm.codeclyra.ui.components.BaseRow
import com.riyadm.codeclyra.ui.components.Group
import com.riyadm.codeclyra.ui.components.NavRow
import com.riyadm.codeclyra.ui.components.Note
import com.riyadm.codeclyra.ui.components.RowDivider
import com.riyadm.codeclyra.ui.components.Sheet
import com.riyadm.codeclyra.ui.components.SwitchRow
import com.riyadm.codeclyra.ui.components.isolated
import com.riyadm.codeclyra.ui.formatBytes
import com.riyadm.codeclyra.ui.toast
import com.riyadm.codeclyra.update.UpdatePhase
import com.riyadm.codeclyra.update.UpdateProblem
import com.riyadm.codeclyra.update.UpdateState

private const val REPO = "https://github.com/riyadmondol2006/Codeclyra"

private fun browse(c: Context, address: String) = try { c.startActivity(Intent(Intent.ACTION_VIEW, address.toUri())) } catch (_: Exception) { toast(c, R.string.no_app) }

/** Who made the app, which version this is, and where to find a newer one. */
@Composable
fun AboutScreen(onBack: () -> Unit, onHelp: () -> Unit, onLicences: () -> Unit) {
    val g = LocalGraph.current
    val ctx = LocalContext.current
    val s by g.settings.state.collectAsStateWithLifecycle()
    val u by g.updater.state.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf(false) }
    if (sheet && u.info != null) UpdateSheet(u) { sheet = false }
    Page(stringResource(R.string.about), onBack) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            // The launcher icon, whose drawing reaches beyond its visible part.
            Box(Modifier.size(88.dp).clip(RoundedCornerShape(24.dp)).background(colorResource(R.color.icon_background)), Alignment.Center) { Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(132.dp)) }
            Text(stringResource(R.string.app_name), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall)
            Text("${stringResource(R.string.version)} ${BuildConfig.VERSION_NAME.isolated()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.about_text), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        Group(stringResource(R.string.updates)) {
            val busy = u.phase == UpdatePhase.CHECKING
            NavRow(
                if (u.info != null) stringResource(R.string.update_available, u.info!!.versionName.isolated()) else stringResource(R.string.update_check),
                hint = when { u.phase == UpdatePhase.CHECKING -> stringResource(R.string.update_checking); u.phase == UpdatePhase.UP_TO_DATE -> stringResource(R.string.update_none); u.info == null && u.problem != null -> stringResource(R.string.update_offline); else -> null },
                icon = R.drawable.ic_refresh, enabled = !busy,
            ) { if (u.info != null) sheet = true else g.updater.check() }
            RowDivider()
            SwitchRow(stringResource(R.string.update_auto), s.autoUpdate, stringResource(R.string.update_auto_hint)) { on -> g.settings.update { it.copy(autoUpdate = on) } }
        }
        Group {
            NavRow(stringResource(R.string.whats_new), icon = R.drawable.ic_star) { browse(ctx, "$REPO/releases") }; RowDivider()
            NavRow(stringResource(R.string.source_code), hint = "github.com/riyadmondol2006/Codeclyra".isolated(), icon = R.drawable.ic_terminal) { browse(ctx, REPO) }; RowDivider()
            NavRow(stringResource(R.string.report_problem), hint = stringResource(R.string.report_problem_hint), icon = R.drawable.ic_error) { browse(ctx, "$REPO/issues/new/choose") }; RowDivider()
            val text = stringResource(R.string.share_app_text)
            NavRow(stringResource(R.string.share_app), icon = R.drawable.ic_share) { runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$text\n$REPO"), null)) } }
        }
        Group {
            NavRow(stringResource(R.string.developer), hint = "riyadm  ·  github.com/riyadmondol2006".isolated()) { browse(ctx, "https://github.com/riyadmondol2006") }; RowDivider()
            NavRow(stringResource(R.string.help), onClick = onHelp); RowDivider()
            NavRow(stringResource(R.string.licences), hint = "GPL-3.0", onClick = onLicences); RowDivider()
            BaseRow(stringResource(R.string.privacy), hint = stringResource(R.string.privacy_text)); RowDivider()
            BaseRow(stringResource(R.string.this_phone), hint = hardwareLine())
        }
    }
}

/** Offers a new version on the first screen, once for each. */
@Composable
fun UpdateNote() {
    val g = LocalGraph.current
    val s by g.settings.state.collectAsStateWithLifecycle()
    val u by g.updater.state.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf(false) }
    val info = u.info ?: return
    if (sheet) UpdateSheet(u) { sheet = false }
    if (s.skippedUpdate == info.versionCode) return
    Note(stringResource(R.string.update_available, info.versionName.isolated()), Modifier.padding(bottom = 12.dp), R.drawable.ic_arrow_downward, action = stringResource(R.string.update),
        dismiss = stringResource(R.string.not_now), onDismiss = { g.settings.update { it.copy(skippedUpdate = info.versionCode) } }) { sheet = true }
}

/** What is new, and the way from download to installation in one place. */
@Composable
private fun UpdateSheet(u: UpdateState, onClose: () -> Unit) {
    val g = LocalGraph.current
    val ctx = LocalContext.current
    val info = u.info ?: return
    var asked by rememberSaveable { mutableStateOf(false) }
    // Back from Android's settings, where this app was allowed to install others.
    LifecycleResumeEffect(asked) { if (asked && g.updater.mayInstall()) { asked = false; g.updater.install() }; onPauseOrDispose { } }
    Sheet(stringResource(R.string.update_available, info.versionName.isolated()), onClose) {
        Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp)) {
            if (info.notes.isNotBlank()) Text(info.notes.trim().replace(Regex("(?m)^- "), "•  "), style = MaterialTheme.typography.bodyMedium)
            u.problem?.let {
                Note(stringResource(when (it) {
                    UpdateProblem.OFFLINE -> R.string.update_offline; UpdateProblem.DOWNLOAD -> R.string.update_download_failed; UpdateProblem.SIGNATURE -> R.string.update_signature
                    UpdateProblem.INSTALL -> R.string.update_install_failed; UpdateProblem.BUSY -> R.string.update_busy
                }), icon = R.drawable.ic_error, warn = true, action = if (it == UpdateProblem.SIGNATURE) stringResource(R.string.open_website) else null) { browse(ctx, "$REPO/releases/latest") }
            }
            val wide = Modifier.fillMaxWidth()
            when (u.phase) {
                UpdatePhase.DOWNLOADING -> {
                    LinearProgressIndicator({ if (u.size > 0) u.loaded.toFloat() / u.size else 0f }, wide, drawStopIndicator = {})
                    Text(stringResource(R.string.update_downloading, formatBytes(u.loaded).isolated(), formatBytes(u.size).isolated()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ g.updater.cancel() }, wide) { Text(stringResource(R.string.cancel)) }
                }
                UpdatePhase.READY -> if (g.updater.mayInstall()) Button({ g.updater.install() }, wide) { Text(stringResource(R.string.update_install)) } else {
                    Text(stringResource(R.string.update_allow_hint), style = MaterialTheme.typography.bodyMedium)
                    Button({
                        asked = true
                        if (Build.VERSION.SDK_INT >= 26) runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${ctx.packageName}".toUri())) }
                    }, wide) { Text(stringResource(R.string.update_allow)) }
                }
                UpdatePhase.INSTALLING -> { LinearProgressIndicator(wide); Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodyMedium) }
                else -> Button({ g.updater.download() }, wide) { Text(stringResource(R.string.update_download, formatBytes(u.size).isolated())) }
            }
        }
    }
}
