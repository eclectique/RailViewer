package com.railviewer.android

import android.app.Application
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** Each test reproduces a defect found in 0.4.3. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerRegressionTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.TestRule = org.junit.rules.RuleChain.outerRule(object : org.junit.rules.ExternalResource() {
        override fun before() {
            listOf("preferences", "case_browser_preferences").forEach {
                ApplicationProvider.getApplicationContext<Application>().getSharedPreferences(it, 0).edit().clear().commit()
            }
        }
    }).around(compose)

    /** Demo data with replaceable answers; every request is recorded. */
    private open class Fixture(private val demo: DemoSource = DemoSource()) : RailSource {
        val calls = mutableListOf<String>()
        open suspend fun answer(endpoint: String, offset: Int): RailPage? = null
        open suspend fun answerDetail(endpoint: String): JSONObject? = null
        open suspend fun answerWrite(endpoint: String, payload: JSONObject): JSONObject? = null
        override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage {
            calls += "$endpoint@$offset"
            return answer(endpoint, offset) ?: demo.page(endpoint, collection, offset)
        }
        override suspend fun detail(endpoint: String): JSONObject { calls += endpoint; return answerDetail(endpoint) ?: demo.detail(endpoint) }
        override suspend fun write(endpoint: String, payload: JSONObject): JSONObject { calls += endpoint; return answerWrite(endpoint, payload) ?: demo.write(endpoint, payload) }
    }

    private lateinit var model: ViewerModel
    private fun awaitState(condition: () -> Boolean) = compose.waitUntil(10000) { shadowOf(Looper.getMainLooper()).idle(); condition() }
    private fun idle() = awaitState { !model.state.loading && !model.state.resultsLoading }
    private fun start(source: RailSource) {
        compose.runOnUiThread {
            model = ViewerModel(ApplicationProvider.getApplicationContext()) { source }
            compose.activity.setContent { RailViewer(model) }
        }
        compose.runOnIdle { model.connect("regression.testrail.com", "person@example.test", "fixture", remember = false) }
        awaitState { model.state.connected && !model.state.loading }
    }
    private fun act(block: () -> Unit) { compose.runOnIdle(block); idle() }
    private fun openRuns() { act { model.open(model.state.items.first()) }; act { model.projectTab(Screen.RUNS) } }
    private fun openRun(id: Int = 11) = act { model.open(model.state.items.first { !it.isPlan && it.id == id }) }
    private fun item(json: String) = RailItem(JSONObject(json))

    @Test fun stepEditorAcceptsSpacesBetweenWords() {
        start(DemoSource())
        act { model.open(model.state.items.first()) }
        act { model.projectTab(Screen.CASES) }
        act { model.open(model.state.items.first { it.id == 201 }) }
        act { model.beginEdit(EditKind.CASE) }
        compose.onNodeWithContentDescription("Step 1").performTextReplacement("")
        "Tap Save now".forEach { compose.onNodeWithContentDescription("Step 1").performTextInput(it.toString()) }
        compose.onNodeWithContentDescription("Step 1").assertTextEquals("Tap Save now")
    }

    @Test fun runSearchFilterAndSortSurviveRefreshLoadMoreAndBack() {
        start(object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int) = if (endpoint != "get_tests/11") null else if (offset == 0)
                RailPage(listOf(item("""{"id":101,"case_id":201,"title":"Alpha login","status_id":1}"""), item("""{"id":102,"case_id":202,"title":"Beta basket","status_id":5}""")), 250)
            else RailPage(listOf(item("""{"id":103,"case_id":203,"title":"Alpha logout","status_id":1}""")))
        })
        openRuns(); openRun()
        compose.onNodeWithContentDescription("Search loaded items").performTextInput("Alpha")
        compose.onNodeWithText("Beta basket").assertDoesNotExist()
        compose.onNodeWithText("Load more").performScrollTo().performClick()
        idle()
        compose.onNodeWithText("Alpha logout").assertExists()
        compose.onNodeWithText("Beta basket").assertDoesNotExist()
        compose.onNodeWithText("Alpha login").performScrollTo().performClick()
        idle()
        compose.onNodeWithContentDescription("Back").performClick()
        idle()
        compose.onNodeWithContentDescription("Search loaded items").assertTextContains("Alpha")
        compose.onNodeWithText("Beta basket").assertDoesNotExist()
    }

    @Test fun runRepeatedAcrossPagesIsShownOnce() {
        // A run created while the list is loading shifts the previous page's last run onto the next page.
        start(object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int) = if (endpoint != "get_runs/1") null else if (offset == 0)
                RailPage(listOf(item("""{"id":51,"name":"First run"}"""), item("""{"id":50,"name":"Shifted run"}""")), 250)
            else RailPage(listOf(item("""{"id":50,"name":"Shifted run"}"""), item("""{"id":49,"name":"Last run"}""")))
        })
        openRuns()
        compose.onAllNodesWithText("Shifted run").assertCountEquals(1)
        compose.runOnIdle { assertEquals(listOf(51, 50, 49), model.state.items.filter { !it.isPlan }.map { it.id }) }
    }

    @Test fun backResumesAListWhoseLoadingWasInterrupted() {
        val gate = CompletableDeferred<Unit>()
        var hold = true
        start(object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int): RailPage? {
                if (endpoint == "get_plans/1" && hold) gate.await()
                return null
            }
        })
        act { model.open(model.state.items.first()) }
        compose.runOnIdle { model.projectTab(Screen.RUNS) }
        awaitState { model.state.items.isNotEmpty() }
        compose.runOnIdle { assertTrue(model.state.loading); model.open(model.state.items.first()) }
        idle()
        hold = false
        act { model.back() }
        compose.runOnIdle { assertTrue("Release plans must not be missing after Back", model.state.items.any { it.isPlan }) }
    }

    @Test fun commentWithoutStatusHasNoStatusBadge() {
        start(object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int) = if (endpoint == "get_results/101")
                RailPage(listOf(item("""{"id":900,"status_id":null,"comment":"Only a note"}"""))) else null
        })
        openRuns(); openRun()
        act { model.open(model.state.items.first { it.id == 101 }) }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Only a note"))
        compose.onNodeWithText("Status 0").assertDoesNotExist()
    }

    @Test fun offlineSaveKeepsTheFormEditableButAmbiguousSaveDoesNot() {
        var failure: Exception = java.net.UnknownHostException("offline")
        start(object : Fixture() {
            override suspend fun answerWrite(endpoint: String, payload: JSONObject): JSONObject? = throw failure
        })
        openRuns(); openRun()
        act { model.open(model.state.items.first { it.id == 101 }) }
        act { model.beginEdit(EditKind.RESULT) }
        fun save() { compose.runOnIdle { model.changeEdit("comment", "A long note"); model.saveEdit() }; awaitState { model.editor?.saving == false } }
        save()
        compose.runOnIdle {
            assertFalse("Nothing was sent, so saving again is safe", model.editor!!.uncertain)
            assertEquals("A long note", model.editor!!.values["comment"])
        }
        failure = ApiFailure.from("add_result/101", 504, "text/html", "", null)
        save()
        compose.runOnIdle { assertTrue("A gateway timeout may have stored the result", model.editor!!.uncertain) }
    }

    @Test fun addedResultUpdatesRunSummaryWithoutReloading() {
        start(DemoSource())
        openRuns(); openRun()
        act { model.open(model.state.items.first { it.status == 3 }) }
        act { model.beginEdit(EditKind.RESULT) }
        compose.runOnIdle { model.changeEdit("status_id", "1"); model.saveEdit() }
        awaitState { model.editor == null && !model.state.resultsLoading }
        act { model.back() }
        compose.runOnIdle {
            val run = model.state.route.item!!.json
            assertEquals(3, run.getInt("passed_count")); assertEquals(0, run.getInt("untested_count"))
        }
        act { model.back() }
        compose.runOnIdle { assertEquals(3, model.state.items.first { !it.isPlan && it.id == 11 }.json.getInt("passed_count")) }
    }

    @Test fun closedRunDoesNotOfferAddResult() {
        start(DemoSource())
        openRuns(); openRun(13)
        act { model.open(model.state.items.first()) }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Results & Comments"))
        compose.onNodeWithText("Add result").assertDoesNotExist()
    }

    @Test fun nonAdministratorGetsProjectUsersAndTransientLookupsAreRetried() {
        var prioritiesFail = true
        val source = object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int): RailPage? {
                if (endpoint == "get_users") throw ApiFailure.from(endpoint, 403, "application/json", "{}", null)
                if (endpoint == "get_users/1") return RailPage(listOf(item("""{"id":7,"name":"Project tester"}""")))
                if (endpoint == "get_priorities" && prioritiesFail) throw java.io.IOException()
                return null
            }
        }
        start(source)
        act { model.open(model.state.items.first()) }
        act { model.projectTab(Screen.CASES) }
        awaitState { source.calls.any { it.startsWith("get_result_fields") } }
        awaitState { model.state.catalog.users == mapOf(7 to "Project tester") }
        prioritiesFail = false
        act { model.open(model.state.items.first()) }
        compose.runOnIdle {
            assertEquals("3 - High", model.state.catalog.priorities[3])
            assertEquals("A denied lookup is not repeated", 1, source.calls.count { it == "get_users@0" })
        }
    }

    @Test fun statusBarIconsStayReadableOnTheDarkToolbar() {
        fun lightIconsBackground() = WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).isAppearanceLightStatusBars
        compose.runOnUiThread { model = ViewerModel(ApplicationProvider.getApplicationContext()).apply { chooseTheme("Light") }; compose.activity.setContent { RailViewer(model) } }
        compose.runOnIdle { assertTrue(lightIconsBackground()) }
        act { model.demo() }
        compose.runOnIdle { assertFalse(lightIconsBackground()) }
    }

    private val storageKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun startStored(source: () -> RailSource) = compose.runOnUiThread {
        model = ViewerModel(ApplicationProvider.getApplicationContext(), { storageKey }) { source() }
        compose.activity.setContent { RailViewer(model) }
    }

    @Test fun savedConnectionSurvivesOfflineStartAndDemoAndCanBeRemoved() {
        val vault = CredentialVault(ApplicationProvider.getApplicationContext()) { storageKey }
        vault.save(ApiRules.credentials("saved.testrail.com", "person@example.test", "fixture"))
        var offline = true
        startStored { object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int): RailPage? = if (offline) throw java.net.UnknownHostException() else null
        } }
        awaitState { model.state.error != null && !model.state.loading }
        compose.onNodeWithText("saved.testrail.com").assertExists()
        compose.onNodeWithText("Explore demo").performScrollTo().performClick()
        idle()
        act { model.disconnect() }
        assertNotNull("Leaving the demo must not delete the saved API key", vault.read())
        offline = false
        compose.onNodeWithText("Reconnect").performScrollTo().performClick()
        awaitState { model.state.connected && !model.state.demo }
        act { model.disconnect() }
        assertNull(vault.read())
        compose.onNodeWithText("Reconnect").assertDoesNotExist()

        vault.save(ApiRules.credentials("saved.testrail.com", "person@example.test", "fixture"))
        offline = true
        startStored { object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int): RailPage? = throw java.net.UnknownHostException()
        } }
        awaitState { model.state.error != null && !model.state.loading }
        compose.onNodeWithText("Remove").performScrollTo().performClick()
        compose.onNodeWithText("Remove workspace").performClick()
        compose.onNodeWithText("Saved workspace").assertDoesNotExist()
        assertNull(vault.read())
    }

    @Test fun ownResultIsNotRevertedByTheDeviceCopyWhenTheRunIsReopened() {
        // The run revision does not change here, so reopening reuses the saved tests.
        val source = { object : Fixture() {
            override suspend fun answerDetail(endpoint: String) = if (endpoint == "get_run/11")
                JSONObject("""{"id":11,"name":"Smoke","updated_on":500,"is_completed":false,"passed_count":1,"failed_count":1}""") else null
            override suspend fun answer(endpoint: String, offset: Int) = if (endpoint == "get_tests/11") RailPage(listOf(
                item("""{"id":101,"case_id":201,"title":"First","status_id":1}"""), item("""{"id":102,"case_id":202,"title":"Second","status_id":5}"""))) else null
        } }
        fun connect() { startStored(source); idle(); compose.runOnIdle { model.connect("regression.testrail.com", "person@example.test", "fixture") }; awaitState { model.state.connected && !model.state.loading } }
        val account = java.security.MessageDigest.getInstance("SHA-256").digest("https://regression.testrail.com|person@example.test".toByteArray()).joinToString("") { "%02x".format(it) }
        val files = java.io.File(ApplicationProvider.getApplicationContext<Application>().noBackupFilesDir, "case-cache-v1")
        val disk = DeviceCache(ApplicationProvider.getApplicationContext()) { storageKey }
        connect()
        openRuns(); openRun()
        awaitState { disk.read(account, "tests-1-11") != null }
        // Robolectric's AtomicFile cannot replace an existing file on Windows, so make room for the edited copy.
        assertTrue(java.io.File(files, "$account-tests-1-11.enc").delete())
        act { model.open(model.state.items.first { it.id == 102 }) }
        act { model.beginEdit(EditKind.CASE) }
        compose.runOnIdle { model.changeEdit("title", "Second renamed"); model.saveEdit() }
        awaitState { model.editor == null }
        act { model.back() }
        act { model.back() }
        openRun()
        compose.runOnIdle { assertEquals(listOf("First", "Second renamed"), model.state.items.map { it.title }) }
        // A new model has no session memory and starts from the device copy.
        awaitState { disk.read(account, "tests-1-11")?.getJSONArray("items")?.getJSONObject(1)?.getString("title") == "Second renamed" }
        connect()
        openRuns(); openRun()
        compose.runOnIdle { assertEquals(listOf("First", "Second renamed"), model.state.items.map { it.title }) }
        act { model.disconnect() }
        assertEquals(emptyList<String>(), files.list().orEmpty().toList())
    }

    @Test fun completedRunsFollowTheChosenOrderWithinADate() {
        start(object : Fixture() {
            override suspend fun answer(endpoint: String, offset: Int) = when (endpoint) {
                "get_runs/1" -> RailPage(listOf(item("""{"id":1,"name":"Zulu","is_completed":true,"completed_on":1793836900}"""), item("""{"id":2,"name":"Alpha","is_completed":true,"completed_on":1793836800}""")))
                "get_plans/1" -> RailPage(emptyList())
                else -> null
            }
        })
        openRuns()
        fun top(title: String) = compose.onNodeWithText(title, useUnmergedTree = true).getUnclippedBoundsInRoot().top
        assertTrue(top("Zulu") < top("Alpha"))
        compose.onNodeWithText("Order: Date").performClick()
        compose.onNodeWithText("Title").performClick()
        assertTrue(top("Alpha") < top("Zulu"))
    }

    @Test fun descriptionInsideARunCardOpensTheRun() {
        start(DemoSource())
        openRuns()
        compose.onNodeWithText("The essentials, ready for release.").performTouchInput { click() }
        idle()
        compose.runOnIdle { assertEquals(Screen.TESTS, model.state.route.screen) }
    }
}
