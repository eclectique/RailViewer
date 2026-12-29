package com.railviewer.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** TestRail displays the nearest whole percentage, rather than truncating the fraction. */
internal fun roundedPercent(count: Long, total: Long): Int = if (total <= 0L) 0 else
    kotlin.math.floor(count.coerceIn(0L, total).toDouble() * 100.0 / total + 0.5).toInt()

internal val defaultStatusNames = mapOf(1 to "passed", 2 to "blocked", 3 to "untested", 4 to "retest", 5 to "failed")
internal val defaultStatusColors = mapOf(1 to 0x95D966, 2 to 0xCCCCCC, 3 to 0xF5CD8C, 4 to 0xF0EB75, 5 to 0xF47F8A)

/** Keeps a run's totals in step with a result that was just added, until the server's own counts are loaded. */
internal fun movedStatusCount(run: JSONObject, from: Int, to: Int, names: Map<Int, String>): JSONObject {
    fun key(id: Int) = (names[id]?.takeIf { it.isNotBlank() } ?: defaultStatusNames[id])?.let { "${it}_count" }
    val old = key(from); val new = key(to)
    if (old == null || new == null || old == new || run.optInt(old) <= 0) return run
    return JSONObject(run.toString()).put(old, run.optInt(old) - 1).put(new, run.optInt(new) + 1)
}
internal data class StatusSegment(val id: Int, val label: String, val count: Int, val rgb: Int)
internal fun statusSegments(item: RailItem, state: ViewerState): List<StatusSegment> {
    val known = (defaultStatusNames + state.statusNames.filterValues { it.isNotBlank() }).map { (id, name) ->
        StatusSegment(id, state.statuses[id] ?: name, item.json.optInt("${name}_count").coerceAtLeast(0), state.statusColors[id] ?: defaultStatusColors[id] ?: 0x7062A7)
    }
    val keys = (defaultStatusNames + state.statusNames).values.map { "${it}_count" }.toSet()
    val other = item.json.keys().asSequence().filter { it.endsWith("_count") && it !in keys }.map { key ->
        StatusSegment(-1, key.removeSuffix("_count").replace('_', ' '), item.json.optInt(key).coerceAtLeast(0), 0x7062A7)
    }.toList()
    return (known + other).filter { it.count > 0 }
}

@Composable internal fun StatusBar(item: RailItem, state: ViewerState) {
    val segments = statusSegments(item, state)
    val total = segments.sumOf { it.count.toLong() }
    val empty = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(6.dp).semantics {
        contentDescription = if (total == 0L) "No tests" else segments.joinToString(", ") { "${it.count} ${it.label}" }
    }) {
        if (total == 0L) drawRect(empty) else {
            var x = 0f
            // Reserve one physical pixel for each nonzero status, so small failed counts remain visible.
            val minimum = minOf(1f, size.width / segments.size)
            val available = (size.width - minimum * segments.size).coerceAtLeast(0f)
            segments.forEachIndexed { index, segment ->
                val width = if (index == segments.lastIndex) size.width - x else minimum + available * segment.count / total.toFloat()
                drawRect(Color(0xFF000000L or (segment.rgb.toLong() and 0xFFFFFF)), Offset(x, 0f), Size(width, size.height))
                x += width
            }
        }
    }
}

internal fun RailItem.asKind(kind: String) = RailItem(JSONObject(json.toString()).put("_kind", kind))
internal val RailItem.isPlan get() = json.text("_kind") == "plan"
internal val RailItem.rowKey get() = "${if (isPlan) "plan" else "run"}-$id"
internal fun planRuns(plan: JSONObject): List<RailItem> = plan.optJSONArray("entries")?.let { entries ->
    (0 until entries.length()).flatMap { index ->
        val entry = entries.getJSONObject(index)
        entry.optJSONArray("runs")?.items().orEmpty().map { run ->
            RailItem(JSONObject(run.json.toString()).put("_entry", entry.text("id").ifBlank { "entry-$index" })
                .put("_entry_name", entry.text("name").ifBlank { "Entry ${index + 1}" }).apply { if (plan.optBoolean("is_completed")) put("is_completed", true) })
        }
    }
}.orEmpty()

internal data class RunTreeRow(val key: String, val title: String, val depth: Int, val item: RailItem? = null, val ancestors: Set<String> = emptySet())
internal fun planRows(items: List<RailItem>): List<RunTreeRow> = items.groupBy { it.json.text("_entry") }.flatMap { (entry, runs) ->
    val key = "entry-$entry"
    listOf(RunTreeRow(key, "${runs.first().json.text("_entry_name")} (${runs.size})", 0)) +
        runs.map { RunTreeRow(it.rowKey, it.title, 1, it, setOf(key)) }
}

internal fun planOverview(plan: JSONObject): JSONObject {
    val summary = JSONObject(plan.toString())
    if (summary.keys().asSequence().none { it.endsWith("_count") }) {
        planRuns(plan).forEach { run -> run.json.keys().asSequence().filter { it.endsWith("_count") }.forEach { key ->
            summary.put(key, summary.optInt(key) + run.json.optInt(key))
        } }
    }
    return summary
}

@Composable internal fun RunBrowser(model: ViewerModel) {
    val state = model.state
    val inPlan = state.route.screen == Screen.PLAN
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(if (inPlan) "Section" else "Date") }
    var menu by remember { mutableStateOf(false) }
    var collapsed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    fun toggle(key: String) { collapsed = if (key in collapsed) collapsed - key else collapsed + key }
    val items = state.items.filter { query.isBlank() || it.title.contains(query, true) || it.id.toString().contains(query) || it.json.text("_entry_name").contains(query, true) }
        .let { when (sort) {
            "Title" -> it.sortedBy { row -> row.title.lowercase() }
            "ID" -> it.sortedBy { row -> row.id }
            "Section" -> it
            else -> it.sortedWith(compareByDescending<RailItem> { row -> row.json.optLong("created_on") }.thenByDescending { row -> row.id })
        } }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        if (inPlan) {
            state.detail?.let { plan -> item {
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Release plan", style = MaterialTheme.typography.labelMedium)
                    if (plan.optBoolean("is_completed")) Text("Completed", style = MaterialTheme.typography.labelSmall)
                }
                RunSummary(RailItem(plan), state)
            } }
            item { Text("Test Runs", Modifier.padding(vertical = 6.dp), fontWeight = FontWeight.Bold) }
        }
        item {
            RailTextField(query, { query = it }, singleLine = true, fieldName = "Search runs and releases", placeholder = { Text("Search title or ID") })
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (inPlan) "${items.size} runs" else "${items.size} runs and release plans", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                Box {
                    TextButton(onClick = { menu = true }, contentPadding = PaddingValues(4.dp)) { Text("Order: $sort") }
                    DropdownMenu(menu, { menu = false }) { (if (inPlan) listOf("Section", "Title", "ID") else listOf("Date", "Title", "ID")).forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = { sort = value; menu = false }) } }
                }
            }
        }
        if (inPlan) {
            val rows = planRows(items)
            items(rows.filter { row -> row.ancestors.none { it in collapsed } }, key = { it.key }) { row ->
                if (row.item == null) TreeHeading(row.title, row.key !in collapsed, row.depth) { toggle(row.key) }
                else Column(Modifier.padding(start = 10.dp)) { ItemCard(row.item, state, { model.open(row.item) }, {}) }
            }
            if (items.isEmpty() && !state.loading) item { Text("No runs to show", Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall) }
        } else listOf(false, true).forEach { completed ->
            val label = if (completed) "Completed" else "Open"
            val group = items.filter { it.json.optBoolean("is_completed") == completed }
            item(key = label) { TreeHeading("$label (${group.size})", label !in collapsed, 0) { toggle(label) } }
            if (label !in collapsed) {
                val dates = if (completed) group.sortedByDescending { it.json.optLong("completed_on") }.groupBy {
                    it.json.optLong("completed_on").let { time -> if (time > 0) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(time * 1000)) else "Completion date unavailable" }
                }.mapValues { (_, rows) -> if (sort == "Date") rows else rows.map { it.rowKey }.toSet().let { keys -> group.filter { it.rowKey in keys } } }
                else mapOf("" to group)
                dates.forEach { (date, entries) ->
                    if (date.isNotBlank()) item(key = "$label-$date") { Text(date, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(entries, key = { it.rowKey }) { row ->
                        if (completed) CompletedRunRow(row, state) { model.open(row) }
                        else ItemCard(row, state, { model.open(row) }, {})
                    }
                }
                if (group.isEmpty()) item { Text("No ${label.lowercase()} runs or release plans", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp)) }
            }
        }
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.error?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error); TextButton(onClick = { model.load() }) { Text("Try again") } } }
    }
}

@Composable private fun CompletedRunRow(item: RailItem, state: ViewerState, onClick: () -> Unit) {
    val total = statusSegments(item, state).sumOf { it.count.toLong() }
    val percent = roundedPercent(item.json.optLong("passed_count"), total)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(if (item.isPlan) Icons.Rounded.Folder else Icons.Rounded.PlayCircle,
                if (item.isPlan) "Release plan folder" else "Test run", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                if (item.isPlan) Text("Plan", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("$percent%", style = MaterialTheme.typography.labelSmall)
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp))
        }
    }
}

@Composable private fun TreeHeading(title: String, expanded: Boolean, depth: Int, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = (depth.coerceAtMost(6) * 10 + 4).dp, end = 6.dp).heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight, if (expanded) "Collapse $title" else "Expand $title", Modifier.size(18.dp))
            Icon(Icons.Rounded.FolderOpen, null, Modifier.padding(end = 4.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}
