package com.railviewer.android

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A published release. The hash is not optional: a file that cannot be compared with it is never installed. */
internal data class AppRelease(val version: String, val url: String, val size: Long, val sha256: String, val notes: String) {
    fun toJson(): String = JSONObject().put("version", version).put("url", url).put("size", size).put("sha256", sha256).put("notes", notes).toString()
    companion object {
        fun fromJson(text: String): AppRelease? = runCatching {
            val json = JSONObject(text)
            AppRelease(json.getString("version"), json.getString("url"), json.getLong("size"), json.getString("sha256"), json.getString("notes"))
        }.getOrNull()?.takeIf(UpdateRules::valid)
    }
}

/** An update problem whose message can be shown as it is. */
internal class UpdateException(message: String) : Exception(message)

internal object UpdateRules {
    /** The repository's permanent number still works after a rename; its name would answer with a redirect. */
    const val LATEST = "https://api.github.com/repositories/1516834294/releases/latest"
    private const val MAX_BYTES = 50L * 1024 * 1024
    private val versionFormat = Regex("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")
    private val hashFormat = Regex("[0-9a-f]{64}")

    fun assetName(version: String) = "Rail-Viewer-Android-v$version.apk"

    fun valid(release: AppRelease): Boolean = versionFormat.matches(release.version) && hashFormat.matches(release.sha256) && release.size in 1..MAX_BYTES &&
        Regex("https://github\\.com/eclectique/[A-Za-z0-9._-]+/releases/download/v${Regex.escape(release.version)}/${Regex.escape(assetName(release.version))}").matches(release.url)

    /** Null when the answer does not describe an installable release of this app. */
    fun parse(body: String): AppRelease? = runCatching {
        val json = JSONObject(body)
        val version = json.text("tag_name").removePrefix("v")
        val asset = json.getJSONArray("assets").items().first { it.json.text("name") == assetName(version) }.json
        AppRelease(version, asset.text("browser_download_url"), asset.optLong("size"), asset.text("digest").removePrefix("sha256:").lowercase(), json.text("body").take(4000))
            .takeIf { !json.optBoolean("draft") && !json.optBoolean("prerelease") && valid(it) }
    }.getOrNull()

    fun isNewer(version: String, installed: String): Boolean {
        fun parts(value: String) = value.split('.').map { it.toIntOrNull() ?: 0 }
        val new = parts(version); val old = parts(installed)
        return (0 until maxOf(new.size, old.size)).map { new.getOrElse(it) { 0 }.compareTo(old.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } == 1
    }

    /** Release files are served by GitHub's own download hosts, reached through a redirect. Every hop is checked. */
    fun trusted(url: HttpUrl): Boolean = url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        (url.host == "github.com" || url.host == "api.github.com" || url.host.endsWith(".githubusercontent.com"))

    /** Release notes are Markdown; the app shows them as plain text, without the checksum line. */
    fun readableNotes(notes: String): String = notes.lines().filterNot { "SHA-256" in it }.joinToString("\n") { line ->
        line.trimEnd().replace(Regex("^\\s*[-*] "), "• ").replace(Regex("^#+ "), "").replace(Regex("[*`]"), "")
    }.replace(Regex("\n{2,}(?=•)"), "\n").trim()
}

internal interface UpdateSource {
    suspend fun latest(): AppRelease
    suspend fun download(release: AppRelease, target: File, onProgress: (Float) -> Unit)
    fun cancel() {}
}

/** Sends nothing but the app's version. The workspace client's credentials belong to its own requests and are never part of these. */
internal class GitHubReleases(private val client: OkHttpClient = RailApi.defaultClient) : UpdateSource {
    @Volatile private var active: Call? = null
    override fun cancel() { active?.cancel() }

    private fun get(address: String, accept: String, seconds: Long): Response {
        var url = address.toHttpUrl()
        val caller = client.newBuilder().callTimeout(seconds, TimeUnit.SECONDS).build()
        repeat(5) {
            if (!UpdateRules.trusted(url)) throw UpdateException("The update is offered from an unexpected address, so it was not downloaded.")
            val response = caller.newCall(Request.Builder().url(url).header("Accept", accept)
                .header("User-Agent", "RailViewer/${BuildConfig.VERSION_NAME}").build()).also { active = it }.execute()
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            val next = response.use { it.header("Location")?.let(url::resolve) }
            url = next ?: throw IOException("Redirect without an address")
        }
        throw IOException("Too many redirects")
    }

    override suspend fun latest(): AppRelease = withContext(Dispatchers.IO) {
        get(UpdateRules.LATEST, "application/vnd.github+json", 20).use { response ->
            when (response.code) {
                200 -> Unit
                403, 429 -> throw UpdateException("GitHub is limiting requests at the moment. Try again in an hour.")
                404 -> throw UpdateException("No release is published at the moment.")
                else -> throw UpdateException("GitHub gave an unexpected answer (HTTP ${response.code}). Try again later.")
            }
            UpdateRules.parse(response.peekBody(1_000_000).string()) ?: throw UpdateException("The newest release has no usable app file yet. Try again later.")
        }
    }

    override suspend fun download(release: AppRelease, target: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        get(release.url, "application/octet-stream", 300).use { response ->
            val body = response.body
            if (response.code != 200 || body == null) throw UpdateException("The update could not be downloaded (HTTP ${response.code}). Try again later.")
            var total = 0L
            target.outputStream().use { output ->
                val input = body.byteStream()
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count == -1) break
                    total += count
                    if (total > release.size) break
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                    onProgress(total.toFloat() / release.size)
                }
            }
            if (total != release.size || digest.digest().hex() != release.sha256)
                throw UpdateException("The downloaded file does not match the published release, so it was deleted.")
        }
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

internal data class PackageFacts(val name: String, val versionCode: Long, val versionName: String?, val signers: Set<String>)

/** Nothing is installed silently: the file is checked here, then Android asks the user and checks the signature once more. */
internal object UpdatePackage {
    const val RESULT = "com.railviewer.android.UPDATE_RESULT"

    fun problem(release: AppRelease, file: PackageFacts?, own: PackageFacts): String? = when {
        file == null -> "The downloaded file is not a valid app."
        file.name != own.name -> "The downloaded file is a different app, so it was deleted."
        file.signers.isEmpty() || file.signers != own.signers -> "The update is signed with a different key than this app, so it was deleted."
        file.versionName != release.version || file.versionCode <= own.versionCode -> "The downloaded file is not the announced version, so it was deleted."
        else -> null
    }

    /** Android 9 and 10 read an archive's certificates only when the old flag is set as well; Android 8 knows only the old one. */
    @SuppressLint("InlinedApi")
    @Suppress("DEPRECATION")
    internal fun signerFlags(sdk: Int): Int = when {
        sdk >= Build.VERSION_CODES.R -> PackageManager.GET_SIGNING_CERTIFICATES
        sdk >= Build.VERSION_CODES.P -> PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        else -> PackageManager.GET_SIGNATURES
    }

    @Suppress("DEPRECATION")
    private fun facts(info: PackageInfo): PackageFacts {
        val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else null
        val signers = current?.takeIf { it.isNotEmpty() } ?: info.signatures ?: emptyArray()
        return PackageFacts(info.packageName, PackageInfoCompat.getLongVersionCode(info), info.versionName,
            signers.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet())
    }

    fun verify(context: Context, file: File, release: AppRelease): String? {
        val flags = signerFlags(Build.VERSION.SDK_INT)
        val archive = runCatching { context.packageManager.getPackageArchiveInfo(file.path, flags) }.getOrNull()
        return problem(release, archive?.let(::facts), facts(context.packageManager.getPackageInfo(context.packageName, flags)))
    }

    fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
        })
        try {
            installer.openSession(id).use { session ->
                session.openWrite("update.apk", 0, file.length()).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                // Mutable because the installer adds its status and the confirmation screen. The intent names our own receiver.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java).setAction(RESULT),
                    PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

/** Receives the installer's answers: opens Android's confirmation screen or says why the update did not go through. */
internal class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdatePackage.RESULT) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            // Android replaces the app after success, and the user knows about their own Cancel.
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> Toast.makeText(context, "The update was not installed. ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}".trim(), Toast.LENGTH_LONG).show()
        }
    }
}
