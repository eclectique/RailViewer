package com.railviewer.android

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

data class CaseSection(val id: Int, val name: String, val parent: Int?, val order: Int) {
    companion object { fun from(item: RailItem) = CaseSection(item.id, item.title,
        item.json.optInt("parent_id").takeIf { it > 0 }, item.json.optInt("display_order")) }
}
data class SectionRow(val section: CaseSection, val depth: Int)

/** Iterative traversal also keeps orphans and malformed cycles reachable without recursion. */
internal fun sectionTree(sections: List<CaseSection>): List<SectionRow> {
    val ids = sections.map { it.id }.toSet()
    val children = sections.sortedWith(compareBy<CaseSection> { it.order }.thenBy { it.id }).groupBy { it.parent }
    val result = mutableListOf<SectionRow>()
    val visited = mutableSetOf<Int>()
    fun walk(start: CaseSection) {
        val stack = java.util.ArrayDeque<SectionRow>()
        stack.push(SectionRow(start, 0))
        while (stack.isNotEmpty()) {
            val row = stack.pop()
            if (!visited.add(row.section.id)) continue
            result += row
            children[row.section.id].orEmpty().asReversed().forEach { stack.push(SectionRow(it, row.depth + 1)) }
        }
    }
    sections.filter { it.parent == null || it.parent !in ids }.sortedWith(compareBy<CaseSection> { it.order }.thenBy { it.id }).forEach(::walk)
    sections.filter { it.id !in visited }.forEach(::walk)
    return result
}

internal fun sectionDescendants(id: Int, sections: List<CaseSection>,
    children: Map<Int?, List<CaseSection>> = sections.groupBy { it.parent }): Set<Int> {
    val found = mutableSetOf<Int>()
    val queue = java.util.ArrayDeque<Int>().apply { add(id) }
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        if (found.add(current)) children[current].orEmpty().forEach { queue.add(it.id) }
    }
    return found
}

data class CaseBrowseOptions(
    val query: String = "", val folder: Int? = null, val includeChildren: Boolean = true,
    val choices: Map<String, Set<String>> = emptyMap(), val references: String = "",
    val createdFrom: String = "", val createdTo: String = "", val updatedFrom: String = "", val updatedTo: String = "",
    val sort: String = "section", val descending: Boolean = false,
    val collapsedFolders: Set<Int> = emptySet(), val collapsedGroups: Set<Int> = emptySet(),
    val showFolders: Boolean = true
) {
    val filterCount get() = choices.count { it.value.isNotEmpty() } + listOf(references, createdFrom, createdTo, updatedFrom, updatedTo).count { it.isNotBlank() }
    fun clearedFilters() = copy(choices = emptyMap(), references = "", createdFrom = "", createdTo = "", updatedFrom = "", updatedTo = "")
    fun resetFolderView() = copy(folder = null, includeChildren = true, collapsedFolders = emptySet(), collapsedGroups = emptySet(), showFolders = true)
}

/** Each folder previews its matches using the current filters, independently of the selected folder. */
internal fun filteredFolderCounts(items: List<RailItem>, sections: List<CaseSection>, options: CaseBrowseOptions,
    catalog: FieldCatalog, project: Int): Map<Int, Int> {
    val matches = browseCases(items, sections, options.copy(folder = null), catalog, project)
    val direct = matches.groupingBy { it.json.optInt("section_id") }.eachCount()
    val children = sections.groupBy { it.parent }
    return sections.associate { section ->
        section.id to if (options.includeChildren) sectionDescendants(section.id, sections, children).sumOf { direct[it] ?: 0 }
            else (direct[section.id] ?: 0)
    }
}

internal fun dateRangeError(options: CaseBrowseOptions): String? {
    val dates = listOf(options.createdFrom, options.createdTo, options.updatedFrom, options.updatedTo)
    if (dates.any { it.isNotBlank() && (!it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) || runCatching { LocalDate.parse(it) }.isFailure) }) return "Use dates in YYYY-MM-DD format."
    if ((options.createdFrom.isNotBlank() && options.createdTo.isNotBlank() && options.createdFrom > options.createdTo) ||
        (options.updatedFrom.isNotBlank() && options.updatedTo.isNotBlank() && options.updatedFrom > options.updatedTo)) return "The start date must be on or before the end date."
    return null
}

internal fun caseValues(json: JSONObject, key: String): Set<String> {
    val raw = json.opt(key)
    if (raw == null || raw == JSONObject.NULL) return setOf("")
    if (raw is JSONArray) return (0 until raw.length()).map { i ->
        (raw.opt(i) as? JSONObject)?.let { it.text("title").ifBlank { it.text("name") } } ?: raw.opt(i).toString()
    }.toSet().ifEmpty { setOf("") }
    return setOf(if (raw is Boolean) if (raw) "1" else "0" else raw.toString())
}

internal fun browseCases(items: List<RailItem>, sections: List<CaseSection>, options: CaseBrowseOptions, catalog: FieldCatalog, project: Int): List<RailItem> {
    val folderIds = options.folder?.let { if (options.includeChildren) sectionDescendants(it, sections) else setOf(it) }
    val query = options.query.trim()
    val idQuery = (if (query.startsWith("C", true)) query.drop(1) else query).takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    val zone = ZoneId.systemDefault()
    fun boundary(value: String, after: Boolean): Long? = value.takeIf { it.isNotBlank() }?.let {
        val date = LocalDate.parse(it)
        (if (after) date.plusDays(1) else date).atStartOfDay(zone).toEpochSecond()
    }
    val createdStart = boundary(options.createdFrom, false); val createdEnd = boundary(options.createdTo, true)
    val updatedStart = boundary(options.updatedFrom, false); val updatedEnd = boundary(options.updatedTo, true)
    fun dateMatches(json: JSONObject, key: String, start: Long?, end: Long?): Boolean {
        val value = json.optLong(key)
        return (start == null || value >= start) && (end == null || (value > 0 && value < end))
    }
    val filtered = items.filter { item ->
        val json = item.json
        (folderIds == null || json.optInt("section_id") in folderIds) &&
            (query.isBlank() || item.title.contains(query, true) || (idQuery != null && item.id.toString().contains(idQuery))) &&
            (options.references.isBlank() || json.text("refs").contains(options.references.trim(), true)) &&
            options.choices.all { (key, selected) -> selected.isEmpty() || caseValues(json, key).any { it in selected } } &&
            dateMatches(json, "created_on", createdStart, createdEnd) && dateMatches(json, "updated_on", updatedStart, updatedEnd)
    }
    val order = sectionTree(sections).mapIndexed { index, row -> row.section.id to index }.toMap()
    val fields = catalog.caseFields(project).associateBy { it.key }
    fun label(item: RailItem): String = when (options.sort) {
        "title" -> item.title
        "type_id" -> catalog.types[item.json.optInt("type_id")] ?: item.json.text("type_id")
        else -> fields[options.sort]?.display(item.json.opt(options.sort)) ?: item.json.text(options.sort)
    }.lowercase()
    val comparator = when (options.sort) {
        "section" -> compareBy<RailItem> { order[it.json.optInt("section_id")] ?: Int.MAX_VALUE }.thenBy { it.json.optInt("display_order") }
        "id" -> compareBy { it.id }
        "priority_id", "created_on", "updated_on" -> compareBy { it.json.optLong(options.sort) }
        else -> if (fields[options.sort]?.type == 2) compareBy { it.json.optLong(options.sort) } else compareBy { label(it) }
    }
    return filtered.sortedWith((if (options.descending) comparator.reversed() else comparator).thenBy { it.id })
}

internal suspend fun allPages(source: RailSource, endpoint: String, collection: String, start: Int = 0,
    onPage: (RailPage) -> Unit) {
    var offset = start
    val visited = mutableSetOf<Int>()
    while (true) {
        check(visited.add(offset)) { "TestRail returned a repeated page." }
        val page = source.page(endpoint, collection, offset)
        onPage(page)
        val next = page.nextOffset ?: break
        check(next > offset) { "TestRail returned an invalid next page." }
        offset = next
    }
}
