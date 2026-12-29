package com.railviewer.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun CaseBrowser(model: ViewerModel) {
    val state = model.state
    val options = model.caseOptions
    var filterDialog by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val rows = remember(state.items, state.caseSections, options, state.catalog) { browseCases(state.items, state.caseSections, options, state.catalog, state.route.project) }
    val tree = remember(state.caseSections) { sectionTree(state.caseSections) }
    val sortChoices = linkedMapOf("section" to "Section", "id" to "ID", "title" to "Title", "priority_id" to "Priority",
        "type_id" to "Type", "created_on" to "Created", "updated_on" to "Updated").apply {
        state.catalog.caseFields(state.route.project).filter { it.type in listOf(1, 2, 5, 6, 7, 8, 9, 12) }.forEach { put(it.key, it.label) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RailTextField(options.query, { model.changeCaseOptions(options.copy(query = it)) }, placeholder = { Text("Search case title or ID") },
            fieldName = "Search cases", singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (options.query.isNotBlank()) IconButton(onClick = { model.changeCaseOptions(options.copy(query = "")) }) { Icon(Icons.Rounded.Close, "Clear case search") } })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CompactOutlinedButton(onClick = { model.changeCaseOptions(options.copy(showFolders = !options.showFolders)) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Folders", style = MaterialTheme.typography.labelSmall)
            }
            CompactOutlinedButton(onClick = { filterDialog = true }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                Text(if (options.filterCount == 0) "Filter: None" else "Filters (${options.filterCount})", style = MaterialTheme.typography.labelSmall)
            }
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { sortMenu = true }, contentPadding = PaddingValues(4.dp)) {
                    Text("Sort: ${sortChoices[options.sort] ?: "ID"}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                }
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    sortChoices.forEach { (key, label) -> DropdownMenuItem(text = { Text(label) }, onClick = {
                        model.changeCaseOptions(options.copy(sort = key)); sortMenu = false
                    }) }
                }
            }
            IconButton(onClick = { model.changeCaseOptions(options.copy(descending = !options.descending)) }, modifier = Modifier.size(36.dp)) {
                Icon(if (options.descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward,
                    if (options.descending) "Sort descending; switch to ascending" else "Sort ascending; switch to descending", Modifier.size(18.dp))
            }
        }
        state.cacheNotice?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        Text("${rows.size} matching / ${state.items.size} ${if (state.casesComplete) "cases" else "cases loaded"} · ${state.caseSections.size} folders",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!state.casesComplete) Text(if (state.loading) "Loading all cases… filters update as pages arrive" else "Partial results — resume loading to search the full suite",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        state.error?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            CompactOutlinedButton(onClick = { model.load(more = state.nextOffset != null) }) { Text(if (state.casesComplete) "Retry update" else "Resume loading") }
        }
        state.sectionWarning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth >= 700.dp
            @Composable fun folders(modifier: Modifier) {
                FolderTree(state, tree, options, modifier, model::changeCaseOptions)
            }
            @Composable fun cases(modifier: Modifier) {
                LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
                    options.folder?.let { id -> item {
                        Text(state.caseSections.firstOrNull { it.id == id }?.name ?: "Folder $id", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(options.includeChildren, { model.changeCaseOptions(options.copy(includeChildren = it)) }, Modifier.size(32.dp))
                            Text("Include subfolders", style = MaterialTheme.typography.labelSmall)
                        }
                    } }
                    if (options.sort == "section") {
                        rows.groupBy { it.json.optInt("section_id") }.forEach { (id, cases) ->
                            item(key = "section-$id") {
                                Surface(color = MaterialTheme.colorScheme.surfaceVariant, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                                    Row(Modifier.fillMaxWidth().clickable {
                                        model.changeCaseOptions(options.copy(collapsedGroups = options.collapsedGroups.toggle(id)))
                                    }.padding(6.dp).heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (id in options.collapsedGroups) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                                            "${if (id in options.collapsedGroups) "Expand" else "Collapse"} case group $id", Modifier.size(18.dp))
                                        Text(state.sections[id] ?: if (id == 0) "Unsectioned" else "Section $id", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                        Text(cases.size.toString(), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            if (id !in options.collapsedGroups) items(cases, key = { "case-${it.id}" }) { item -> ItemCard(item, state, { model.open(item) }, {}) }
                        }
                    } else items(rows, key = { "case-${it.id}" }) { item -> ItemCard(item, state, { model.open(item) }, {}) }
                    if (rows.isEmpty() && !state.loading) item {
                        Text(if (state.items.isEmpty()) "No test cases in this suite." else "No cases match this folder and filters.", Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (options.showFolders) folders(Modifier.width(240.dp).fillMaxHeight())
                cases(Modifier.weight(1f).fillMaxHeight())
            } else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (options.showFolders) folders(Modifier.fillMaxWidth().heightIn(max = 190.dp).weight(.38f))
                cases(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
    if (filterDialog) CaseFilterDialog(state, options, { filterDialog = false }) { model.changeCaseOptions(it); filterDialog = false }
}

private fun <T> Set<T>.toggle(value: T) = if (value in this) this - value else this + value

@Composable
private fun FolderTree(state: ViewerState, tree: List<SectionRow>, options: CaseBrowseOptions, modifier: Modifier, change: (CaseBrowseOptions) -> Unit) {
    val counts = remember(state.items, state.caseSections, options, state.catalog, state.route.project) {
        filteredFolderCounts(state.items, state.caseSections, options, state.catalog, state.route.project)
    }
    val visible = remember(tree, options.collapsedFolders) {
        var hiddenBelow: Int? = null
        tree.filter { row ->
            if (hiddenBelow != null && row.depth <= hiddenBelow) hiddenBelow = null
            if (hiddenBelow != null) false else { if (row.section.id in options.collapsedFolders) hiddenBelow = row.depth; true }
        }
    }
    val parents = remember(state.caseSections) { state.caseSections.mapNotNull { it.parent }.toSet() }
    Surface(modifier, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { change(options.copy(folder = null)) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("All folders", style = MaterialTheme.typography.labelSmall) }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { change(options.resetFolderView()) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.RestartAlt, "Reset folder view", Modifier.size(18.dp)) }
                IconButton(onClick = { change(options.copy(collapsedFolders = emptySet(), collapsedGroups = emptySet())) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.UnfoldMore, "Expand all folders", Modifier.size(18.dp)) }
                IconButton(onClick = { change(options.copy(collapsedFolders = state.caseSections.map { it.id }.toSet(), collapsedGroups = state.caseSections.map { it.id }.toSet() + 0)) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.UnfoldLess, "Collapse all folders", Modifier.size(18.dp)) }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(visible, key = { it.section.id }) { row ->
                    val section = row.section
                    val children = section.id in parents
                    Surface(color = if (options.folder == section.id) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().padding(start = (row.depth.coerceAtMost(8) * 12).dp), verticalAlignment = Alignment.CenterVertically) {
                            if (children) IconButton(onClick = { change(options.copy(collapsedFolders = options.collapsedFolders.toggle(section.id))) }, Modifier.size(32.dp)) {
                                Icon(if (section.id in options.collapsedFolders) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                                    "${if (section.id in options.collapsedFolders) "Expand" else "Collapse"} folder ${section.name}", Modifier.size(18.dp))
                            } else Spacer(Modifier.width(32.dp))
                            Row(Modifier.weight(1f).heightIn(min = 34.dp).clickable { change(options.copy(folder = section.id)) }
                                .semantics { contentDescription = "Select folder ${section.name}" }.padding(end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(if (section.id in options.collapsedFolders) Icons.Rounded.Folder else Icons.Rounded.FolderOpen, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(section.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                val count = counts[section.id] ?: 0
                                Text(count.toString(), Modifier.semantics { contentDescription = "${section.name}: $count matching cases" }, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (tree.isEmpty()) item { Text(if (state.loading) "Loading folders…" else "No folders available", Modifier.padding(6.dp), style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun CaseFilterDialog(state: ViewerState, original: CaseBrowseOptions, close: () -> Unit, apply: (CaseBrowseOptions) -> Unit) {
    var draft by remember { mutableStateOf(original) }
    var error by remember { mutableStateOf<String?>(null) }
    val groups = remember(state.catalog, state.items) {
        linkedMapOf<String, Pair<String, Map<String, String>>>().apply {
            fun choices(key: String, label: String, named: Map<Int, String>) {
                val values = named.mapKeys { it.key.toString() }.toMutableMap()
                state.items.forEach { item -> caseValues(item.json, key).forEach { if (it.isNotBlank() && it !in values) values[it] = it } }
                if (values.isNotEmpty()) put(key, label to values)
            }
            choices("priority_id", "Priority", state.catalog.priorities)
            choices("type_id", "Type", state.catalog.types)
            choices("created_by", "Created by", state.catalog.users)
            choices("updated_by", "Updated by", state.catalog.users)
            val labels = state.items.flatMap { caseValues(it.json, "labels") }.filter { it.isNotBlank() }.distinct().sorted()
            if (labels.isNotEmpty()) put("labels", "Labels" to labels.associateWith { it })
            state.catalog.caseFields(state.route.project).filter { it.type in listOf(5, 6, 7, 12) }.forEach { field ->
                val values = when (field.type) { 5 -> mapOf("1" to "Yes", "0" to "No"); 7 -> state.catalog.users.mapKeys { it.key.toString() }; else -> field.options }
                if (values.isNotEmpty()) put(field.key, field.label to values)
            }
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Advanced case filters", style = MaterialTheme.typography.titleMedium)
                Text("Match all filter groups; match any selected value within a group.", style = MaterialTheme.typography.labelSmall)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    groups.forEach { (key, group) ->
                        var expanded by remember(key) { mutableStateOf(key in listOf("priority_id", "type_id")) }
                        val selected = draft.choices[key].orEmpty()
                        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(2.dp)) {
                            Text("${if (expanded) "▾" else "▸"} ${group.first}${if (selected.isEmpty()) "" else " (${selected.size})"}", fontWeight = FontWeight.Bold)
                        }
                        if (expanded) {
                            (mapOf("" to "Not set") + group.second).forEach { (id, label) ->
                                Row(Modifier.fillMaxWidth().clickable { draft = draft.copy(choices = draft.choices + (key to selected.toggle(id))) }, verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(id in selected, null, Modifier.size(34.dp))
                                    Text(label, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                    RailTextField(draft.references, { draft = draft.copy(references = it) }, label = { Text("References contain") }, fieldName = "Filter references", singleLine = true)
                    listOf("Created from" to draft.createdFrom, "Created to" to draft.createdTo, "Updated from" to draft.updatedFrom, "Updated to" to draft.updatedTo).forEach { (label, value) ->
                        RailTextField(value, { date -> draft = when (label) {
                            "Created from" -> draft.copy(createdFrom = date); "Created to" -> draft.copy(createdTo = date)
                            "Updated from" -> draft.copy(updatedFrom = date); else -> draft.copy(updatedTo = date)
                        } }, label = { Text("$label (YYYY-MM-DD)") }, fieldName = label, singleLine = true)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactButton(onClick = { error = dateRangeError(draft); if (error == null) apply(draft) }) { Text("Apply filters") }
                    CompactOutlinedButton(onClick = { draft = draft.clearedFilters(); error = null }) { Text("Clear filters") }
                    TextButton(onClick = close) { Text("Cancel") }
                }
            }
        }
    }
}
