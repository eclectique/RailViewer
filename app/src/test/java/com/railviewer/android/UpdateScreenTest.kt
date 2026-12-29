package com.railviewer.android

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdateScreenTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.TestRule = org.junit.rules.RuleChain.outerRule(object : org.junit.rules.ExternalResource() {
        override fun before() = listOf("preferences", "case_browser_preferences", "updates").forEach { app.getSharedPreferences(it, 0).edit().clear().commit() }
    }).around(compose)

    private class Source(var latest: () -> AppRelease) : UpdateSource {
        var checks = 0
        var cancelled = false
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun latest(): AppRelease { checks++; return latest.invoke() }
        override suspend fun download(release: AppRelease, target: File, onProgress: (Float) -> Unit) {
            target.writeText("apk"); onProgress(0.42f); gate?.await()
        }
        override fun cancel() { cancelled = true }
    }
    private class Installer(var allowed: Boolean = true, var problem: String? = null) : UpdateInstaller {
        var installed: String? = null
        override fun allowed(context: Context) = allowed
        override fun problem(context: Context, file: File, release: AppRelease) = problem
        override fun install(context: Context, file: File) { installed = file.readText() }
    }
    private fun release(version: String) = AppRelease(version, "https://github.com/eclectique/RailViewer/releases/download/v$version/Rail-Viewer-Android-v$version.apk",
        1_500_000, "a".repeat(64), "- Results can be filtered by tester\n- Fixed a crash on tablets")
    private val source = Source { release("9.1.0") }
    private val installer = Installer()
    private var clock = 1_800_000_000_000L
    private lateinit var updates: UpdateModel
    private fun create() = UpdateModel(app, source, installer, "0.5.0", networkBlocked = false) { clock }
    private fun until(condition: () -> Boolean) = compose.waitUntil(10000) { shadowOf(Looper.getMainLooper()).idle(); condition() }
    private fun settled() = until { updates.phase == UpdatePhase.IDLE }
    private fun show(demo: Boolean = true) {
        compose.runOnUiThread {
            updates = create()
            val model = ViewerModel(app).apply { chooseTheme("Light") }
            compose.activity.setContent { RailViewer(model, updates) }
        }
        settled()
        if (demo) { compose.onNodeWithText("Explore demo").performScrollTo().performClick(); compose.waitForIdle() }
    }
    private fun leftovers() = File(app.cacheDir, "updates").listFiles().orEmpty().toList()

    @Test fun looksOnceADayAndRemembersTheAnswer() {
        show()
        assertEquals(1, source.checks)
        compose.runOnIdle { updates.checkIfDue() }
        assertEquals(1, source.checks)
        compose.runOnIdle { updates = create(); assertEquals("9.1.0", updates.available?.version); updates.checkIfDue() }
        assertEquals(1, source.checks)
        clock += 25 * 60 * 60 * 1000L
        source.latest = { release("0.5.0") }
        compose.runOnIdle { updates.checkIfDue() }; settled()
        assertEquals(2, source.checks)
        assertNull(updates.available)
        compose.runOnIdle { updates.chooseAutomatic(false); clock += 48 * 60 * 60 * 1000L; updates.checkIfDue() }
        assertEquals(2, source.checks)
        assertFalse(create().automatic)
    }
    @Test fun backgroundFailuresStaySilentAndOfflineIsTriedAgain() {
        source.latest = { throw IOException() }
        show()
        assertNull(updates.message)
        compose.runOnIdle { updates.checkIfDue() }; settled()
        assertEquals(2, source.checks)
        source.latest = { throw UpdateException("Limited") }
        compose.runOnIdle { updates.checkIfDue() }; settled()
        compose.runOnIdle { updates.checkIfDue() }
        assertEquals("GitHub answered, so it is left alone until tomorrow", 3, source.checks)
        assertNull(updates.message)
        compose.runOnIdle { updates.check() }; settled()
        assertEquals("Limited", updates.message)
    }
    @Test fun laterHidesOnlyThisVersion() {
        show()
        compose.onNodeWithText("Version 9.1.0 is available").assertExists()
        compose.onNodeWithText("What's new").performClick()
        compose.onNodeWithText("Fixed a crash on tablets", substring = true).assertExists()
        screenshot("31-update-available")
        compose.onNodeWithText("Later").performClick()
        compose.onNodeWithText("Version 9.1.0 is available").assertDoesNotExist()
        compose.runOnIdle { assertFalse(create().announced) }
        source.latest = { release("9.2.0") }
        compose.runOnIdle { updates.check() }; settled()
        compose.onNodeWithText("Version 9.2.0 is available").assertExists()
    }
    @Test fun settingsChecksOnRequest() {
        source.latest = { release("0.5.0") }
        show()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Check for updates").performScrollTo().performClick(); settled()
        compose.onNodeWithText("Rail Viewer 0.5.0 is the newest version.").assertExists()
        compose.onNodeWithText("Look for updates once a day").performScrollTo().performClick()
        assertFalse(updates.automatic)
        screenshot("32-update-settings", dialog = true)
    }
    @Test fun updatesCanBeFoundWithoutAConnection() {
        source.latest = { release("0.5.0") }
        show(demo = false)
        compose.onNodeWithText("Check for updates").performScrollTo().performClick(); settled()
        compose.onNodeWithText("Rail Viewer 0.5.0 is the newest version.").performScrollTo().assertIsDisplayed()
        screenshot("33-update-connect")
    }
    @Test fun checkedFileIsHandedToAndroidAndThenDeleted() {
        source.gate = CompletableDeferred()
        show()
        compose.onNodeWithText("Update").performClick()
        until { updates.progress > 0.4f }
        compose.onNodeWithText("42%").assertExists()
        screenshot("34-update-download")
        source.gate?.complete(Unit)
        until { updates.phase == UpdatePhase.IDLE && leftovers().isEmpty() }
        assertEquals("apk", installer.installed)
        compose.onNodeWithText("Confirm the update in the window that Android opens.").assertExists()
    }
    @Test fun refusedFileIsNeverInstalled() {
        installer.problem = "The update is signed with a different key than this app, so it was deleted."
        show()
        compose.onNodeWithText("Update").performClick()
        until { updates.message != null && leftovers().isEmpty() }
        assertNull(installer.installed)
        compose.onNodeWithText("signed with a different key", substring = true).assertExists()
        compose.onNodeWithText("Update").assertIsEnabled()
    }
    @Test fun cancellingStopsTheDownloadQuietly() {
        source.gate = CompletableDeferred()
        show()
        compose.onNodeWithText("Update").performClick()
        until { updates.progress > 0.4f }
        compose.onNodeWithText("Cancel").performClick()
        until { leftovers().isEmpty() }
        assertTrue(source.cancelled)
        assertNull(updates.message)
        assertNull(installer.installed)
        compose.onNodeWithText("Update").assertIsEnabled()
    }
    @Test fun missingPermissionOpensAndroidsSetting() {
        installer.allowed = false
        show()
        compose.onNodeWithText("Update").performClick()
        compose.waitForIdle()
        val opened = requireNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, opened.action)
        assertEquals("package:${app.packageName}", opened.dataString)
        assertTrue(leftovers().isEmpty())
        compose.onNodeWithText("tap Update again", substring = true).assertExists()
    }

    @Test fun installerAnswersOpenTheConfirmationOrExplainAFailure() {
        fun answer(status: Int, change: Intent.() -> Unit = {}) = UpdateReceiver().onReceive(app,
            Intent(UpdatePackage.RESULT).putExtra(PackageInstaller.EXTRA_STATUS, status).apply(change))
        while (shadowOf(app).nextStartedActivity != null) Unit
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION) { putExtra(Intent.EXTRA_INTENT, Intent("confirm")) }
        assertEquals("confirm", shadowOf(app).nextStartedActivity.action)
        ShadowToast.reset()
        answer(PackageInstaller.STATUS_FAILURE_ABORTED); answer(PackageInstaller.STATUS_SUCCESS)
        assertEquals(0, ShadowToast.shownToastCount())
        answer(PackageInstaller.STATUS_FAILURE_STORAGE) { putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "Not enough space") }
        assertEquals("The update was not installed. Not enough space", ShadowToast.getTextOfLatestToast())
    }
    @Test fun installSessionReceivesTheFile() {
        val file = File(app.cacheDir, "session.apk").apply { writeText("apk") }
        UpdatePackage.install(app, file)
        val session = app.packageManager.packageInstaller.mySessions.single()
        assertEquals(app.packageName, session.appPackageName)
    }

    private fun screenshot(name: String, dialog: Boolean = false) {
        val folder = File("build/reports/screenshots").apply { mkdirs() }
        compose.waitForIdle()
        compose.runOnUiThread {
            val view = if (dialog) requireNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().window).decorView else compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
