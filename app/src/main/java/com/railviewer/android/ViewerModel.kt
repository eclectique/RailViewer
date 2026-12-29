package com.railviewer.android

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest

enum class Screen { PROJECTS, PROJECT, RUNS, SUITES, CASES, TESTS, PLAN, CASE }
data class Route(val screen: Screen, val title: String, val id: Int = 0, val project: Int = 0, val suite: Int = 0, val suiteMode: Int = 1, val item: RailItem? = null)
data class ViewerState(
    val connected: Boolean = false,
    val demo: Boolean = false,
    val site: String = "",
    val route: Route = Route(Screen.PROJECTS, "Your projects"),
    val items: List<RailItem> = emptyList(),
    val detail: JSONObject? = null,
    val results: List<RailItem> = emptyList(),
    val resultsNextOffset: Int? = null,
    val resultsLoading: Boolean = false,
    val resultsError: String? = null,
    val resultsRetryMore: Boolean = false,
    val nextOffset: Int? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val connectionDetails: String? = null,
    val statuses: Map<Int, String> = mapOf(1 to "Passed", 2 to "Blocked", 3 to "Untested", 4 to "Retest", 5 to "Failed"),
    val favourites: Set<String> = emptySet(),
    val catalog: FieldCatalog = FieldCatalog(),
    val statusColors: Map<Int, Int> = emptyMap(),
    val statusNames: Map<Int, String> = emptyMap(),
    val untestedStatuses: Set<Int> = setOf(3),
    val sections: Map<Int, String> = emptyMap(),
    val caseSections: List<CaseSection> = emptyList(),
    val casesComplete: Boolean = false,
    val sectionWarning: String? = null,
    val cacheNotice: String? = null,
    val notice: String? = null
)

class ViewerModel @JvmOverloads constructor(
    app: Application,
    private val sourceFactory: (Credentials) -> RailSource = { RailApi(it) }
) : AndroidViewModel(app) {
    var state by mutableStateOf(ViewerState()); private set
    private val vault = CredentialVault(app)
    private val prefs = app.getSharedPreferences("preferences", 0)
    var theme by mutableStateOf(prefs.getString("theme", "System") ?: "System"); private set
    private var source: RailSource? = null
    private var job: Job? = null
    private var resultsJob: Job? = null
    private var account = "demo"
    var editor by mutableStateOf<EditForm?>(null); private set
    private var catalogLoaded = false
    private val caseBrowseStore = CaseBrowseStore(app)
    private var casePreferences by mutableStateOf<Map<String, CaseBrowseOptions>>(emptyMap())
    private fun casePreferenceKey() = "$account:${state.route.project}:${state.route.suite}"
    val caseOptions get() = casePreferences[casePreferenceKey()]
        ?: caseBrowseStore.read(account, state.route.project, state.route.suite)
    fun changeCaseOptions(value: CaseBrowseOptions) {
        casePreferences = casePreferences + (casePreferenceKey() to value)
        caseBrowseStore.write(account, state.route.project, state.route.suite, value)
    }
    private val history = mutableListOf<Route>()
    private val snapshots = mutableMapOf<String, ViewerState>()
    private val caseCache = mutableMapOf<String, CaseSnapshot>()
    private val deviceCache = DeviceCache(app)
    private fun Route.cacheKey() = "${screen.name}-$project-$id-$suite-${if (screen == Screen.CASE) item?.id ?: 0 else 0}"
    private fun Route.caseKey() = "cases-$project-$suite"
    private fun restore(snapshot: ViewerState) = snapshot.copy(catalog = state.catalog, favourites = state.favourites,
        loading = false, resultsLoading = false, error = null, notice = null)
    private suspend fun persist(scope: String, json: JSONObject) {
        if (state.demo) { state = state.copy(cacheNotice = "Kept for this demo session"); return }
        try { withContext(Dispatchers.IO) { deviceCache.write(account, scope, json) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { state = state.copy(cacheNotice = "Device storage unavailable; this list is kept for this session.") }
    }
    val canGoBack get() = history.isNotEmpty()

    init {
        job = viewModelScope.launch {
            state = state.copy(loading = true)
            try {
                val saved = withContext(Dispatchers.IO) { vault.read() }
                state = state.copy(loading = false)
                if (saved != null) connect(saved.site, saved.email, saved.key, remember = false)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { state = state.copy(loading = false, error = "Your saved connection could not be unlocked. Please sign in again.") }
        }
    }

    fun chooseTheme(value: String) { theme = value; prefs.edit { putString("theme", value) } }

    fun connect(site: String, email: String, key: String, remember: Boolean = true) {
        job?.cancel()
        resultsJob?.cancel()
        job = viewModelScope.launch {
            state = state.copy(loading = true, error = null, connectionDetails = null)
            try {
                val credentials = ApiRules.credentials(site, email, key)
                val api = sourceFactory(credentials)
                val projects = api.page("get_projects", "projects")
                val statusItems = api.page("get_statuses", "statuses").items
                val statuses = statusItems.associate { it.id to it.json.text("label").ifBlank { it.json.text("name") } }
                catalogLoaded = false
                if (remember) withContext(Dispatchers.IO) { vault.save(credentials) }
                source = api
                account = MessageDigest.getInstance("SHA-256").digest("${credentials.site}|${credentials.email}".toByteArray()).joinToString("") { "%02x".format(it) }
                history.clear()
                snapshots.clear()
                caseCache.clear()
                casePreferences = emptyMap()
                state = ViewerState(connected = true, site = credentials.site.removePrefix("https://"), items = projects.items,
                    nextOffset = projects.nextOffset, statuses = statuses, favourites = favourites(),
                    statusColors = statusItems.filter { it.json.has("color_medium") }.associate { it.id to it.json.optInt("color_medium") },
                    statusNames = statusItems.associate { it.id to it.json.text("name") },
                    untestedStatuses = statusItems.filter { it.json.optBoolean("is_untested") || it.id == 3 }.map { it.id }.toSet())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                state = state.copy(loading = false, error = friendly(e),
                    connectionDetails = (e as? RailApiException)?.safeDetails(site, BuildConfig.VERSION_NAME, android.os.Build.VERSION.SDK_INT))
            }
        }
    }

    fun demo() {
        job?.cancel()
        resultsJob?.cancel()
        catalogLoaded = false
        source = DemoSource()
        account = "demo"
        history.clear()
        snapshots.clear()
        caseCache.clear()
        casePreferences = emptyMap()
        state = ViewerState(connected = true, demo = true, site = "Demo workspace", favourites = favourites())
        load()
    }

    fun disconnect() {
        job?.cancel()
        resultsJob?.cancel()
        vault.clear()
        if (account != "demo") deviceCache.clear(account)
        source = null
        history.clear()
        snapshots.clear()
        caseCache.clear()
        casePreferences = emptyMap()
        catalogLoaded = false
        editor = null
        state = ViewerState()
    }

    private fun favourites() = prefs.getStringSet("favourites.$account", emptySet())?.toSet() ?: emptySet()
    fun toggleFavourite(id: Int) {
        val values = state.favourites.toMutableSet()
        if (!values.add(id.toString())) values.remove(id.toString())
        prefs.edit { putStringSet("favourites.$account", values) }
        state = state.copy(favourites = values)
    }

    fun open(item: RailItem) {
        val current = state.route
        val route = when (current.screen) {
            Screen.PROJECTS -> Route(Screen.PROJECT, item.title, item.id, item.id, suiteMode = item.json.optInt("suite_mode", 1), item = item)
            Screen.RUNS, Screen.PLAN -> Route(if (item.isPlan) Screen.PLAN else Screen.TESTS, item.title, item.id, current.project, item = item)
            Screen.SUITES -> Route(Screen.CASES, item.title, item.id, current.project, suite = item.id)
            Screen.CASES -> Route(Screen.CASE, item.title, item.id, current.project)
            Screen.TESTS -> Route(Screen.CASE, item.title, item.json.optInt("case_id"), current.project, item = item)
            else -> return
        }
        navigate(route)
    }

    fun projectTab(screen: Screen) {
        val route = state.route
        val target = if (screen == Screen.CASES && route.suiteMode != 1) Screen.SUITES else screen
        navigate(Route(target, when (target) { Screen.RUNS -> "Test Runs and Releases"; Screen.SUITES -> "Test suites"; else -> "Test Cases" },
            route.project, route.project, suiteMode = route.suiteMode))
    }

    fun loadResults(more: Boolean = false) {
        val api = source ?: return
        val route = state.route
        val test = route.item ?: return
        if (route.screen != Screen.CASE) return
        val offset = if (more) state.resultsNextOffset ?: return else 0
        resultsJob?.cancel()
        resultsJob = viewModelScope.launch {
            state = state.copy(resultsLoading = true, resultsError = null)
            try {
                val page = api.page("get_results/${test.id}", "results", offset)
                if (!kotlinx.coroutines.currentCoroutineContext().isActive || source !== api || state.route.cacheKey() != route.cacheKey()) return@launch
                val rows = if (more) (state.results + page.items).distinctBy { it.id } else page.items
                state = state.copy(results = rows, resultsNextOffset = page.nextOffset, resultsLoading = false)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (source === api && state.route.cacheKey() == route.cacheKey())
                    state = state.copy(resultsLoading = false, resultsError = friendly(e), resultsRetryMore = more)
            }
        }
    }
    private fun navigate(route: Route) {
        job?.cancel()
        resultsJob?.cancel()
        snapshots[state.route.cacheKey()] = state.copy(loading = false)
        history.add(state.route)
        state = snapshots[route.cacheKey()]?.let(::restore)?.copy(route = route)
            ?: state.copy(route = route, items = emptyList(), detail = null, nextOffset = null, error = null,
                casesComplete = false, caseSections = emptyList(), sections = emptyMap(), sectionWarning = null,
                cacheNotice = null, notice = null, results = emptyList(), resultsNextOffset = null, resultsLoading = false, resultsError = null)
        load()
    }
    fun back() {
        if (history.isEmpty()) return
        job?.cancel()
        resultsJob?.cancel()
        snapshots[state.route.cacheKey()] = state.copy(loading = false)
        val route = history.removeAt(history.lastIndex)
        val saved = snapshots[route.cacheKey()]
        if (saved != null) state = restore(saved).copy(route = saved.route)
        else { state = state.copy(route = route, items = emptyList(), detail = null, nextOffset = null, error = null); load() }
    }
    fun load(more: Boolean = false, force: Boolean = false) {
        val api = source ?: return
        job?.cancel()
        resultsJob?.cancel()
        val route = state.route
        val offset = if (more) state.nextOffset ?: return else 0
        job = viewModelScope.launch {
            state = state.copy(loading = true, error = null, resultsLoading = false)
            try {
                if (route.screen == Screen.CASE) ensureCatalog(api)
                when (route.screen) {
                    Screen.CASES -> {
                        val key = route.caseKey()
                        val cached = if (force) null else caseCache[key] ?: if (!state.demo) withContext(Dispatchers.IO) {
                            deviceCache.read(account, key)?.let { runCatching { CaseSnapshot.from(it) }.getOrNull() }
                        } else null
                        if (cached != null) {
                            caseCache[key] = cached
                            state = state.copy(items = cached.items, caseSections = cached.sections, sections = cached.sections.associate { it.id to it.name },
                                casesComplete = true, nextOffset = null, cacheNotice = "Saved on device · Checking for new and changed cases…")
                        } else state = state.copy(casesComplete = false, nextOffset = null, cacheNotice = "Loading cases for device storage…")
                        val suffix = if (route.suite > 0) "&suite_id=${route.suite}" else ""
                        val sections = mutableListOf<CaseSection>()
                        try {
                            allPages(api, "get_sections/${route.project}$suffix", "sections") { page -> sections += page.items.map(CaseSection::from) }
                            state = state.copy(caseSections = sections.distinctBy { it.id }, sections = sections.associate { it.id to it.name }, sectionWarning = null)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { state = state.copy(sectionWarning = "Folders could not be updated. Showing saved folders.") }
                        val synced = syncCases(api, route.project, route.suite, cached) { items, next ->
                            state = state.copy(items = items, nextOffset = next)
                        }.copy(sections = state.caseSections)
                        caseCache[key] = synced
                        state = state.copy(items = synced.items, loading = false, casesComplete = true, nextOffset = null,
                            cacheNotice = "Up to date · Saved on device")
                        persist(key, synced.json())
                        ensureCatalog(api)
                    }
                    Screen.RUNS -> {
                        val rows = mutableListOf<RailItem>()
                        allPages(api, "get_runs/${route.project}", "runs") { page ->
                            rows += page.items; state = state.copy(items = rows.toList())
                        }
                        allPages(api, "get_plans/${route.project}", "plans") { page ->
                            rows += page.items.map { it.asKind("plan") }; state = state.copy(items = rows.toList())
                        }
                        state = state.copy(items = rows, nextOffset = null, loading = false)
                    }
                    Screen.TESTS -> {
                        val key = "tests-${route.project}-${route.id}"
                        val disk = if (!more && !force && !state.demo) withContext(Dispatchers.IO) { deviceCache.read(account, key) } else null
                        val cachedRun = disk?.optJSONObject("run") ?: snapshots[route.cacheKey()]?.route?.item?.json
                        val cachedItems = disk?.optJSONArray("items")?.items() ?: state.items
                        val cachedNext = if (disk != null) disk.optInt("next").takeIf { it > 0 } else state.nextOffset
                        if (!more && !force && cachedItems.isNotEmpty()) state = state.copy(items = cachedItems, nextOffset = cachedNext, cacheNotice = "Saved on device · Checking run…")
                        val freshRun = api.detail("get_run/${route.id}")
                        // Keep server closure authoritative even if loading its test page fails.
                        state = state.copy(route = route.copy(item = RailItem(freshRun)))
                        val unchanged = !more && !force && cachedItems.isNotEmpty() && cachedRun != null &&
                            sameRunRevision(cachedRun, freshRun)
                        if (unchanged) {
                            state = state.copy(route = route.copy(item = RailItem(freshRun)), items = cachedItems, nextOffset = cachedNext, loading = false, cacheNotice = "Up to date · Saved on device")
                        } else {
                            val page = api.page("get_tests/${route.id}", "tests", offset)
                            val rows = if (more) (state.items + page.items).distinctBy { it.id } else page.items
                            state = state.copy(route = route.copy(item = RailItem(freshRun)), items = rows, nextOffset = page.nextOffset, loading = false, cacheNotice = "Saved on device")
                            persist(key, JSONObject().put("run", freshRun).put("items", org.json.JSONArray(rows.map { it.json })).put("next", page.nextOffset))
                        }
                    }
                    Screen.PROJECT -> state = state.copy(loading = false)
                    Screen.CASE -> {
                        state = state.copy(loading = false, detail = api.detail("get_case/${route.id}"))
                        loadResults()
                    }
                    Screen.PLAN -> {
                        val plan = api.detail("get_plan/${route.id}")
                        state = state.copy(loading = false, items = planRuns(plan), detail = planOverview(plan), nextOffset = null)
                    }
                    else -> {
                        val (endpoint, collection) = when (route.screen) {
                            Screen.PROJECTS -> "get_projects" to "projects"
                            Screen.RUNS -> "get_runs/${route.project}" to "runs"
                            Screen.SUITES -> "get_suites/${route.project}" to "suites"
                            Screen.CASES -> ("get_cases/${route.project}" + if (route.suite > 0) "&suite_id=${route.suite}" else "") to "cases"
                            Screen.TESTS -> "get_tests/${route.id}" to "tests"
                            else -> error("Unsupported screen")
                        }
                        val page = api.page(endpoint, collection, offset)
                        val updatedRoute = if (route.screen == Screen.TESTS && !more) route.copy(item = RailItem(api.detail("get_run/${route.id}"))) else route
                        val items = if (more) (state.items + page.items).distinctBy { it.id } else page.items
                        state = state.copy(route = updatedRoute, loading = false, items = items, nextOffset = page.nextOffset)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { state = state.copy(loading = false, error = friendly(e), cacheNotice = if (state.items.isNotEmpty()) "Showing saved data · Update incomplete" else state.cacheNotice) }
        }
    }

    private suspend fun ensureCatalog(api: RailSource) {
        if (catalogLoaded) return
        suspend fun optional(endpoint: String): List<RailItem> = try { api.page(endpoint, endpoint.removePrefix("get_")).items }
            catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        val types = optional("get_case_types").associate { it.id to it.title }
        val priorities = optional("get_priorities").associate { it.id to it.title }
        val users = optional("get_users").associate { it.id to it.title }
        val fields = optional("get_case_fields").map { it.json }
        val results = optional("get_result_fields").map { it.json }
        state = state.copy(catalog = FieldCatalog(types, priorities, users, fields, results))
        catalogLoaded = true
    }

    fun beginEdit(kind: EditKind) {
        if (editor != null || state.loading) return
        val api = source ?: return
        val route = state.route
        job?.cancel()
        job = viewModelScope.launch {
            state = state.copy(loading = true, error = null, notice = null)
            try {
                ensureCatalog(api)
                val catalog = state.catalog
                val id = when (kind) { EditKind.CASE -> route.id; EditKind.RUN -> route.id; EditKind.RESULT -> route.item?.id ?: error("Open a test in a run to add a result.") }
                val original = when (kind) {
                    EditKind.CASE -> api.detail("get_case/$id")
                    EditKind.RUN -> api.detail("get_run/$id").also { require(!it.optBoolean("is_completed")) { "This run is closed. Open it in TestRail to make changes." } }
                    EditKind.RESULT -> JSONObject()
                }
                fun choices(values: Map<Int, String>) = values.mapKeys { it.key.toString() }
                val fields = when (kind) {
                    EditKind.RESULT -> listOf(
                        FieldDefinition("status_id", "Status", 6, choices(state.statuses.filterKeys { it !in state.untestedStatuses })),
                        FieldDefinition("comment", "Comment", 3), FieldDefinition("version", "Version", 1),
                        FieldDefinition("elapsed", "Elapsed (e.g. 1m 30s)", 1), FieldDefinition("defects", "Defects", 1),
                        FieldDefinition("assignedto_id", "Assign to", 7, choices(catalog.users))) + catalog.resultFields(route.project).filter { it.type != 15 }
                    EditKind.RUN -> listOf(FieldDefinition("name", "Name", 1, required = true), FieldDefinition("description", "Description", 3), FieldDefinition("refs", "References", 1))
                    EditKind.CASE -> listOf(FieldDefinition("title", "Title", 1, required = true),
                        FieldDefinition("type_id", "Type", 6, choices(catalog.types)), FieldDefinition("priority_id", "Priority", 6, choices(catalog.priorities)),
                        FieldDefinition("refs", "References", 1), FieldDefinition("estimate", "Estimate", 1)) +
                        catalog.caseFields(route.project).filter { it.type != 15 && (original.has(it.key) || it.required) } +
                        listOf("custom_preconds" to "Preconditions", "custom_steps" to "Steps", "custom_expected" to "Expected result", "custom_steps_separated" to "Steps").filter { original.has(it.first) && !original.isNull(it.first) }.map {
                            FieldDefinition(it.first, it.second, if (it.first.endsWith("separated")) 10 else 3)
                        }
                }.distinctBy { it.key }
                val values = fields.associate { field ->
                    val raw = original.opt(field.key)?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
                    field.key to if (field.type in listOf(1, 3, 13)) railText(raw).text else raw
                }
                editor = EditForm(kind, id, original, fields, values)
                state = state.copy(loading = false)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { state = state.copy(loading = false, error = friendly(e)) }
        }
    }

    fun changeEdit(key: String, value: String) { editor?.takeUnless { it.saving || it.uncertain }?.let { editor = it.copy(values = it.values + (key to value), error = null) } }
    fun closeEditor() { if (editor?.saving != true) editor = null }
    fun saveEdit() {
        val form = editor?.takeUnless { it.saving || it.uncertain } ?: return
        val api = source ?: return
        val payload = try { editPayload(form) } catch (e: Exception) { editor = form.copy(error = e.message); return }
        if (form.kind == EditKind.RESULT) { resultsJob?.cancel(); state = state.copy(resultsLoading = false) }
        editor = form.copy(saving = true, error = null)
        // A write is sent once. Ambiguous network failures require inspecting the result before retrying.
        viewModelScope.launch {
            try {
                val endpoint = when (form.kind) { EditKind.RESULT -> "add_result"; EditKind.CASE -> "update_case"; EditKind.RUN -> "update_run" }
                val updated = api.write("$endpoint/${form.id}", payload)
                editor = null
                updateCachedEdit(form, updated)
                when (form.kind) {
                    EditKind.CASE -> {
                        val item = state.route.item?.let { old ->
                            RailItem(JSONObject(old.json.toString()).apply { updated.keys().forEach { key -> if (key != "id") put(key, updated.get(key)) } })
                        }
                        state = state.copy(detail = updated, route = state.route.copy(title = updated.text("title").ifBlank { state.route.title }, item = item), notice = "Case saved")
                    }
                    EditKind.RUN -> state = state.copy(route = state.route.copy(title = updated.text("name").ifBlank { state.route.title }, item = RailItem(updated)), notice = "Run saved")
                    EditKind.RESULT -> {
                        val status = updated.optInt("status_id", state.route.item?.status ?: 3)
                        history.indices.forEach { index ->
                            val previous = history[index]
                            if (previous.screen == Screen.CASE && previous.item?.id == form.id)
                                history[index] = previous.copy(item = RailItem(JSONObject(previous.item.json.toString()).put("status_id", status)))
                        }
                        state = state.copy(route = state.route.copy(item = state.route.item?.let { RailItem(JSONObject(it.json.toString()).put("status_id", status)) }), notice = "Result added")
                        state = state.copy(results = (listOf(RailItem(updated)) + state.results).distinctBy { it.id }, resultsLoading = false)
                        loadResults()
                    }
                }
            } catch (e: Exception) {
                val uncertain = e !is RailApiException
                editor = form.copy(error = if (uncertain) "The save could not be confirmed. Close this form and refresh TestRail before trying again to avoid a duplicate." else if ((e as? RailApiException)?.status == 400) "TestRail rejected these values. Check required fields, status and field formats." else friendly(e), uncertain = uncertain)
            }
        }
    }

    private suspend fun updateCachedEdit(form: EditForm, updated: JSONObject) {
        fun merged(old: RailItem, keepId: Boolean = false) = RailItem(JSONObject(old.json.toString()).apply {
            updated.keys().forEach { key -> if (!keepId || key != "id") put(key, updated.get(key)) }
        })
        snapshots.keys.toList().forEach { key ->
            val saved = snapshots.getValue(key)
            val rows = saved.items.map { old -> when {
                form.kind == EditKind.CASE && saved.route.screen == Screen.CASES && old.id == form.id -> merged(old)
                form.kind == EditKind.CASE && saved.route.screen == Screen.TESTS && old.json.optInt("case_id") == form.id -> merged(old, true)
                form.kind == EditKind.RUN && saved.route.screen in listOf(Screen.RUNS, Screen.PLAN) && !old.isPlan && old.id == form.id -> merged(old)
                form.kind == EditKind.RESULT && saved.route.screen == Screen.TESTS && old.id == form.id && !updated.isNull("status_id") -> RailItem(JSONObject(old.json.toString()).put("status_id", updated.optInt("status_id")))
                else -> old
            } }
            val route = if (form.kind == EditKind.RUN && saved.route.screen == Screen.TESTS && saved.route.id == form.id)
                saved.route.copy(title = updated.text("name"), item = RailItem(updated)) else saved.route
            val detailRoute = if (form.kind == EditKind.RESULT && route.screen == Screen.CASE && route.item?.id == form.id && !updated.isNull("status_id"))
                route.copy(item = RailItem(JSONObject(route.item.json.toString()).put("status_id", updated.optInt("status_id")))) else route
            snapshots[key] = saved.copy(items = rows, route = detailRoute)
        }
        if (form.kind == EditKind.CASE) caseCache.keys.toList().forEach { key ->
            val saved = caseCache.getValue(key)
            if (saved.items.any { it.id == form.id }) {
                val changed = saved.copy(items = saved.items.map { if (it.id == form.id) merged(it) else it })
                caseCache[key] = changed
                persist(key, changed.json())
            }
        }
    }

    private fun friendly(error: Exception): String = when (error) {
        is java.net.UnknownHostException -> "This site could not be reached. Check the address and your connection."
        is java.net.SocketTimeoutException -> "The request timed out. Please try again."
        is javax.net.ssl.SSLException -> "A secure connection could not be established. Check your network and device clock."
        is java.io.IOException -> "Connection interrupted. Check your internet connection and try again."
        is IllegalArgumentException, is IllegalStateException -> error.message ?: "Unable to load this page."
        else -> "Unable to load this page. Check API access or try again."
    }
}
