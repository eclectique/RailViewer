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
    /** Host of the saved connection, offered on the sign-in screen when connecting automatically did not work. */
    val savedSite: String? = null,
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
    /** Set on a saved screen that was left before its list had loaded completely. */
    val interrupted: Boolean = false,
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
    storageKey: (() -> javax.crypto.SecretKey)? = null,
    private val sourceFactory: (Credentials) -> RailSource = { RailApi(it) }
) : AndroidViewModel(app) {
    var state by mutableStateOf(ViewerState()); private set
    private val vault = CredentialVault(app, storageKey)
    private var saved: Credentials? = null
    private val prefs = app.getSharedPreferences("preferences", 0)
    var theme by mutableStateOf(prefs.getString("theme", "System") ?: "System"); private set
    private var source: RailSource? = null
    private var job: Job? = null
    private var resultsJob: Job? = null
    private var account = "demo"
    var editor by mutableStateOf<EditForm?>(null); private set
    private val lookups = mutableMapOf<String, List<RailItem>>()
    private val deniedLookups = mutableSetOf<String>()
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
    private val deviceCache = DeviceCache(app, storageKey)
    private fun Route.cacheKey() = "${screen.name}-$project-$id-$suite-${if (screen == Screen.CASE) item?.id ?: 0 else 0}"
    private fun Route.caseKey() = "cases-$project-$suite"
    private fun restore(snapshot: ViewerState) = snapshot.copy(catalog = state.catalog, favourites = state.favourites,
        loading = false, interrupted = false, resultsLoading = false, error = null, notice = null)
    /** A list that was still loading, or had failed, is loaded again when Back returns to it. */
    private fun leaveScreen() {
        job?.cancel()
        resultsJob?.cancel()
        snapshots[state.route.cacheKey()] = state.copy(loading = false, interrupted = state.loading || state.error != null)
    }
    private suspend fun persist(scope: String, json: JSONObject) {
        if (state.demo) { state = state.copy(cacheNotice = "Kept for this demo session"); return }
        val owner = account
        try { withContext(Dispatchers.IO) { deviceCache.write(owner, scope, json) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { state = state.copy(cacheNotice = "Device storage unavailable; this list is kept for this session.") }
    }
    val canGoBack get() = history.isNotEmpty()
    /** TestRail rejects new results once a run is closed. */
    val runClosed get() = history.lastOrNull { it.screen == Screen.TESTS }?.item?.json?.optBoolean("is_completed") == true

    init {
        job = viewModelScope.launch {
            state = state.copy(loading = true)
            try {
                saved = withContext(Dispatchers.IO) { vault.read() }
                state = state.copy(loading = false, savedSite = savedSite())
                reconnect()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { state = state.copy(loading = false, error = "Your saved connection could not be unlocked. Please sign in again.") }
        }
    }

    fun chooseTheme(value: String) { theme = value; prefs.edit { putString("theme", value) } }

    private fun savedSite() = saved?.site?.removePrefix("https://")
    private fun accountOf(credentials: Credentials) = MessageDigest.getInstance("SHA-256")
        .digest("${credentials.site}|${credentials.email}".toByteArray()).joinToString("") { "%02x".format(it) }

    fun reconnect() { saved?.let { connect(it.site, it.email, it.key, remember = false) } }

    fun forgetSaved() {
        vault.clear()
        saved?.let { deviceCache.close(accountOf(it)) }
        saved = null
        state = state.copy(savedSite = null, error = null, connectionDetails = null)
    }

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
                if (remember) {
                    withContext(Dispatchers.IO) { vault.save(credentials) }
                    // Only one connection is kept, so data cached for a replaced one would never be removed.
                    saved?.let(::accountOf)?.takeIf { it != accountOf(credentials) }?.let(deviceCache::close)
                    saved = credentials
                }
                source = api
                account = accountOf(credentials)
                deviceCache.open(account)
                clearSession()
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

    private fun clearSession() {
        history.clear()
        snapshots.clear()
        caseCache.clear()
        lookups.clear()
        deniedLookups.clear()
        casePreferences = emptyMap()
    }

    fun demo() {
        job?.cancel()
        resultsJob?.cancel()
        source = DemoSource()
        account = "demo"
        clearSession()
        state = ViewerState(connected = true, demo = true, site = "Demo workspace", favourites = favourites())
        load()
    }

    /** Leaving the demo keeps a saved connection; disconnecting a workspace removes it with its cached data. */
    fun disconnect() {
        job?.cancel()
        resultsJob?.cancel()
        if (!state.demo) {
            vault.clear()
            saved = null
            deviceCache.close(account)
        }
        source = null
        clearSession()
        editor = null
        state = ViewerState(savedSite = savedSite())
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
        leaveScreen()
        history.add(state.route)
        state = snapshots[route.cacheKey()]?.let(::restore)?.copy(route = route)
            ?: state.copy(route = route, items = emptyList(), detail = null, nextOffset = null, error = null,
                casesComplete = false, caseSections = emptyList(), sections = emptyMap(), sectionWarning = null,
                cacheNotice = null, notice = null, results = emptyList(), resultsNextOffset = null, resultsLoading = false, resultsError = null)
        load()
    }
    fun back() {
        if (history.isEmpty()) return
        leaveScreen()
        val route = history.removeAt(history.lastIndex)
        val saved = snapshots[route.cacheKey()]
        if (saved != null) { state = restore(saved).copy(route = saved.route); if (saved.interrupted) load() }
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
                if (route.screen == Screen.CASE) ensureCatalog(api, route.project)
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
                        ensureCatalog(api, route.project)
                    }
                    Screen.RUNS -> {
                        // Keyed rows: a run created while loading shifts the last run of one page onto the next.
                        val rows = linkedMapOf<String, RailItem>()
                        fun add(items: List<RailItem>) { items.forEach { rows[it.rowKey] = it }; state = state.copy(items = rows.values.toList()) }
                        allPages(api, "get_runs/${route.project}", "runs") { page -> add(page.items) }
                        allPages(api, "get_plans/${route.project}", "plans") { page -> add(page.items.map { it.asKind("plan") }) }
                        state = state.copy(nextOffset = null, loading = false)
                    }
                    Screen.TESTS -> {
                        val key = testsKey(route)
                        // This session's list comes first: it includes edits that may still be on their way to the device copy.
                        val memory = if (more || force) null else snapshots[route.cacheKey()]?.takeIf { !it.interrupted && it.items.isNotEmpty() }
                        val disk = if (!more && !force && memory == null && !state.demo) withContext(Dispatchers.IO) { deviceCache.read(account, key) } else null
                        val cachedRun = memory?.route?.item?.json ?: disk?.optJSONObject("run")
                        val cachedItems = memory?.items ?: disk?.optJSONArray("items")?.items() ?: state.items
                        val cachedNext = if (disk != null) disk.optInt("next").takeIf { it > 0 } else (memory ?: state).nextOffset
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
                            snapshots.remove(route.cacheKey())
                            state = state.copy(route = route.copy(item = RailItem(freshRun)), items = rows, nextOffset = page.nextOffset, loading = false, cacheNotice = "Saved on device")
                            persist(key, testsJson(freshRun, rows, page.nextOffset))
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
                    Screen.PROJECTS, Screen.SUITES -> {
                        val page = if (route.screen == Screen.SUITES) api.page("get_suites/${route.project}", "suites", offset)
                            else api.page("get_projects", "projects", offset)
                        val items = if (more) (state.items + page.items).distinctBy { it.id } else page.items
                        state = state.copy(loading = false, items = items, nextOffset = page.nextOffset)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { state = state.copy(loading = false, error = friendly(e), cacheNotice = if (state.items.isNotEmpty()) "Showing saved data · Update incomplete" else state.cacheNotice) }
        }
    }

    /** Names are optional. An answer or a refusal is kept for the session; a failed request is tried again on the next screen. */
    private suspend fun ensureCatalog(api: RailSource, project: Int) {
        suspend fun optional(endpoint: String): List<RailItem> = lookups[endpoint] ?: try {
            val rows = mutableListOf<RailItem>()
            allPages(api, endpoint, endpoint.substringBefore('/').removePrefix("get_")) { rows += it.items }
            rows.also { lookups[endpoint] = it }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (e is RailApiException && e.status in 400..499 && e.status != 429) { deniedLookups += endpoint; lookups[endpoint] = emptyList() }
            emptyList()
        }
        val types = optional("get_case_types").associate { it.id to it.title }
        val priorities = optional("get_priorities").associate { it.id to it.title }
        // Only administrators may list every user; everyone else has to ask for one project.
        val everyone = optional("get_users")
        val users = (if ("get_users" in deniedLookups) optional("get_users/$project") else everyone).associate { it.id to it.title }
        val fields = optional("get_case_fields").map { it.json }
        val results = optional("get_result_fields").map { it.json }
        state = state.copy(catalog = FieldCatalog(types, priorities, users, fields, results))
    }

    fun beginEdit(kind: EditKind) {
        if (editor != null || state.loading) return
        val api = source ?: return
        val route = state.route
        job?.cancel()
        job = viewModelScope.launch {
            state = state.copy(loading = true, error = null, notice = null)
            try {
                ensureCatalog(api, route.project)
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
                val writes = updateCachedEdit(form, updated)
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
                // Storage comes last: it suspends, and the screen may change meanwhile.
                writes.forEach { (key, json) -> persist(key, json) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val notSent = e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException || e is javax.net.ssl.SSLHandshakeException
                // A server or gateway error can arrive after the change was stored.
                val uncertain = if (e is RailApiException) e.status >= 500 else !notSent
                editor = form.copy(uncertain = uncertain, error = when {
                    uncertain -> "The save could not be confirmed. Close this form and refresh TestRail before trying again to avoid a duplicate. You can still copy your text."
                    notSent -> "${friendly(e)} Nothing was sent, and your changes are still here."
                    (e as? RailApiException)?.status == 400 -> "TestRail rejected these values. Check required fields, status and field formats."
                    else -> friendly(e)
                })
            }
        }
    }

    /** Applies a saved edit to every open list and returns the device-cache entries that changed with it. */
    private fun updateCachedEdit(form: EditForm, updated: JSONObject): List<Pair<String, JSONObject>> {
        val writes = mutableListOf<Pair<String, JSONObject>>()
        val run = history.lastOrNull { it.screen == Screen.TESTS }?.id
        val plan = history.lastOrNull { it.screen == Screen.PLAN }?.id
        val from = state.route.item?.status ?: 0
        val to = if (form.kind == EditKind.RESULT && !updated.isNull("status_id")) updated.optInt("status_id") else from
        fun recounted(old: JSONObject) = if (form.kind == EditKind.RESULT) movedStatusCount(old, from, to, state.statusNames) else old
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
                form.kind == EditKind.RESULT && saved.route.screen in listOf(Screen.RUNS, Screen.PLAN) && old.id == (if (old.isPlan) plan else run) -> RailItem(recounted(old.json))
                else -> old
            } }
            val route = if (form.kind == EditKind.RUN && saved.route.screen == Screen.TESTS && saved.route.id == form.id)
                saved.route.copy(title = updated.text("name"), item = RailItem(updated))
                else if (saved.route.screen == Screen.TESTS && saved.route.id == run && saved.route.item != null) saved.route.copy(item = RailItem(recounted(saved.route.item.json)))
                else saved.route
            val detailRoute = if (form.kind == EditKind.RESULT && route.screen == Screen.CASE && route.item?.id == form.id && !updated.isNull("status_id"))
                route.copy(item = RailItem(JSONObject(route.item.json.toString()).put("status_id", updated.optInt("status_id")))) else route
            val detail = if (saved.route.screen == Screen.PLAN && saved.route.id == plan) saved.detail?.let(::recounted) else saved.detail
            snapshots[key] = saved.copy(items = rows, route = detailRoute, detail = detail)
            // Reopening a run reads the device copy first, which would otherwise bring the old title or status back.
            if (!state.demo && saved.route.screen == Screen.TESTS && rows.zip(saved.items).any { (new, old) -> new !== old })
                writes += testsKey(saved.route) to testsJson(detailRoute.item?.json, rows, saved.nextOffset)
        }
        if (form.kind == EditKind.CASE) caseCache.keys.toList().forEach { key ->
            val saved = caseCache.getValue(key)
            if (saved.items.any { it.id == form.id }) {
                val changed = saved.copy(items = saved.items.map { if (it.id == form.id) merged(it) else it })
                caseCache[key] = changed
                writes += key to changed.json()
            }
        }
        return writes
    }
    private fun testsKey(route: Route) = "tests-${route.project}-${route.id}"
    private fun testsJson(run: JSONObject?, rows: List<RailItem>, next: Int?) =
        JSONObject().put("run", run).put("items", org.json.JSONArray(rows.map { it.json })).put("next", next)

    private fun friendly(error: Exception): String = when (error) {
        is java.net.UnknownHostException -> "This site could not be reached. Check the address and your connection."
        is java.io.InterruptedIOException -> "The request timed out. Please try again."
        is javax.net.ssl.SSLException -> "A secure connection could not be established. Check your network and device clock."
        is java.io.IOException -> "Connection interrupted. Check your internet connection and try again."
        is IllegalArgumentException, is IllegalStateException -> error.message ?: "Unable to load this page."
        else -> "Unable to load this page. Check API access or try again."
    }
}
