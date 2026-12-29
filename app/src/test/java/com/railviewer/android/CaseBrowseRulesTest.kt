package com.railviewer.android

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CaseBrowseRulesTest {
    private val sections = listOf(CaseSection(1, "Root", null, 1), CaseSection(2, "Child", 1, 1), CaseSection(3, "Other", null, 2))
    private fun item(id: Int, folder: Int, priority: Int = 2, type: Int = 1) = RailItem(JSONObject()
        .put("id", id).put("title", "Case $id").put("section_id", folder).put("priority_id", priority).put("type_id", type))
    private val items = listOf(item(1, 1), item(2, 2, 3), item(3, 3))

    @Test fun preservesTreeOrderAndDepth() {
        val rows = sectionTree(sections.reversed())
        assertEquals(listOf(1, 2, 3), rows.map { it.section.id })
        assertEquals(listOf(0, 1, 0), rows.map { it.depth })
    }
    @Test fun malformedCyclesAndOrphansRemainReachable() {
        val malformed = listOf(CaseSection(1,"A",2,0), CaseSection(2,"B",1,0), CaseSection(3,"C",99,0))
        assertEquals(setOf(1,2,3), sectionTree(malformed).map { it.section.id }.toSet())
        assertEquals(setOf(1,2), sectionDescendants(1,malformed))
    }
    @Test fun folderSelectionCanIncludeOrExcludeChildren() {
        assertEquals(listOf(1,2), browse(CaseBrowseOptions(folder = 1)).map { it.id })
        assertEquals(listOf(1), browse(CaseBrowseOptions(folder = 1, includeChildren = false)).map { it.id })
    }
    @Test fun combinesGroupsWithAndAndValuesWithOr() {
        assertEquals(listOf(2), browse(CaseBrowseOptions(folder = 1, choices = mapOf("priority_id" to setOf("3"), "type_id" to setOf("1", "2")))).map { it.id })
        assertTrue(browse(CaseBrowseOptions(choices = mapOf("priority_id" to setOf("3"), "type_id" to setOf("2")))).isEmpty())
    }
    @Test fun folderCountsFollowFiltersAndIncludeNestedMatches() {
        val options = CaseBrowseOptions(choices = mapOf("priority_id" to setOf("3")))
        assertEquals(mapOf(1 to 1, 2 to 1, 3 to 0), counts(options))
        assertEquals(mapOf(1 to 0, 2 to 0, 3 to 0), counts(options.copy(query = "absent")))
        assertEquals(mapOf(1 to 2, 2 to 1, 3 to 1), counts(options.clearedFilters()))
    }
    @Test fun folderCountsPreviewOtherFoldersEvenWhenOneIsSelectedOrCollapsed() {
        val options = CaseBrowseOptions(folder = 3, choices = mapOf("priority_id" to setOf("3")),
            collapsedFolders = setOf(1), collapsedGroups = setOf(2))
        assertTrue(browse(options).isEmpty())
        assertEquals(mapOf(1 to 1, 2 to 1, 3 to 0), counts(options))
        assertEquals(mapOf(1 to 0, 2 to 1, 3 to 0), counts(options.copy(includeChildren = false)))
    }
    @Test fun folderCountsUseTheSameCustomReferenceAndDateFiltersAsCases() {
        val timestamp = java.time.LocalDate.parse("2026-11-05").atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond()
        val sample = items.map { RailItem(JSONObject(it.json.toString()).put("custom_tags", org.json.JSONArray(listOf(1, 3)))
            .put("refs", "TICKET-${it.id}").put("created_on", timestamp).put("updated_on", timestamp)) }
        val options = CaseBrowseOptions(choices = mapOf("custom_tags" to setOf("3")), references = "TICKET-2",
            createdFrom = "2026-11-05", updatedTo = "2026-11-05")
        assertEquals(mapOf(1 to 1, 2 to 1, 3 to 0), filteredFolderCounts(sample, sections, options, FieldCatalog(), 1))
        assertEquals(mapOf(1 to 0, 2 to 0, 3 to 0), filteredFolderCounts(sample, sections,
            options.copy(createdFrom = "2026-11-06"), FieldCatalog(), 1))
    }
    @Test fun clearingFiltersAndResettingFolderViewAreIndependent() {
        val options = CaseBrowseOptions(query = "checkout", folder = 2, includeChildren = false,
            choices = mapOf("priority_id" to setOf("3")), references = "ABC", createdFrom = "2026-11-05",
            sort = "title", descending = true, collapsedFolders = setOf(1), collapsedGroups = setOf(2), showFolders = false)
        val reset = options.resetFolderView()
        assertNull(reset.folder)
        assertTrue(reset.includeChildren && reset.showFolders)
        assertTrue(reset.collapsedFolders.isEmpty() && reset.collapsedGroups.isEmpty())
        assertEquals(options.choices, reset.choices)
        assertEquals(options.query, reset.query)
        assertEquals(options.references, reset.references)
        assertEquals(options.createdFrom, reset.createdFrom)
        assertEquals(options.sort, reset.sort)
        assertEquals(0, options.clearedFilters().filterCount)
        assertEquals(options.collapsedFolders, options.clearedFilters().collapsedFolders)
        assertEquals(options.collapsedGroups, options.clearedFilters().collapsedGroups)
        assertEquals(options.folder, options.clearedFilters().folder)
        assertFalse(options.clearedFilters().showFolders)
    }
    @Test fun supportsLabelsCustomMultiselectBooleansAndMissingValues() {
        val json = JSONObject("""{"labels":[{"title":"Smoke"}],"custom_tags":[1,3],"custom_auto":false}""")
        assertEquals(setOf("Smoke"), caseValues(json, "labels"))
        assertEquals(setOf("1","3"), caseValues(json, "custom_tags"))
        assertEquals(setOf("0"), caseValues(json, "custom_auto"))
        assertEquals(setOf(""), caseValues(json, "missing"))
    }
    @Test fun descendingSortKeepsStableIdTieBreaker() {
        assertEquals(listOf(2,1,3), browse(CaseBrowseOptions(sort = "priority_id", descending = true)).map { it.id })
        assertEquals(listOf(3,2,1), browse(CaseBrowseOptions(sort = "id", descending = true)).map { it.id })
    }
    @Test fun validatesDateRangesAndIncludesTheWholeEndDate() {
        assertNotNull(dateRangeError(CaseBrowseOptions(createdFrom = "2026-02-30")))
        assertNotNull(dateRangeError(CaseBrowseOptions(createdTo = "+999999999-12-31")))
        assertNotNull(dateRangeError(CaseBrowseOptions(updatedFrom = "-0001-01-01")))
        assertNotNull(dateRangeError(CaseBrowseOptions(createdFrom = "2026-11-06", createdTo = "2026-11-05")))
        val time = java.time.LocalDate.parse("2026-11-05").atTime(23,59).atZone(java.time.ZoneId.systemDefault()).toEpochSecond()
        val data = listOf(RailItem(JSONObject().put("id",1).put("created_on",time)))
        assertEquals(1, browseCases(data, emptyList(), CaseBrowseOptions(createdTo = "2026-11-05"), FieldCatalog(), 1).size)
    }
    @Test fun fetchesAllPagesAndDoesNotStopAtTheFirst250() = runBlocking {
        val calls = mutableListOf<Int>()
        val source = object : RailSource {
            override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage {
                calls += offset
                return RailPage((offset+1..minOf(offset+250, 553)).map { item(it, 1) }, if (offset < 500) offset+250 else null)
            }
            override suspend fun detail(endpoint: String) = JSONObject()
        }
        val loaded = mutableListOf<RailItem>()
        allPages(source,"get_cases/1","cases") { loaded += it.items }
        assertEquals(listOf(0,250,500), calls)
        assertEquals(553,loaded.size)
    }
    @Test fun paginationFailureRetainsAlreadyDeliveredPagesAndCanResume() = runBlocking {
        val source = object : RailSource {
            override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage {
                if (offset == 250) throw java.io.IOException("Fixture failure")
                return RailPage(listOf(item(1,1)), 250)
            }
            override suspend fun detail(endpoint: String) = JSONObject()
        }
        val loaded = mutableListOf<RailItem>()
        assertThrows(java.io.IOException::class.java) { runBlocking { allPages(source,"get_cases/1","cases") { loaded += it.items } } }
        assertEquals(1,loaded.size)
    }
    @Test fun lettersAreNotTreatedAsACaseIdPrefix() {
        assertTrue(browseCases(listOf(RailItem(JSONObject().put("id", 1).put("title", "Login"))), sections, CaseBrowseOptions(query = "c"), FieldCatalog(), 1).isEmpty())
        assertEquals(listOf(2), browse(CaseBrowseOptions(query = "C2")).map { it.id })
        assertEquals(listOf(2), browse(CaseBrowseOptions(query = "2")).map { it.id })
        assertEquals(listOf(1, 2, 3), browse(CaseBrowseOptions(query = "case")).map { it.id })
    }
    private fun browse(options: CaseBrowseOptions) = browseCases(items, sections, options, FieldCatalog(), 1)
    private fun counts(options: CaseBrowseOptions) = filteredFolderCounts(items, sections, options, FieldCatalog(), 1)
}
