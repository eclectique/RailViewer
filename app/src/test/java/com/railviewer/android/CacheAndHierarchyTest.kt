package com.railviewer.android

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CacheAndHierarchyTest {
    @Test fun percentageRoundsLikeTheProvidedWebExample() {
        assertEquals(34, roundedPercent(119, 355))
        assertEquals(32, roundedPercent(113, 355))
        assertEquals(99, roundedPercent(184, 185))
        assertEquals(13, roundedPercent(1, 8))
        assertEquals(0, roundedPercent(0, 0))
        assertEquals(100, roundedPercent(355, 355))
        assertEquals(0, roundedPercent(-1, 355))
        assertEquals(50, roundedPercent(Long.MAX_VALUE / 2, Long.MAX_VALUE))
    }
    private fun row(id: Int, updated: Long = 100, created: Long = 90, title: String = "Case $id") =
        RailItem(JSONObject().put("id", id).put("updated_on", updated).put("created_on", created).put("title", title))
    private fun source(block: (String, Int) -> RailPage) = object : RailSource {
        override suspend fun page(endpoint: String, collection: String, offset: Int) = block(endpoint, offset)
        override suspend fun detail(endpoint: String) = JSONObject()
    }
    @Test fun incrementalSyncRequestsOnlyDeltasAndReplacesChangedCases() = runBlocking {
        val calls = mutableListOf<String>()
        val old = CaseSnapshot(listOf(row(1), row(2)), emptyList(), 100, 90)
        val result = syncCases(source { endpoint, offset ->
            calls += "$endpoint@$offset"
            when {
                "updated_after" in endpoint && offset == 0 -> RailPage(listOf(row(1, 110, title = "Changed")), 250)
                "updated_after" in endpoint -> RailPage(listOf(row(3, 120, 120)))
                else -> RailPage(listOf(row(3, 120, 120)))
            }
        }, 7, 9, old)
        assertEquals(listOf("get_cases/7&suite_id=9&updated_after=98@0", "get_cases/7&suite_id=9&updated_after=98@250", "get_cases/7&suite_id=9&created_after=88@0"), calls)
        assertEquals(listOf(1, 2, 3), result.items.map { it.id })
        assertEquals("Changed", result.items.first().title)
        assertEquals(120, result.updated)
        assertEquals(120, result.created)
        assertEquals("Case 1", old.items.first().title)
    }
    @Test fun failureDoesNotAdvanceCheckpointOrMutateSavedData() {
        val old = CaseSnapshot(listOf(row(1)), emptyList(), 100, 90)
        assertThrows(java.io.IOException::class.java) { runBlocking {
            syncCases(source { _, offset -> if (offset == 0) RailPage(listOf(row(2, 200)), 250) else throw java.io.IOException() }, 1, 0, old)
        } }
        assertEquals(listOf(1), old.items.map { it.id }); assertEquals(100, old.updated)
    }
    @Test fun fullSyncRemovesAbsentCasesAndDeltaHonorsDeletionMarkers() = runBlocking {
        val old = CaseSnapshot(listOf(row(1), row(2)), emptyList(), 100, 90)
        val removed = RailItem(JSONObject(row(1, 110).json.toString()).put("is_deleted", 1))
        val delta = syncCases(source { _, _ -> RailPage(listOf(removed)) }, 1, 0, old)
        assertEquals(listOf(2), delta.items.map { it.id })
        val full = syncCases(source { _, _ -> RailPage(listOf(row(3))) }, 1, 0, null)
        assertEquals(listOf(3), full.items.map { it.id })
    }
    @Test fun snapshotRoundTripsHierarchyAndServerWatermarks() {
        val data = CaseSnapshot(listOf(row(1)), listOf(CaseSection(7, "Parent", null, 1), CaseSection(8, "Child", 7, 2)), 200, 100)
        val restored = CaseSnapshot.from(data.json())
        assertEquals(data.sections, restored.sections); assertEquals(200, restored.updated)
        assertEquals("Case 1", restored.items.single().title)
    }
    @Test fun diskCacheIsEncryptedIsolatedAuthenticatedAndSurvivesRecreation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val account = "a".repeat(64); val other = "b".repeat(64)
        val cache = DeviceCache(app) { key }
        cache.clear(account); cache.clear(other)
        cache.write(account, "cases-1-2", JSONObject().put("title", "Private case title"))
        val file = File(app.noBackupFilesDir, "case-cache-v1/$account-cases-1-2.enc")
        assertFalse(String(file.readBytes()).contains("Private case title"))
        assertEquals("Private case title", DeviceCache(app) { key }.read(account, "cases-1-2")!!.getString("title"))
        assertNull(cache.read(other, "cases-1-2")); assertNull(cache.read(account, "cases-1-3"))
        cache.write(other, "cases-1-2", JSONObject().put("title", "Other account"))
        val bytes = file.readBytes(); bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte(); file.writeBytes(bytes)
        assertNull(cache.read(account, "cases-1-2"))
        cache.clear(account)
        assertEquals("Other account", cache.read(other, "cases-1-2")!!.getString("title"))
        cache.clear(other)
    }
    @Test fun writeFinishingAfterDisconnectDoesNotRestoreClearedData() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val account = "c".repeat(64)
        val cache = DeviceCache(app) { key }
        cache.write(account, "cases-1-2", JSONObject().put("title", "Private"))
        cache.close(account)
        cache.write(account, "cases-1-2", JSONObject().put("title", "Late write"))
        assertNull(cache.read(account, "cases-1-2"))
        cache.open(account)
        cache.write(account, "cases-1-2", JSONObject().put("title", "Reconnected"))
        assertEquals("Reconnected", cache.read(account, "cases-1-2")!!.getString("title"))
        cache.clear(account)
    }
    @Test fun addedResultMovesOneTestBetweenStatusCounts() {
        val run = JSONObject("""{"passed_count":2,"untested_count":1,"custom_status1_count":0}""")
        val moved = movedStatusCount(run, 3, 1, emptyMap())
        assertEquals(3, moved.getInt("passed_count")); assertEquals(0, moved.getInt("untested_count"))
        assertEquals(1, movedStatusCount(run, 3, 6, mapOf(6 to "custom_status1")).getInt("custom_status1_count"))
        // Unknown or already empty statuses leave the server's totals alone.
        assertSame(run, movedStatusCount(run, 3, 9, emptyMap())); assertSame(run, movedStatusCount(run, 5, 1, emptyMap())); assertSame(run, movedStatusCount(run, 1, 1, emptyMap()))
        assertEquals(2, run.getInt("passed_count"))
    }
    @Test fun progressUsesEveryStatusAndWorkspaceCustomColors() {
        val item = RailItem(JSONObject("""{"passed_count":109,"failed_count":8,"untested_count":10,"custom_status1_count":2}"""))
        val segments = statusSegments(item, ViewerState(statusNames = mapOf(6 to "custom_status1"), statusColors = mapOf(6 to 0x00AABC)))
        assertEquals(129, segments.sumOf { it.count })
        assertEquals(0xF47F8A, segments.first { it.id == 5 }.rgb)
        assertEquals(0x00AABC, segments.first { it.id == 6 }.rgb)
        assertEquals(0, statusSegments(RailItem(JSONObject()), ViewerState()).size)
    }
    @Test fun planEntriesKeepDepthWithoutMilestoneFolders() {
        val runs = planRuns(JSONObject("""{"entries":[{"id":"a","name":"Release entry","runs":[{"id":1},{"id":2}]}]}"""))
        val rows = planRows(runs)
        assertEquals(listOf(0, 1, 1), rows.map { it.depth })
        assertEquals(setOf("entry-a"), rows.last().ancestors)
        assertNotEquals(runs.first().rowKey, runs.first().asKind("plan").rowKey)
    }
    @Test fun planEntriesKeepConfigurationGroupAndClosedState() {
        val runs = planRuns(JSONObject("""{"entries":[{"id":"a","name":"Android","runs":[{"id":1,"config":"Pixel","is_completed":true}]},{"id":"b","name":"iOS","runs":[{"id":2}]}]}"""))
        assertEquals(listOf("Android", "iOS"), runs.map { it.json.text("_entry_name") })
        assertTrue(runs.first().json.optBoolean("is_completed"))
        assertEquals("Pixel", runs.first().json.text("config"))
    }
    @Test fun planOverviewUsesServerTotalsOrAggregatesChildRuns() {
        val plan = JSONObject("""{"entries":[{"runs":[{"id":1,"passed_count":3,"failed_count":1},{"id":2,"passed_count":2,"untested_count":4}]}]}""")
        val summary = planOverview(plan)
        assertEquals(5, summary.optInt("passed_count")); assertEquals(1, summary.optInt("failed_count"))
        assertEquals(4, summary.optInt("untested_count"))
        plan.put("passed_count", 20)
        assertEquals(20, planOverview(plan).optInt("passed_count"))
    }
    @Test fun reusesClosedOrVersionedRunButNotUnverifiableOpenSnapshot() {
        val open = JSONObject("""{"passed_count":2,"failed_count":1,"is_completed":false}""")
        assertFalse(sameRunRevision(open, JSONObject(open.toString())))
        open.put("updated_on", 123)
        assertTrue(sameRunRevision(open, JSONObject(open.toString())))
        assertFalse(sameRunRevision(open, JSONObject(open.toString()).put("updated_on", 124)))
        assertFalse(sameRunRevision(open, JSONObject(open.toString()).put("failed_count", 2)))
        val closed = JSONObject(open.toString()).put("is_completed", true)
        assertTrue(sameRunRevision(closed, JSONObject(closed.toString())))
    }
    @Test fun endpointValidationRestrictsDeltaFiltersToCases() {
        listOf("get_cases/1&suite_id=2&updated_after=100", "get_cases/1&created_after=0").forEach(ApiRules::validateEndpoint)
        listOf("get_milestones/1", "get_tests/1&updated_after=100", "get_cases/1&updated_after=-1", "get_cases/1&created_after=1&created_after=2", "get_cases/1&updated_after=1%26foo=2").forEach {
            assertThrows(IllegalArgumentException::class.java) { ApiRules.validateEndpoint(it) }
        }
    }
}
