package com.railviewer.android

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CaseBrowseStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val account = "a".repeat(64)
    private val otherAccount = "b".repeat(64)
    private val allOptions = CaseBrowseOptions(
        query = "C5123", folder = 77, includeChildren = false,
        choices = mapOf("priority_id" to setOf("2", "3"), "custom_automation" to setOf("1"), "labels" to setOf("Smoke", "Regression")),
        references = "DEMO-42", createdFrom = "2026-01-01", createdTo = "2026-11-08",
        updatedFrom = "2026-11-01", updatedTo = "2026-11-08", sort = "priority_id", descending = true,
        collapsedFolders = setOf(10, 77, 12345), collapsedGroups = setOf(0, 20, 777), showFolders = false
    )

    @Before fun clear() {
        context.getSharedPreferences("case_browser_preferences", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun allPreferencesRoundTripWithoutDependingOnLoadedFolders() {
        assertEquals(allOptions, decodeCaseBrowseOptions(encodeCaseBrowseOptions(allOptions)))
        assertEquals(CaseBrowseOptions(), decodeCaseBrowseOptions(encodeCaseBrowseOptions(CaseBrowseOptions())))
    }

    @Test fun newStoreRestoresPreferencesAndKeepsScopesIndependent() {
        CaseBrowseStore(context).apply {
            write(account, 1, 0, allOptions)
            write(account, 1, 2, CaseBrowseOptions(query = "suite two"))
            write(account, 2, 0, CaseBrowseOptions(query = "project two"))
            write(otherAccount, 1, 0, CaseBrowseOptions(query = "another user"))
            write("demo", 1, 0, CaseBrowseOptions(query = "demo only"))
        }
        val recreated = CaseBrowseStore(context)
        assertEquals(allOptions, recreated.read(account, 1, 0))
        assertEquals("suite two", recreated.read(account, 1, 2).query)
        assertEquals("project two", recreated.read(account, 2, 0).query)
        assertEquals("another user", recreated.read(otherAccount, 1, 0).query)
        assertEquals("demo only", recreated.read("demo", 1, 0).query)
        assertEquals(CaseBrowseOptions(), recreated.read(otherAccount, 4, 7))
    }

    @Test fun clearingFiltersPersistsWhileKeepingFolderView() {
        val store = CaseBrowseStore(context)
        store.write(account, 1, 0, allOptions)
        store.write(account, 1, 0, store.read(account, 1, 0).clearedFilters())
        val restored = CaseBrowseStore(context).read(account, 1, 0)
        assertEquals(0, restored.filterCount)
        assertEquals(allOptions.folder, restored.folder)
        assertEquals(allOptions.collapsedFolders, restored.collapsedFolders)
        assertEquals(allOptions.collapsedGroups, restored.collapsedGroups)
        assertFalse(restored.showFolders)
    }

    @Test fun invalidSavedDataFallsBackWithoutCrashingOrApplyingPartialFilters() {
        val malformed = listOf(
            "not json", "[]", "{\"version\":9}",
            "{\"version\":1,\"choices\":{\"priority_id\":[{}]}}",
            "{\"version\":1,\"collapsedFolders\":[-1]}",
            "{\"version\":1,\"folder\":\"wrong\"}",
            "{\"version\":1,\"showFolders\":\"false\"}",
            "{\"version\":1,\"query\":{}}",
            "{\"version\":1,\"createdFrom\":\"2026-02-30\"}",
            "{\"version\":1,\"createdTo\":\"+999999999-12-31\"}",
            "{\"version\":1,\"updatedFrom\":\"2026-11-08\",\"updatedTo\":\"2026-01-01\"}"
        )
        malformed.forEach { assertEquals(it, CaseBrowseOptions(), decodeCaseBrowseOptions(it)) }
        context.getSharedPreferences("case_browser_preferences", Context.MODE_PRIVATE).edit()
            .putInt("v1.$account.1.0", 42).commit()
        assertEquals(CaseBrowseOptions(), CaseBrowseStore(context).read(account, 1, 0))
    }

    @Test fun newOptionalFieldsUseDefaultsForOlderPreferences() {
        val older = JSONObject(encodeCaseBrowseOptions(allOptions))
        older.remove("showFolders")
        older.remove("collapsedGroups")
        val restored = decodeCaseBrowseOptions(older.toString())
        assertTrue(restored.showFolders)
        assertTrue(restored.collapsedGroups.isEmpty())
        assertEquals(allOptions.choices, restored.choices)
        assertEquals(allOptions.collapsedFolders, restored.collapsedFolders)
    }
}
