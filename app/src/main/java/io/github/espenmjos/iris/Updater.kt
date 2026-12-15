package io.github.espenmjos.iris

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from GitHub releases (espenmjos/iris).
 *
 * Asks the GitHub API for the latest release, and if its version is newer than the
 * installed one, downloads the APK straight into a PackageInstaller session. Android
 * then shows its own "Update this app?" prompt; it only accepts an APK signed with
 * the same key as the installed app.
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/espenmjos/iris/releases/latest"
    private const val ACTION_STATUS = "io.github.espenmjos.iris.UPDATE_STATUS"

    data class Release(val version: String, val title: String, val notes: String, val apkUrl: String, val size: Long)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        /** [done] and [total] in bytes; total is 0 when unknown. */
        data class Downloading(val release: Release, val done: Long, val total: Long) : State
        data class Failed(val release: Release?) : State
    }

    val state = mutableStateOf<State>(State.Idle)

    /** Release waiting for the user to allow "Install unknown apps"; resumed in [onResume]. */
    private var pending: Release? = null

    /** Called from MainActivity.onResume: continues an update once installing is allowed. */
    suspend fun onResume(context: Context) {
        val release = pending ?: return
        if (!context.packageManager.canRequestPackageInstalls()) return
        pending = null
        install(context, release)
    }

    /** Version the user tapped "Later" on; the banner stays hidden until a newer one comes. */
    private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    fun isDismissed(context: Context, release: Release) =
        prefs(context).getString("dismissed", null) == release.version
    fun dismiss(context: Context, release: Release) =
        prefs(context).edit().putString("dismissed", release.version).apply()

    fun installedVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** Compares "1.4.10" style versions numerically; a leading "v" is ignored. */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Checks GitHub; quiet on network errors unless [manual]. */
    suspend fun check(context: Context, manual: Boolean = false) {
        if (state.value is State.Downloading || state.value is State.Checking) return
        state.value = State.Checking
        val release = withContext(Dispatchers.IO) { runCatching { fetchLatest() }.getOrNull() }
        state.value = when {
            release == null -> if (manual) State.Failed(null) else State.Idle
            isNewer(release.version, installedVersion(context)) -> State.Available(release)
            else -> State.UpToDate
        }
    }

    private fun fetchLatest(): Release? {
        val conn = (URL(LATEST).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 10_000
            readTimeout = 10_000
        }
        try {
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
            val tag = json.getString("tag_name")
            return Release(
                version = tag.removePrefix("v"),
                title = json.optString("name").ifBlank { tag },
                notes = json.optString("body"),
                apkUrl = apk.getString("browser_download_url"),
                size = apk.optLong("size"),
            )
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Android needs "Install unknown apps" allowed for Iris once. Returns false and
     * opens that settings page if it isn't allowed yet.
     */
    fun ensureInstallAllowed(context: Context): Boolean {
        if (context.packageManager.canRequestPackageInstalls()) return true
        Toast.makeText(context, R.string.update_allow_install, Toast.LENGTH_LONG).show()
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return false
    }

    /** Downloads [release] into an install session and hands it to Android to confirm. */
    suspend fun install(context: Context, release: Release) {
        val app = context.applicationContext
        if (!ensureInstallAllowed(context)) {
            pending = release
            return
        }
        state.value = State.Downloading(release, 0, release.size)
        val ok = withContext(Dispatchers.IO) {
            runCatching { downloadAndCommit(app, release) }.isSuccess
        }
        if (!ok) state.value = State.Failed(release)
    }

    private fun downloadAndCommit(context: Context, release: Release) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (release.size > 0) setSize(release.size)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            // GitHub answers with a redirect to its download host; HttpURLConnection follows it.
            val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            try {
                if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.size
                conn.inputStream.use { input ->
                    session.openWrite("iris.apk", 0, total.takeIf { it > 0 } ?: -1).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastShown = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done - lastShown > 256 * 1024) {
                                lastShown = done
                                state.value = State.Downloading(release, done, total)
                            }
                        }
                        session.fsync(out)
                    }
                }
            } finally {
                conn.disconnect()
            }
            val callback = PendingIntent.getBroadcast(
                context, sessionId,
                Intent(context, UpdateReceiver::class.java).setAction(ACTION_STATUS),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(callback.intentSender)
            state.value = State.Available(release) // the system prompt takes over from here
        } catch (e: Exception) {
            session.abandon()
            throw e
        } finally {
            session.close()
        }
    }
}

/** Gets the install session's result: shows Android's confirm prompt, or reports a failure. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // the app restarts as the new version
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit // the user said no
            else -> {
                val release = (Updater.state.value as? Updater.State.Available)?.release
                Updater.state.value = Updater.State.Failed(release)
                Toast.makeText(context, R.string.update_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** "Iris 1.6.0 is ready" banner under the top bar on the projects screen. */
@androidx.compose.runtime.Composable
fun UpdateBanner() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var hidden by androidx.compose.runtime.remember { mutableStateOf(false) }
    val state = Updater.state.value
    val release = when (state) {
        is Updater.State.Available -> state.release
        is Updater.State.Downloading -> state.release
        is Updater.State.Failed -> state.release
        else -> null
    } ?: return
    if (hidden || (state is Updater.State.Available && Updater.isDismissed(context, release))) return

    UpdateCard(
        state = state,
        release = release,
        onUpdate = { scope.launch { Updater.install(context, release) } },
        onLater = { Updater.dismiss(context, release); hidden = true },
    )
}

@androidx.compose.runtime.Composable
fun UpdateCard(state: Updater.State, release: Updater.Release, onUpdate: () -> Unit, onLater: (() -> Unit)?) {
    androidx.compose.material3.Surface(
        color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
        shape = androidx.compose.material3.MaterialTheme.shapes.large,
        border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant),
        modifier = androidx.compose.ui.Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Column(androidx.compose.ui.Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.material3.Icon(
                    androidx.compose.material.icons.Icons.Default.SystemUpdate, null,
                    tint = Clay,
                    modifier = androidx.compose.ui.Modifier.padding(end = 12.dp),
                )
                Column(androidx.compose.ui.Modifier.weight(1f)) {
                    androidx.compose.material3.Text(
                        stringResource(R.string.update_available, release.version),
                        style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                    )
                    val sub = when (state) {
                        is Updater.State.Downloading -> stringResource(R.string.update_downloading)
                        is Updater.State.Failed -> stringResource(R.string.update_failed)
                        else -> release.notes.lineSequence()
                            .map { it.trim() }
                            .filter { it.startsWith("- ") || it.startsWith("* ") }
                            .map { line ->
                                // "- 🤏 **Pinch the grid** to …" → "Pinch the grid to …"
                                line.drop(2).replace("**", "").replace("`", "").trimStart { !it.isLetterOrDigit() }
                            }
                            .firstOrNull { it.isNotEmpty() }
                    }
                    sub?.let {
                        androidx.compose.material3.Text(
                            it, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (state is Updater.State.Downloading) {
                val progress = if (state.total > 0) state.done.toFloat() / state.total else null
                if (progress != null) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { progress },
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp, end = 8.dp),
                    )
                } else {
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp, end = 8.dp),
                    )
                }
            } else {
                Row(
                    androidx.compose.ui.Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    onLater?.let {
                        androidx.compose.material3.TextButton(onClick = it) { androidx.compose.material3.Text(stringResource(R.string.update_later)) }
                    }
                    androidx.compose.material3.TextButton(onClick = onUpdate) {
                        androidx.compose.material3.Text(
                            stringResource(if (state is Updater.State.Failed) R.string.update_retry else R.string.update_now)
                        )
                    }
                }
            }
        }
    }
}
