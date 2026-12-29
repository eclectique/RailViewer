package com.railviewer.android

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import android.app.Application
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerUiTest {
    val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: org.junit.rules.TestRule = org.junit.rules.RuleChain.outerRule(object : org.junit.rules.ExternalResource() {
        override fun before() {
            ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("preferences", 0).edit().clear().commit()
            ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("case_browser_preferences", 0).edit().clear().commit()
        }
    }).around(compose)

    @Test fun closedRunHasNoEditAndHierarchyKeepsPlanGroups() {
        demo()
        compose.onNodeWithText("Mobile experience").performClick()
        compose.onNodeWithText("Test Runs and Releases").performClick()
        compose.onNodeWithText("Open (3)").assertExists()
        compose.onNodeWithText("Completed (2)").assertExists()
        compose.onNodeWithText("Milestones & releases").assertDoesNotExist()
        screenshot("24-run-hierarchy")
        compose.onNodeWithText("Accessibility review").performScrollTo().performClick()
        compose.onNodeWithText("Closed").assertExists()
        compose.onNodeWithText("Edit run").assertDoesNotExist()
        screenshot("25-closed-run")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("November release").performScrollTo().performClick()
        compose.onNodeWithText("Mobile configurations (3)").performScrollTo().assertExists()
        compose.onNodeWithText("Mobile configurations (3)").performClick()
        compose.onNodeWithText("Release 2.8 \u00b7 Smoke tests").assertDoesNotExist()
        compose.onNodeWithText("Mobile configurations (3)").performClick()
        compose.onNodeWithText("Release 2.8 \u00b7 Smoke tests").performScrollTo().assertExists()
        screenshot("26-plan-entry-hierarchy")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("October release").performScrollTo().performClick()
        compose.onNodeWithText("Completed").assertExists()
        compose.onNodeWithText("Mobile configurations (1)").performScrollTo().assertExists()
        compose.onNodeWithText("Accessibility review").performScrollTo().performClick()
        compose.onNodeWithText("Edit run").assertDoesNotExist()
    }

    @Test fun backMakesNoRequestsAndReopeningCasesUsesOnlyDeltas() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val calls = mutableListOf<String>()
        var fail = false
        val demoSource = DemoSource()
        lateinit var model: ViewerModel
        fun awaitState(condition: () -> Boolean) = compose.waitUntil(10000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            condition()
        }
        compose.runOnUiThread {
            model = ViewerModel(app) {
                object : RailSource {
                    override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage {
                        calls += endpoint
                        if (endpoint.startsWith("get_cases/") && fail) throw java.io.IOException()
                        if (endpoint.contains("updated_after")) return RailPage(listOf(RailItem(org.json.JSONObject()
                            .put("id", 201).put("title", "Updated cached title").put("updated_on", 1990000000L).put("created_on", 1793836800L))))
                        if (endpoint.contains("created_after")) return RailPage(emptyList())
                        return demoSource.page(endpoint, collection, offset)
                    }
                    override suspend fun detail(endpoint: String): org.json.JSONObject { calls += endpoint; return demoSource.detail(endpoint) }
                }
            }
            compose.activity.setContent { RailViewer(model) }
        }
        compose.runOnIdle { model.connect("cache-fixture.testrail.com", "cache@example.test", "fixture", remember = false) }
        awaitState { model.state.connected && !model.state.loading }
        compose.runOnIdle { model.open(model.state.items.first()) }
        compose.runOnIdle { model.projectTab(Screen.CASES) }
        awaitState { model.state.casesComplete && !model.state.loading && calls.contains("get_result_fields") }
        compose.runOnIdle { model.open(model.state.items.first()) }
        awaitState { !model.state.loading && model.state.detail != null }
        var before = 0
        compose.runOnIdle { before = calls.size; model.back() }
        compose.runOnIdle {
            org.junit.Assert.assertEquals(before, calls.size)
            org.junit.Assert.assertEquals(6, model.state.items.size)
            model.back(); before = calls.size; model.projectTab(Screen.CASES)
        }
        awaitState { !model.state.loading && model.state.items.any { it.title == "Updated cached title" } }
        compose.runOnIdle {
            val caseCalls = calls.drop(before).filter { it.startsWith("get_cases/") }
            org.junit.Assert.assertEquals(2, caseCalls.size)
            org.junit.Assert.assertTrue(caseCalls.all { "_after=" in it })
            org.junit.Assert.assertEquals(6, model.state.items.size)
            fail = true; model.load()
        }
        awaitState { !model.state.loading && model.state.error != null }
        compose.runOnIdle {
            org.junit.Assert.assertEquals(6, model.state.items.size)
            org.junit.Assert.assertTrue(model.state.casesComplete)
            org.junit.Assert.assertTrue(model.state.items.any { it.title == "Updated cached title" })
        }
        screenshot("27-cached-cases-offline")
        compose.runOnIdle { fail = false; before = calls.size; model.load(force = true) }
        awaitState { !model.state.loading && model.state.items.none { it.title == "Updated cached title" } }
        compose.runOnIdle {
            org.junit.Assert.assertEquals(listOf("get_cases/1"), calls.drop(before).filter { it.startsWith("get_cases/") })
            model.back(); before = calls.size; model.projectTab(Screen.RUNS)
        }
        awaitState { !model.state.loading && model.state.route.screen == Screen.RUNS }
        compose.runOnIdle {
            org.junit.Assert.assertEquals(listOf("get_runs/1", "get_plans/1"), calls.drop(before))
            org.junit.Assert.assertTrue(model.state.items.any { it.isPlan })
            org.junit.Assert.assertTrue(model.state.items.any { !it.isPlan })
        }
    }

    @Test fun inlineResultsPaginateRetryAndStayScopedToTheTest() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val demoSource = DemoSource()
        val requests = mutableListOf<String>()
        var failMore = true
        lateinit var model: ViewerModel
        fun awaitState(condition: () -> Boolean) = compose.waitUntil(10000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); condition()
        }
        compose.runOnUiThread {
            model = ViewerModel(app) { object : RailSource {
                override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage {
                    requests += "$endpoint@$offset"
                    if (endpoint == "get_results/101") {
                        if (offset == 250 && failMore) throw java.io.IOException()
                        val result = RailItem(org.json.JSONObject().put("id", if (offset == 0) 501 else 502).put("status_id", 1)
                            .put("comment", if (offset == 0) "Current execution comment" else "Earlier execution comment"))
                        return RailPage(listOf(result), if (offset == 0) 250 else null)
                    }
                    if (endpoint == "get_results/102") throw java.io.IOException()
                    return demoSource.page(endpoint, collection, offset)
                }
                override suspend fun detail(endpoint: String) = demoSource.detail(endpoint)
            } }
            compose.activity.setContent { RailViewer(model) }
        }
        compose.runOnIdle { model.connect("inline-fixture.testrail.com", "inline@example.test", "fixture", remember = false) }
        awaitState { model.state.connected && !model.state.loading }
        compose.runOnIdle { model.open(model.state.items.first()); model.projectTab(Screen.RUNS) }
        awaitState { !model.state.loading }
        compose.runOnIdle { model.open(model.state.items.first { !it.isPlan && it.id == 11 }) }
        awaitState { !model.state.loading }
        compose.runOnIdle { model.open(model.state.items.first { it.id == 101 }) }
        awaitState { model.state.results.size == 1 && !model.state.resultsLoading }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Current execution comment"))
        compose.onNodeWithText("Results & Comments").assertHasNoClickAction()
        compose.onNodeWithText("Load more results").performScrollTo().performClick()
        awaitState { model.state.resultsError != null && !model.state.resultsLoading }
        compose.runOnIdle {
            org.junit.Assert.assertNotNull(model.state.detail)
            org.junit.Assert.assertEquals(Screen.CASE, model.state.route.screen)
            org.junit.Assert.assertEquals(1, model.state.results.size)
            failMore = false
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Try again"))
        compose.onNodeWithText("Try again").performClick()
        awaitState { model.state.results.size == 2 && !model.state.resultsLoading }
        compose.runOnIdle {
            org.junit.Assert.assertEquals(listOf("get_results/101@0", "get_results/101@250", "get_results/101@250"), requests.filter { it.startsWith("get_results") })
            model.back()
            // Same repository case in another test must not inherit the first test's comments.
            model.open(RailItem(org.json.JSONObject().put("id", 102).put("case_id", 201).put("title", "Second execution")))
        }
        awaitState { model.state.resultsError != null && !model.state.resultsLoading }
        compose.runOnIdle {
            org.junit.Assert.assertEquals(Screen.CASE, model.state.route.screen)
            org.junit.Assert.assertEquals(102, model.state.route.item!!.id)
            org.junit.Assert.assertTrue(model.state.results.isEmpty())
            org.junit.Assert.assertNotNull(model.state.detail)
            org.junit.Assert.assertNull(model.state.error)
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Try again"))
        screenshot("28-inline-results-error")
    }

    @Test fun summaryRoundsToTheNearestWholePercent() {
        compose.runOnUiThread { compose.activity.setContent {
            androidx.compose.material3.MaterialTheme {
                RunSummary(RailItem(org.json.JSONObject("""{"passed_count":119,"failed_count":3,"blocked_count":1,"untested_count":225,"custom_status1_count":6,"custom_status2_count":1}""")), ViewerState())
            }
        } }
        compose.onNodeWithText("34% passed").assertIsDisplayed()
        screenshot("29-rounded-percentage")
    }

    @Test fun connectionFormPreservesCredentialsAndCopiesOnlySafeDiagnostics() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var received: Credentials? = null
        compose.runOnUiThread {
            val model = ViewerModel(app) { credentials ->
                received = credentials
                object : RailSource {
                    override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage =
                        throw ApiFailure.from(endpoint, 401, "application/json", """{"error":"Authentication failed: invalid credentials"}""", null)
                    override suspend fun detail(endpoint: String) = org.json.JSONObject()
                }
            }
            compose.activity.setContent { RailViewer(model) }
        }
        compose.onNodeWithContentDescription("Workspace URL").performTextInput("example.testrail.com")
        compose.onNodeWithContentDescription("Email address").performTextInput(" Person+phone@example.test ")
        compose.onNodeWithContentDescription("API key").performTextInput(" AbC+/-_123= ")
        compose.onNodeWithText("Connect workspace").performScrollTo().performClick()
        compose.onNodeWithText("Copy connection details").performScrollTo().performClick()
        compose.onNodeWithText("Details copied — no credentials included").assertExists()
        compose.runOnIdle {
            org.junit.Assert.assertEquals("Person+phone@example.test", received?.email)
            org.junit.Assert.assertEquals("AbC+/-_123=", received?.key)
            val clipboard = app.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val report = clipboard.primaryClip!!.getItemAt(0).text.toString()
            org.junit.Assert.assertTrue(report.contains("HTTP: 401"))
            org.junit.Assert.assertTrue(report.contains("Endpoint: get_projects"))
            org.junit.Assert.assertFalse(report.contains("Person+phone"))
            org.junit.Assert.assertFalse(report.contains("AbC+/-_123="))
        }
        screenshot("10-connection-diagnostics")
    }
    @Test
    @Config(qualifiers = "w320dp-h640dp-320dpi")
    fun editsRunCaseAndAddsACommentInDemo() {
        demo()
        compose.onNodeWithText("Mobile experience").performClick()
        compose.onNodeWithText("Test Runs and Releases").performClick()
        compose.onNodeWithText("Release 2.8 · Smoke tests").performClick()
        compose.onNodeWithText("Edit run").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Name").performTextReplacement("Mobile regression review")
        screenshot("16-edit-run", dialog = true)
        compose.onNodeWithText("Save changes").performClick()
        compose.onNodeWithText("Run saved").assertExists()
        compose.onNodeWithText("Sign in with a valid account").performScrollTo().performClick()
        compose.onNodeWithText("Edit case").performClick()
        compose.onNodeWithContentDescription("Title").performTextReplacement("Sign in from the mobile client")
        screenshot("17-edit-case", dialog = true)
        compose.onNodeWithText("Save changes").performClick()
        compose.onNodeWithText("Case saved").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Add result"))
        compose.onNodeWithText("Add result").performClick()
        compose.onNodeWithContentDescription("Comment").performTextInput("Checked on mobile. Ready for review.")
        screenshot("18-add-result", dialog = true)
        compose.onNode(hasText("Add result") and hasAnyAncestor(isDialog())).performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Checked on mobile. Ready for review."))
        compose.onNodeWithText("Checked on mobile. Ready for review.").assertIsDisplayed()
        screenshot("19-added-comment")
    }
    @Test fun htmlStepsAndResultsDisplayReadableText() {
        var openedUrl: String? = null
        val title = "Verify that the request checkbox is displayed on Checkout only when enabled in settings"
        val detail = org.json.JSONObject().put("custom_steps", "<p><strong>Area:</strong> Checkout</p><p>Verify the request checkbox.</p>")
        val result = RailItem(org.json.JSONObject().put("id", 701).put("status_id", 5).put("comment",
            "<p>Ticket: <a href=\"https://example.test/browse/DEMO-42\" title=\"[automation-result:internal]\">DEMO-42</a><br>Status: failed<br>Attempt history: blocked -&gt; failed<br><br>Error details:<br>Request failed with status code 429</p>"))
        compose.runOnUiThread {
            compose.activity.setContent {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides object : androidx.compose.ui.platform.UriHandler {
                    override fun openUri(uri: String) { openedUrl = uri }
                }) {
                    androidx.compose.material3.MaterialTheme(colorScheme = Midnight, typography = CompactTypography) {
                        androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize(), color = Midnight.background) {
                            androidx.compose.foundation.lazy.LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                                item { CaseDetail(ViewerState(route = Route(Screen.CASE, title, id = 42)), detail, {}) }
                                item { ResultCard(result, mapOf(5 to "Failed")) }
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("Area: Checkout", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Ticket: DEMO-42", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("blocked -> failed", substring = true).assertExists()
        compose.onNodeWithText("<p>", substring = true).assertDoesNotExist()
        compose.onNodeWithText("automation-result", substring = true).assertDoesNotExist()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        val comment = compose.onNodeWithText("Ticket: DEMO-42", substring = true)
        comment.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val linkPosition = layouts.single().getBoundingBox(10).center
        comment.performTouchInput { click(linkPosition) }
        compose.runOnIdle { org.junit.Assert.assertEquals("https://example.test/browse/DEMO-42", openedUrl) }
        screenshot("15-html-steps-results")
    }
    private fun demo() {
        compose.onNodeWithText("Explore demo").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Mobile experience").assertIsDisplayed()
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
    @Test fun connectionAndProjects() {
        compose.onNodeWithText("Connect workspace").assertIsNotEnabled()
        screenshot("01-connect")
        demo()
        screenshot("02-projects")
        compose.onNodeWithContentDescription("Save Mobile experience").performClick()
        compose.onNodeWithText("Saved", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Mobile experience").assertExists()
        compose.onNodeWithText("Commerce platform").assertDoesNotExist()
        compose.onNodeWithContentDescription("Unsave Mobile experience").performClick()
        compose.onNodeWithText("Keep your favourites here").assertExists()
    }
    @Test fun navigateRunStepsAndResults() {
        demo()
        compose.onNodeWithText("Mobile experience").performClick()
        compose.onNodeWithText("Test Cases").assertExists()
        compose.onNodeWithText("Test Runs and Releases").assertExists()
        compose.onNodeWithText("Test plans").assertDoesNotExist()
        compose.onNodeWithText("Milestones & releases").assertDoesNotExist()
        screenshot("03-project")
        compose.onNodeWithText("Test Runs and Releases").performClick()
        screenshot("04-runs")
        compose.onNodeWithText("Release 2.8 · Smoke tests").performClick()
        screenshot("05-tests")
        compose.onNodeWithText("Sign in with a valid account").performScrollTo().performClick()
        compose.onNodeWithText("STEP 1").assertExists()
        screenshot("06-case")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Results & Comments"))
        compose.onNodeWithText("Results & Comments").assertHasNoClickAction()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Verified on a Pixel device. The flow completed successfully."))
        compose.onNodeWithText("Verified on a Pixel device. The flow completed successfully.").assertIsDisplayed()
        screenshot("07-results")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Search loaded items").assertExists()
    }
    @Test
    @Config(qualifiers = "w320dp-h640dp-320dpi")
    fun caseFoldersFiltersAndSortingOnSmallPhone() {
        demo()
        compose.onNodeWithText("Mobile experience").performClick()
        compose.onNodeWithText("Test Cases").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Select folder User Profile").assertExists()
        screenshot("20-case-folders")
        compose.onNodeWithContentDescription("Collapse folder Mobile app").performClick()
        compose.onNodeWithContentDescription("Select folder User Profile").assertDoesNotExist()
        compose.onNodeWithContentDescription("Expand folder Mobile app").performClick()
        compose.onNodeWithContentDescription("Select folder User Profile").performClick()
        compose.onNodeWithText("Complete checkout with a saved card").assertDoesNotExist()
        compose.onNodeWithText("Filter: None").performClick()
        compose.onNodeWithText("3 - High").performClick()
        screenshot("21-case-filters", dialog = true)
        compose.onNodeWithText("Apply filters").performClick()
        compose.onNodeWithContentDescription("Mobile app: 1 matching cases", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("User Profile: 1 matching cases", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Select folder Checkout").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Checkout: 0 matching cases", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Mobile app: 1 matching cases", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("No cases match this folder and filters.").assertExists()
        compose.onNodeWithContentDescription("Select folder User Profile").performScrollTo().performClick()
        compose.onNodeWithText("Reset a forgotten password").assertExists()
        compose.onNodeWithText("Sign in with a valid account").assertDoesNotExist()
        screenshot("31-filtered-folder-counts")
        compose.onNodeWithText("Reset a forgotten password").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Filters (1)").assertExists()
        compose.onNodeWithText("Reset a forgotten password").assertExists()
        compose.onNodeWithText("Sort: Section").performClick()
        compose.onNodeWithText("Title", useUnmergedTree = true).performClick()
        compose.onNodeWithContentDescription("Sort ascending; switch to descending").performClick()
        compose.onNodeWithContentDescription("Sort descending; switch to ascending").assertExists()
        screenshot("22-cases-filtered-sorted")
        compose.onNodeWithText("Filters (1)").performClick()
        compose.onNodeWithText("Clear filters").performClick()
        compose.onNodeWithText("Apply filters").performClick()
        compose.onNodeWithText("Sign in with a valid account").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-320dpi")
    fun caseFiltersAndFolderViewSurviveNewModelAndResetIndependently() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        lateinit var model: ViewerModel
        fun awaitCases() = compose.waitUntil(10000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            model.state.casesComplete && !model.state.loading
        }
        // New ViewModels deliberately discard all session and navigation memory.
        fun reopenWithNewModel() {
            compose.runOnUiThread {
                model = ViewerModel(app)
                model.demo()
                compose.activity.setContent { RailViewer(model) }
            }
            compose.waitUntil(10000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                model.state.items.isNotEmpty() && !model.state.loading
            }
            compose.onNodeWithText("Mobile experience").performClick()
            compose.onNodeWithText("Test Cases").performScrollTo().performClick()
            awaitCases()
        }
        reopenWithNewModel()
        compose.onNodeWithText("Filter: None").performClick()
        compose.onNodeWithText("3 - High").performClick()
        compose.onNodeWithText("Apply filters").performClick()
        compose.onNodeWithContentDescription("Search cases").performTextInput("password")
        compose.onNodeWithContentDescription("Select folder User Profile").performClick()
        compose.onNodeWithText("Sort: Section").performClick()
        compose.onNodeWithText("Title", useUnmergedTree = true).performClick()
        compose.onNodeWithContentDescription("Sort ascending; switch to descending").performClick()
        compose.onNodeWithContentDescription("Collapse all folders").performClick()
        lateinit var saved: CaseBrowseOptions
        compose.runOnIdle {
            saved = model.caseOptions
            org.junit.Assert.assertEquals(20, saved.folder)
            org.junit.Assert.assertTrue(saved.collapsedFolders.isNotEmpty())
            org.junit.Assert.assertTrue(saved.collapsedGroups.isNotEmpty())
        }

        reopenWithNewModel()
        compose.runOnIdle { org.junit.Assert.assertEquals(saved, model.caseOptions) }
        compose.onNodeWithText("Filters (1)").assertExists()
        compose.onNodeWithContentDescription("Search cases").assertTextContains("password")
        compose.onNodeWithText("Sort: Title").assertExists()
        compose.onNodeWithContentDescription("Sort descending; switch to ascending").assertExists()
        compose.onNodeWithContentDescription("Expand folder Mobile app").assertExists()
        compose.onNodeWithContentDescription("Select folder User Profile").assertDoesNotExist()
        compose.onNodeWithContentDescription("Mobile app: 1 matching cases", useUnmergedTree = true).assertExists()
        screenshot("32-restored-filter-folder-view")

        compose.onNodeWithText("Folders").performClick()
        reopenWithNewModel()
        compose.runOnIdle { org.junit.Assert.assertFalse(model.caseOptions.showFolders) }
        compose.onNodeWithContentDescription("Select folder Mobile app").assertDoesNotExist()
        compose.onNodeWithText("Folders").performClick()
        compose.onNodeWithContentDescription("Reset folder view").performClick()
        compose.runOnIdle {
            val reset = model.caseOptions
            org.junit.Assert.assertEquals(saved.choices, reset.choices)
            org.junit.Assert.assertEquals(saved.query, reset.query)
            org.junit.Assert.assertEquals(saved.sort, reset.sort)
            org.junit.Assert.assertEquals(saved.descending, reset.descending)
            org.junit.Assert.assertNull(reset.folder)
            org.junit.Assert.assertTrue(reset.includeChildren)
            org.junit.Assert.assertTrue(reset.collapsedFolders.isEmpty())
            org.junit.Assert.assertTrue(reset.collapsedGroups.isEmpty())
        }
        compose.onNodeWithContentDescription("Select folder User Profile").assertExists()
        compose.onNodeWithContentDescription("User Profile: 1 matching cases", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Filters (1)").assertExists()

        compose.onNodeWithContentDescription("Select folder User Profile").performClick()
        compose.onNodeWithContentDescription("Collapse folder Mobile app").performClick()
        compose.onNodeWithText("Filters (1)").performClick()
        compose.onNodeWithText("Clear filters").performClick()
        compose.onNodeWithText("Apply filters").performClick()
        reopenWithNewModel()
        compose.onNodeWithText("Filter: None").assertExists()
        compose.onNodeWithContentDescription("Expand folder Mobile app").assertExists()
        compose.runOnIdle {
            org.junit.Assert.assertEquals(20, model.caseOptions.folder)
            org.junit.Assert.assertEquals("password", model.caseOptions.query)
            org.junit.Assert.assertEquals(setOf(10), model.caseOptions.collapsedFolders)
        }
    }

    @Test
    @Config(qualifiers = "w900dp-h600dp-160dpi")
    fun wideMidnightCaseBrowserKeepsFoldersBesideCases() {
        demo()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Midnight", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Mobile experience").performClick()
        compose.onNodeWithText("Test Cases").performClick()
        compose.onNodeWithContentDescription("Select folder User Profile").assertIsDisplayed()
        compose.onNodeWithText("Sign in with a valid account").assertIsDisplayed()
        screenshot("23-wide-midnight-folders")
    }

    @Test fun suitesPlansSearchAndTheme() {
        demo()
        compose.onNodeWithText("Search projects").performTextInput("Commerce")
        compose.onNodeWithText("Mobile experience").assertDoesNotExist()
        compose.onNodeWithText("Commerce platform").performClick()
        compose.onNodeWithText("Test Cases").performClick()
        compose.onNodeWithText("Checkout & payments").performClick()
        compose.onNodeWithText("Sign in with a valid account").assertExists()
        screenshot("30-cases")
        repeat(2) { compose.onNodeWithContentDescription("Back").performClick() }
        compose.onNodeWithText("Test Runs and Releases").performClick()
        compose.onNodeWithText("November release").performScrollTo().performClick()
        compose.onNodeWithText("Release 2.8 · Smoke tests").assertExists()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Dark").performClick()
        compose.onNodeWithText("Connect my workspace").performClick()
        compose.onNodeWithText("Connect to TestRail").assertExists()
        screenshot("08-dark-connect")
        demo()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Midnight", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Done").performClick()
        screenshot("11-midnight-projects")
        compose.onNodeWithText("Mobile experience").performClick()
        compose.onNodeWithText("Test Runs and Releases").performClick()
        compose.onNodeWithText("Release 2.8 · Smoke tests").performClick()
        screenshot("12-midnight-tests")
        compose.runOnIdle {
            val app = compose.activity.application
            org.junit.Assert.assertEquals("Midnight", app.getSharedPreferences("preferences", 0).getString("theme", null))
            org.junit.Assert.assertEquals("Midnight", ViewerModel(app).theme)
        }
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Sign in with a valid account").assertExists()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            org.junit.Assert.assertEquals(android.graphics.Color.rgb(21, 32, 43), bitmap.getPixel(0, view.height / 2))
            bitmap.recycle()
        }
        screenshot("13-midnight-restored")
    }
    @Test
    @Config(qualifiers = "w320dp-h640dp-320dpi")
    fun compactScreenKeepsNavigationAccessible() {
        demo()
        compose.onNodeWithText("Mobile experience").performClick()
        compose.onNodeWithText("Test Runs and Releases").performScrollTo().performClick()
        compose.onNodeWithText("Release 2.8 · Smoke tests").performScrollTo().performClick()
        compose.onNodeWithText("2 passed · 1 failed").assertExists()
        compose.onNodeWithText("Complete checkout with a saved card").assertIsDisplayed()
        screenshot("14-compact-tests")
        compose.onAllNodesWithText("Failed", useUnmergedTree = true).onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Reset a forgotten password").assertExists()
        compose.onNodeWithText("Sign in with a valid account").assertDoesNotExist()
        screenshot("09-compact-filter")
    }
}
