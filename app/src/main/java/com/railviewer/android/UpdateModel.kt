package com.railviewer.android

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal enum class UpdatePhase { IDLE, CHECKING, DOWNLOADING, INSTALLING }

/** The part of an update that Android performs; replaceable because tests have no package installer. */
internal interface UpdateInstaller {
    fun allowed(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()
    fun problem(context: Context, file: File, release: AppRelease): String? = UpdatePackage.verify(context, file, release)
    fun install(context: Context, file: File) = UpdatePackage.install(context, file)
}

/** Looks for a newer release at most once a day, or when asked, and keeps the answer for the next start. */
internal class UpdateModel @JvmOverloads constructor(
    private val app: Application,
    private val source: UpdateSource = GitHubReleases(),
    private val installer: UpdateInstaller = object : UpdateInstaller {},
    private val installed: String = BuildConfig.VERSION_NAME,
    private val networkBlocked: Boolean = System.getProperty("railviewer.noNetwork") == "true",
    private val now: () -> Long = System::currentTimeMillis
) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("updates", 0)
    private var job: Job? = null
    var available by mutableStateOf(prefs.getString("release", null)?.let(AppRelease::fromJson)?.takeIf { UpdateRules.isNewer(it.version, installed) }); private set
    var phase by mutableStateOf(UpdatePhase.IDLE); private set
    var progress by mutableFloatStateOf(0f); private set
    var message by mutableStateOf<String?>(null); private set
    var automatic by mutableStateOf(prefs.getBoolean("automatic", true)); private set
    private var postponed by mutableStateOf(prefs.getString("postponed", null))
    /** Shown outside Settings until the user chooses Later for this version. */
    val announced get() = available != null && available?.version != postponed

    /** Called whenever the app comes to the front, so a process that lives for days still notices a release. */
    fun checkIfDue() {
        if (automatic && !networkBlocked && now() - prefs.getLong("checked", 0) !in 0 until DAY) check(quiet = true)
    }

    fun chooseAutomatic(value: Boolean) { automatic = value; prefs.edit { putBoolean("automatic", value) } }
    fun later() { postponed = available?.version; prefs.edit { putString("postponed", postponed) } }

    fun check(quiet: Boolean = false) {
        if (phase != UpdatePhase.IDLE) return
        phase = UpdatePhase.CHECKING
        if (!quiet) message = null
        job = viewModelScope.launch {
            try {
                val latest = source.latest()
                available = latest.takeIf { UpdateRules.isNewer(it.version, installed) }
                prefs.edit { putLong("checked", now()); putString("release", available?.toJson()) }
                if (!quiet && available == null) message = "Rail Viewer $installed is the newest version."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                // GitHub answered, so asking again on every start today would not help. Being offline does not count.
                if (e is UpdateException) prefs.edit { putLong("checked", now()) }
                if (!quiet) message = explain(e)
            }
            phase = UpdatePhase.IDLE
        }
    }

    fun update() {
        val release = available ?: return
        if (phase != UpdatePhase.IDLE) return
        if (!installer.allowed(app)) {
            message = "Allow installs from Rail Viewer in Android's settings, then come back and tap Update again."
            runCatching { app.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${app.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        phase = UpdatePhase.DOWNLOADING
        progress = 0f
        message = null
        job = viewModelScope.launch {
            var file: File? = null
            try {
                file = withContext(Dispatchers.IO) { 
                    // Also removes what a download left behind when Android ended the app.
                    val folder = File(app.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
                    File.createTempFile("update", ".apk", folder)
                }
                source.download(release, file) { progress = it }
                phase = UpdatePhase.INSTALLING
                withContext(Dispatchers.IO) {
                    installer.problem(app, file, release)?.let { throw UpdateException(it) }
                    installer.install(app, file)
                }
                message = "Confirm the update in the window that Android opens."
                phase = UpdatePhase.IDLE
            } catch (e: Exception) {
                // Cancelling closes the connection, which can also end the download with a network error.
                ensureActive()
                message = explain(e)
                phase = UpdatePhase.IDLE
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { file?.delete() }
            }
        }
    }

    fun cancel() {
        if (phase != UpdatePhase.DOWNLOADING) return
        job?.cancel()
        source.cancel()
        phase = UpdatePhase.IDLE
    }

    private fun explain(error: Exception): String = when (error) {
        is UpdateException -> error.message.orEmpty()
        is IOException -> "GitHub could not be reached. Check your connection and try again."
        else -> "The update could not be completed. Try again, or download it from the GitHub page."
    }
    private companion object { const val DAY = 24 * 60 * 60 * 1000L }
}

@Composable
internal fun UpdateCard(updates: UpdateModel, canPostpone: Boolean) {
    val release = updates.available ?: return
    var notes by rememberSaveable(release.version) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = RoundedCornerShape(2.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Version ${release.version} is available", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("You have ${BuildConfig.VERSION_NAME} · %.1f MB".format(release.size / 1048576.0), style = MaterialTheme.typography.bodySmall)
            if (notes) Text(remember(release) { UpdateRules.readableNotes(release.notes) }, style = MaterialTheme.typography.bodySmall)
            when (updates.phase) {
                UpdatePhase.DOWNLOADING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator({ updates.progress }, Modifier.weight(1f), trackColor = MaterialTheme.colorScheme.outlineVariant)
                    Text("${(updates.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = updates::cancel) { Text("Cancel") }
                }
                UpdatePhase.INSTALLING -> Text("Checking the file…", style = MaterialTheme.typography.bodySmall)
                else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactButton(onClick = updates::update, enabled = updates.phase == UpdatePhase.IDLE) { Text("Update") }
                    if (release.notes.isNotBlank()) TextButton(onClick = { notes = !notes }) { Text(if (notes) "Hide changes" else "What's new") }
                    if (canPostpone) TextButton(onClick = updates::later) { Text("Later") }
                }
            }
            updates.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
internal fun UpdateSettings(updates: UpdateModel) {
    Text("Updates", style = MaterialTheme.typography.labelLarge)
    if (updates.available != null) UpdateCard(updates, canPostpone = false) else CheckForUpdates(updates)
    Row(Modifier.fillMaxWidth().toggleable(updates.automatic, role = Role.Checkbox, onValueChange = updates::chooseAutomatic),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(updates.automatic, null, Modifier.padding(vertical = 8.dp))
        Text("Look for updates once a day")
    }
    Text("Asks GitHub for the newest version. Nothing about you or your workspace is sent.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CheckForUpdates(updates: UpdateModel) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CompactOutlinedButton(onClick = { updates.check() }, enabled = updates.phase == UpdatePhase.IDLE) {
            Text(if (updates.phase == UpdatePhase.CHECKING) "Checking…" else "Check for updates")
        }
        updates.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
