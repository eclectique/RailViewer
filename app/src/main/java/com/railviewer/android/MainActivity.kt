package com.railviewer.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RailViewer() }
    }
}

private val Blue = Color(0xFF346B8C)
private val Light = lightColorScheme(primary = Blue, onPrimary = Color.White,
    primaryContainer = Color(0xFFE2EFFB), onPrimaryContainer = Color(0xFF203B50),
    secondaryContainer = Color(0xFFE2EFFB), onSecondaryContainer = Color(0xFF0066CC),
    secondary = Color(0xFF2C5460), background = Color(0xFFE9F1F7), surface = Color.White,
    surfaceVariant = Color(0xFFF4F9FD), onBackground = Color(0xFF202020), onSurface = Color(0xFF202020),
    onSurfaceVariant = Color(0xFF506275), outline = Color(0xFF8AA7BE), outlineVariant = Color(0xFFB0C9DF))
private val Dark = darkColorScheme(primary = Color(0xFF7CC4FF), onPrimary = Color(0xFF172B3A),
    primaryContainer = Color(0xFF293846), onPrimaryContainer = Color(0xFFE6EDF4),
    secondaryContainer = Color(0xFF394D60), onSecondaryContainer = Color(0xFFB9DEFF),
    background = Color(0xFF1B1B1B), surface = Color(0xFF262626), surfaceVariant = Color(0xFF333333),
    onBackground = Color(0xFFF2F2F2), onSurface = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFFBFC8D0),
    outline = Color(0xFF767676), outlineVariant = Color(0xFF505050))
internal val Midnight = Dark.copy(background = Color(0xFF15202B), surface = Color(0xFF192734),
    primary = Color(0xFF71C9F8), onPrimary = Color(0xFF102B3A),
    surfaceVariant = Color(0xFF22303C), surfaceContainerLowest = Color(0xFF15202B),
    surfaceContainerLow = Color(0xFF192734), surfaceContainer = Color(0xFF1C2B38),
    surfaceContainerHigh = Color(0xFF22303C), surfaceContainerHighest = Color(0xFF2B3C4B),
    primaryContainer = Color(0xFF20394C), secondaryContainer = Color(0xFF20394C),
    onSecondaryContainer = Color(0xFF71C9F8),
    onBackground = Color(0xFFF2F5F7), onSurface = Color(0xFFF2F5F7), onSurfaceVariant = Color(0xFFB4C2CE),
    outline = Color(0xFF718594), outlineVariant = Color(0xFF38444D))
internal val CompactTypography = Typography(
    bodyLarge = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    bodyMedium = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    titleMedium = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
)

@Composable
private fun cardBorder(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun currentViewerModel(): ViewerModel {
    val app = LocalContext.current.applicationContext as android.app.Application
    return viewModel(factory = remember(app) { androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(app) })
}

internal val LocalStatusColors = staticCompositionLocalOf<Map<Int, Int>> { emptyMap() }

@Composable
private fun currentUpdateModel(): UpdateModel {
    val app = LocalContext.current.applicationContext as android.app.Application
    return viewModel(factory = remember(app) { androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(app) })
}

@Composable
internal fun RailViewer(model: ViewerModel = currentViewerModel(), updates: UpdateModel = currentUpdateModel()) {
    val dark = when (model.theme) { "Dark", "Midnight" -> true; "Light" -> false; else -> isSystemInDarkTheme() }
    val view = LocalView.current
    val connected = model.state.connected
    LifecycleStartEffect(updates) { updates.checkIfDue(); onStopOrDispose { } }
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window
        if (window != null) WindowCompat.getInsetsController(window, view).apply {
            // The workspace toolbar is dark in every theme; only the sign-in screen is light behind the status bar.
            isAppearanceLightStatusBars = !dark && !connected
            isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme = if (model.theme == "Midnight") Midnight else if (dark) Dark else Light,
        typography = CompactTypography, shapes = Shapes(extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(2.dp), medium = RoundedCornerShape(2.dp), large = RoundedCornerShape(2.dp), extraLarge = RoundedCornerShape(2.dp))) {
        CompositionLocalProvider(LocalStatusColors provides model.state.statusColors, LocalMinimumInteractiveComponentSize provides 40.dp) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                if (model.state.connected) Workspace(model, updates) else ConnectionScreen(model, updates)
            }
            EditorScreen(model)
        }
    }
}

@Composable
private fun BrandMark(size: Int = 56) {
    Box(Modifier.size(size.dp).background(Brush.linearGradient(listOf(Blue, Color(0xFF7387F7))), RoundedCornerShape((size / 3).dp)), contentAlignment = Alignment.Center) {
        Icon(Icons.AutoMirrored.Rounded.FactCheck, null, Modifier.size((size * .57f).dp), tint = Color.White)
    }
}

@Composable
private fun ConnectionScreen(model: ViewerModel, updates: UpdateModel) {
    var site by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    // The API key is deliberately excluded from saved instance state.
    var key by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    val state = model.state
    val context = LocalContext.current
    var detailsCopied by remember(state.connectionDetails) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(16.dp))
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BrandMark(40)
                Column { Text("Rail Viewer", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Projects, runs and test details", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Spacer(Modifier.height(16.dp))
            if (updates.announced) { UpdateCard(updates, canPostpone = true); Spacer(Modifier.height(10.dp)) }
            state.savedSite?.let { SavedConnection(it, state.loading, model::reconnect, model::forgetSaved) }
            Surface(shape = RoundedCornerShape(2.dp), color = MaterialTheme.colorScheme.surface, border = cardBorder()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Connect to TestRail", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    RailTextField(site, { site = it }, Modifier.fillMaxWidth(), enabled = !state.loading,
                        label = { Text("Workspace URL") }, fieldName = "Workspace URL", placeholder = { Text("company.testrail.com") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), shape = RoundedCornerShape(2.dp))
                    RailTextField(email, { email = it }, Modifier.fillMaxWidth(), enabled = !state.loading,
                        label = { Text("Email address") }, fieldName = "Email address", singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false), shape = RoundedCornerShape(2.dp))
                    RailTextField(key, { key = it }, Modifier.fillMaxWidth(), enabled = !state.loading,
                        label = { Text("API key") }, fieldName = "API key", singleLine = true, visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), shape = RoundedCornerShape(2.dp),
                        trailingIcon = { IconButton(onClick = { showKey = !showKey }) { Icon(if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showKey) "Hide API key" else "Show API key") } })
                    Text("Find your key in TestRail → My Settings → API Keys.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    state.error?.let { ErrorCard(it) }
                    state.connectionDetails?.let { details ->
                        TextButton(onClick = {
                            (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                .setPrimaryClip(android.content.ClipData.newPlainText("Rail Viewer connection details", details))
                            detailsCopied = true
                        }) { Text(if (detailsCopied) "Details copied — no credentials included" else "Copy connection details") }
                    }
                    CompactButton(onClick = { model.connect(site, email, key) }, enabled = !state.loading && site.isNotBlank() && email.isNotBlank() && key.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp), shape = RoundedCornerShape(2.dp)) {
                        if (state.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else { Text("Connect workspace"); Spacer(Modifier.width(10.dp)); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp)) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            CompactOutlinedButton(onClick = model::demo, enabled = !state.loading, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp), shape = RoundedCornerShape(2.dp)) {
                Icon(Icons.Rounded.Explore, null, Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)); Text("Explore demo")
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("API key encrypted on this device", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Text("Rail Viewer ${BuildConfig.VERSION_NAME} is an independent TestRail client.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            // Reachable without a connection, in case an update is what makes connecting work again.
            if (!updates.announced) { if (updates.available == null) CheckForUpdates(updates) else UpdateCard(updates, canPostpone = false) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SavedConnection(site: String, loading: Boolean, reconnect: () -> Unit, forget: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(2.dp), color = MaterialTheme.colorScheme.surface, border = cardBorder()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Saved workspace", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(site, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactButton(onClick = reconnect, enabled = !loading) { Text(if (loading) "Connecting…" else "Reconnect") }
                TextButton(onClick = { confirm = true }, enabled = !loading) { Text("Remove") }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Remove saved workspace?") },
        text = { Text("Your saved API key and cached cases will be removed from this device.") },
        confirmButton = { TextButton(onClick = { confirm = false; forget() }) { Text("Remove workspace") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Workspace(model: ViewerModel, updates: UpdateModel) {
    val state = model.state
    val screenState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var settings by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var savedOnly by rememberSaveable { mutableStateOf(false) }
    BackHandler(model.canGoBack) { model.back() }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        TopAppBar(title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!model.canGoBack) BrandMark(28)
                Column {
                    Text(if (model.canGoBack) state.route.title else "Rail Viewer", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(if (state.demo) "DEMO · Sample data" else state.site, style = MaterialTheme.typography.labelSmall, color = Color(0xFFCEDBE3), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }, navigationIcon = { if (model.canGoBack) IconButton(onClick = model::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = {
                IconButton(onClick = { model.load(force = true) }, enabled = !state.loading) { Icon(Icons.Rounded.Refresh, "Refresh") }
                IconButton(onClick = { settings = true }) { Icon(Icons.Rounded.Tune, "Settings") }
            }, expandedHeight = 48.dp, colors = TopAppBarDefaults.topAppBarColors(containerColor = if (MaterialTheme.colorScheme.background.luminance() > .3f) Color(0xFF2C5460) else MaterialTheme.colorScheme.surface, titleContentColor = Color.White, navigationIconContentColor = Color.White, actionIconContentColor = Color.White))
    }, bottomBar = {
        if (state.route.screen == Screen.PROJECTS) Surface(color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(false to "Projects", true to "Saved").forEach { (saved, label) ->
                    TextButton(onClick = { savedOnly = saved }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(2.dp), colors = ButtonDefaults.textButtonColors(
                            containerColor = if (savedOnly == saved) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            contentColor = if (savedOnly == saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)) {
                        Icon(if (saved) Icons.Rounded.Star else Icons.Rounded.GridView, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp)); Text(label)
                    }
                }
            }
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            screenState.SaveableStateProvider("${state.route.screen}-${state.route.project}-${state.route.id}-${state.route.suite}-${if (state.route.screen == Screen.CASE) state.route.item?.id ?: 0 else 0}") {
            // Kept per screen, so refreshing, loading more and coming back leave the view as it was.
            var search by rememberSaveable { mutableStateOf("") }
            var filter by rememberSaveable { mutableStateOf<Int?>(null) }
            var sort by rememberSaveable { mutableStateOf("ID") }
            var sortMenu by remember { mutableStateOf(false) }
            if (state.route.screen == Screen.CASES) CaseBrowser(model) else if (state.route.screen in listOf(Screen.RUNS, Screen.PLAN)) RunBrowser(model) else LazyColumn(Modifier.widthIn(max = 840.dp).fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                state.cacheNotice?.let { item { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                state.notice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall) } }
                if (state.route.screen == Screen.TESTS) item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IdBadge("R${state.route.id}")
                        if (state.route.item?.json?.optBoolean("is_completed") == false) CompactOutlinedButton(onClick = { model.beginEdit(EditKind.RUN) }, enabled = !state.loading) { Text("Edit run") }
                        else if (state.route.item?.json?.optBoolean("is_completed") == true) Text("Closed", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (state.route.screen == Screen.PROJECTS && updates.announced) item(key = "update") { UpdateCard(updates, canPostpone = true) }
                if (state.route.screen == Screen.PROJECTS) item {
                    Text(if (savedOnly) "Saved projects" else "Your projects", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                if (state.route.screen == Screen.PROJECT) {
                    item { ProjectOverview(state.route, model::projectTab) }
                } else if (state.route.screen == Screen.CASE) {
                    state.detail?.let { detail ->
                        item(key = "case-detail") { CaseDetail(state, detail, { model.beginEdit(EditKind.CASE) }) }
                        item(key = "results-header") {
                            HorizontalDivider(Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Results & Comments", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                if (state.route.item != null && !model.runClosed) CompactButton(onClick = { model.beginEdit(EditKind.RESULT) }, enabled = !state.loading) { Text("Add result") }
                            }
                            if (state.route.item == null) Text("Open this case from a test run to see its results and comments.", style = MaterialTheme.typography.bodySmall)
                            else if (model.runClosed) Text("This run is closed, so new results cannot be added.", style = MaterialTheme.typography.bodySmall)
                        }
                        items(state.results, key = { "result-${it.id}" }) { ResultCard(it, state.statuses) }
                        if (state.resultsLoading) item(key = "results-loading") {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Loading results and comments...", style = MaterialTheme.typography.labelSmall)
                        }
                        state.resultsError?.let { error -> item(key = "results-error") {
                            ErrorCard(error) { model.loadResults(more = state.resultsRetryMore) }
                        } }
                        if (state.resultsNextOffset != null && state.resultsError == null) item(key = "results-more") {
                            CompactOutlinedButton(onClick = { model.loadResults(more = true) }, enabled = !state.resultsLoading, modifier = Modifier.fillMaxWidth()) { Text("Load more results") }
                        }
                        if (state.route.item != null && state.results.isEmpty() && !state.resultsLoading && state.resultsError == null) item {
                            Text("No results or comments yet.", Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    if (state.route.screen == Screen.TESTS) state.route.item?.let { run -> item { RunSummary(run, state) } }
                    item {
                        RailTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, fieldName = "Search loaded items",
                            placeholder = { Text(if (state.route.screen == Screen.PROJECTS) "Search projects" else "Search loaded items") },
                            leadingIcon = { Icon(Icons.Rounded.Search, null) }, trailingIcon = { if (search.isNotEmpty()) IconButton(onClick = { search = "" }) { Icon(Icons.Rounded.Close, "Clear search") } },
                            textStyle = MaterialTheme.typography.bodyMedium,
                            shape = RoundedCornerShape(2.dp), colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
                    }
                    if (state.route.screen == Screen.TESTS) item {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(filter == null, { filter = null }, label = { Text("All") })
                            state.items.map { it.status }.distinct().sorted().forEach { id ->
                                FilterChip(filter == id, { filter = if (filter == id) null else id }, label = { Text(state.statuses[id] ?: "Status $id") })
                            }
                        }
                    }
                    val visible = state.items.filter {
                        (search.isBlank() || it.title.contains(search, true) || it.id.toString().contains(search) || it.json.text("comment").contains(search, true)) &&
                            (filter == null || it.status == filter) &&
                            (state.route.screen != Screen.PROJECTS || !savedOnly || it.id.toString() in state.favourites)
                    }
                    .let { rows -> when (sort) {
                        "Newest" -> rows.sortedWith(compareByDescending<RailItem> { it.json.optLong("created_on") }.thenByDescending { it.id })
                        "Oldest" -> rows.sortedWith(compareBy<RailItem> { it.json.optLong("created_on") }.thenBy { it.id })
                        "Title" -> rows.sortedBy { it.title.lowercase() }
                        "Priority" -> rows.sortedByDescending { it.json.optInt("priority_id") }
                        "Status" -> rows.sortedBy { it.status }
                        "Section" -> rows.sortedBy { state.sections[it.json.optInt("section_id")].orEmpty() }
                        else -> rows.sortedBy { it.id }
                    } }
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            val noun = if (state.route.screen == Screen.PROJECTS) "project" else "item"
                            Text("${visible.size} $noun${if (visible.size == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box {
                                TextButton(onClick = { sortMenu = true }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("Sort: $sort ▾", style = MaterialTheme.typography.labelSmall) }
                                DropdownMenu(sortMenu, { sortMenu = false }) {
                                    listOf("ID", "Title", "Priority", "Status").plus(if (state.sections.isNotEmpty()) listOf("Section") else emptyList()).forEach { value ->
                                        DropdownMenuItem(text = { Text(value) }, onClick = { sort = value; sortMenu = false })
                                    }
                                }
                            }
                        }
                    }
                    items(visible, key = { it.id }) { item ->
                        if (sort == "Section") state.sections[item.json.optInt("section_id")]?.let { Text(it, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
                        ItemCard(item, state, onClick = { model.open(item) }, onSave = { model.toggleFavourite(item.id) })
                    }
                    if (visible.isEmpty() && !state.loading && state.error == null) item {
                        EmptyState(if (savedOnly && state.route.screen == Screen.PROJECTS) "Keep your favourites here" else "Nothing here yet",
                            if (savedOnly && state.route.screen == Screen.PROJECTS) "Tap the star on a project to save it." else if (search.isNotBlank() || filter != null) "Try another search or filter. Search covers loaded items." else "There are no items to show in this view.")
                    }
                    if (state.nextOffset != null) item {
                        CompactOutlinedButton(onClick = { model.load(more = true) }, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) { Text("Load more") }
                    }
                }
                if (state.loading) item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp) } }
                state.error?.let { error -> item { ErrorCard(error) { model.load() } } }
            }
            }
        }
    }
    if (settings) ModalBottomSheet(onDismissRequest = { settings = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(onClick = { settings = false }) { Text("Done") }
            }
            Text("Appearance", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("System", "Light", "Dark", "Midnight").forEach { value -> FilterChip(model.theme == value, { model.chooseTheme(value) }, label = { Text(value) }) }
            }
            Text(if (state.demo) "You’re exploring sample data. Connect your workspace to see your projects." else "Connected to ${state.site}. Changes are sent when you tap Save or Add result.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            CompactOutlinedButton(onClick = { settings = false; if (state.demo) model.disconnect() else confirmDisconnect = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Rounded.Logout, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (state.demo) "Connect my workspace" else "Disconnect workspace")
            }
            Text("Cases are saved on this device and checked for new or changed cases when opened. Refresh reloads the full list, including removals and moves between suites.", style = MaterialTheme.typography.bodySmall)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            UpdateSettings(updates)
            Text("Rail Viewer ${BuildConfig.VERSION_NAME} · Independent TestRail client", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (confirmDisconnect) AlertDialog(onDismissRequest = { confirmDisconnect = false }, title = { Text("Disconnect workspace?") },
        text = { Text("Your saved API key and cached cases will be removed from this device. You can reconnect at any time.") },
        confirmButton = { TextButton(onClick = { confirmDisconnect = false; model.disconnect() }) { Text("Disconnect") } },
        dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } })
}

@Composable
private fun ProjectOverview(route: Route, onSelect: (Screen) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = RoundedCornerShape(2.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(route.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                route.item?.json?.text("announcement")?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(4.dp)); RichText(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                Text("PROJECT P${route.id}", style = MaterialTheme.typography.labelSmall)
            }
        }
        Text("Explore this project", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        NavigationCard("Test Cases", "Folders, steps and test coverage", Icons.AutoMirrored.Rounded.ListAlt, { onSelect(Screen.CASES) })
        NavigationCard("Test Runs and Releases", "Open and completed runs, with release plan folders", Icons.Rounded.PlayCircle, { onSelect(Screen.RUNS) })
    }
}

@Composable
private fun NavigationCard(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Card(onClick = onClick, border = cardBorder(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Spacer(Modifier.height(2.dp)); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ItemCard(item: RailItem, state: ViewerState, onClick: () -> Unit, onSave: () -> Unit) {
    val screen = state.route.screen
    val isProject = screen == Screen.PROJECTS
    Card(onClick = onClick, border = cardBorder(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (screen in listOf(Screen.RUNS, Screen.PLAN)) Icon(
                    if (item.isPlan) Icons.Rounded.Folder else Icons.Rounded.PlayCircle,
                    if (item.isPlan) "Release plan folder" else "Test run", Modifier.size(20.dp), tint = Color(0xFF76328F))
                if (isProject) Box(Modifier.size(30.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
                    Text(item.title.take(1).uppercase(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text(item.title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${when (screen) { Screen.PROJECTS -> "Project P"; Screen.CASES -> "Case C"; Screen.TESTS -> "Test T"; Screen.RUNS, Screen.PLAN -> if (item.isPlan) "Plan P" else "Run R"; else -> "ID " }}${item.id}", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (screen == Screen.TESTS) StatusBadge(item.status, state.statuses)
                        item.json.text("config").takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                    }
                }
                if (isProject) IconButton(onClick = onSave) {
                    val saved = item.id.toString() in state.favourites
                    Icon(if (saved) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (saved) "Unsave ${item.title}" else "Save ${item.title}", tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                } else Icon(Icons.Rounded.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val description = item.json.text(if (isProject) "announcement" else "description")
            if (description.isNotBlank()) RichText(description, maxLines = 2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (screen in listOf(Screen.RUNS, Screen.PLAN)) RunProgress(item, state)
        }
    }
}

@Composable
private fun RunProgress(item: RailItem, state: ViewerState) {
    val json = item.json
    val total = json.keys().asSequence().filter { it.endsWith("_count") }.sumOf { json.optInt(it) }
    val passed = json.optInt("passed_count")
    val failed = json.optInt("failed_count")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StatusBar(item, state)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$passed passed · $failed failed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (json.optBoolean("is_completed")) "Closed" else "$total tests", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun RunSummary(item: RailItem, state: ViewerState) {
    val json = item.json
    // The same segments as the bars in the run list, so statuses and colours always agree.
    val segments = statusSegments(item, state)
    val total = segments.sumOf { it.count }
    val passed = json.optInt("passed_count")
    Surface(color = MaterialTheme.colorScheme.surface, border = cardBorder(), shape = RoundedCornerShape(2.dp)) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.foundation.Canvas(Modifier.size(64.dp)) {
                    var angle = -90f
                    if (total == 0) drawCircle(Color(0xFFCCCCCC))
                    segments.forEach { segment ->
                        val sweep = segment.count * 360f / total
                        drawArc(Color(0xFF000000L or (segment.rgb.toLong() and 0xFFFFFF)), angle, sweep, useCenter = true)
                        angle += sweep
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("${roundedPercent(passed.toLong(), total.toLong())}% passed", fontSize = 20.sp)
                    Text("${json.optInt("untested_count")} / $total untested", style = MaterialTheme.typography.bodySmall)
                    Text("$passed passed · ${json.optInt("failed_count")} failed", style = MaterialTheme.typography.labelSmall)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                segments.forEach { Text("${it.count} ${it.label}", style = MaterialTheme.typography.labelSmall) }
            }
            json.text("description").takeIf { it.isNotBlank() }?.let { RichText(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun StatusBadge(id: Int, statuses: Map<Int, String>) {
    val color = Color(0xFF000000L or ((LocalStatusColors.current[id] ?: defaultStatusColors[id] ?: 0x7062A7).toLong() and 0xFFFFFF))
    Surface(color = color, shape = RoundedCornerShape(2.dp)) {
        Text(statuses[id] ?: "Status $id", modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = MaterialTheme.typography.labelSmall.copy(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)),
            color = if (color.luminance() > .179f) Color.Black else Color.White)
    }
}

@Composable
internal fun CaseDetail(state: ViewerState, detail: JSONObject, onEdit: () -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.route.title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            IdBadge(if (state.route.item != null) "T${state.route.item.id}" else "C${state.route.id}")
            state.route.item?.let { StatusBadge(it.status, state.statuses) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactOutlinedButton(onClick = onEdit) { Text("Edit case") }
        }
        CaseMetadata(state, detail)
        listOf("custom_preconds" to "Preconditions", "custom_steps" to "Steps", "custom_expected" to "Expected result").forEach { (key, title) ->
            detail.text(key).takeIf { it.isNotBlank() }?.let { FieldCard(title, it) }
        }
        detail.optJSONArray("custom_steps_separated")?.let { steps ->
            for (i in 0 until steps.length()) {
                val step = steps.optJSONObject(i) ?: continue
                Surface(shape = RoundedCornerShape(2.dp), color = MaterialTheme.colorScheme.surface, border = cardBorder()) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("STEP ${i + 1}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        if (step.text("content").isNotBlank()) RichText(step.text("content"))
                        if (step.text("expected").isNotBlank()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text("Expected result", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            RichText(step.text("expected"))
                        }
                        if (step.has("shared_step_id")) Text("Shared step reference: ${step.optInt("shared_step_id")}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        val known = setOf("custom_preconds", "custom_steps", "custom_expected", "custom_steps_separated")
        state.catalog.caseFields(state.route.project).filter { it.type in listOf(3, 13) && it.key !in known }.forEach { field ->
            detail.text(field.key).takeIf { it.isNotBlank() }?.let { FieldCard(field.label, it) }
        }
    }
}

@Composable
private fun FieldCard(title: String, content: String) {
    Surface(shape = RoundedCornerShape(2.dp), color = MaterialTheme.colorScheme.surface, border = cardBorder()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            RichText(content)
        }
    }
}

@Composable
internal fun ResultCard(item: RailItem, statuses: Map<Int, String>) {
    Surface(shape = RoundedCornerShape(2.dp), color = MaterialTheme.colorScheme.surface, border = cardBorder()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val date = item.json.optLong("created_on")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Comments and reassignments have no status of their own.
                if (item.status > 0) StatusBadge(item.status, statuses) else Text("Comment", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                if (date > 0) Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(date * 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item.json.text("comment").takeIf { it.isNotBlank() }?.let { RichText(it) }
            listOf("version" to "Version", "elapsed" to "Elapsed", "defects" to "Defects").forEach { (key, title) ->
                item.json.text(key).takeIf { it.isNotBlank() }?.let { RichText("$title: $it", style = MaterialTheme.typography.bodySmall) }
            }
            item.json.optJSONArray("custom_step_results")?.let { steps ->
                for (i in 0 until steps.length()) {
                    val step = steps.optJSONObject(i) ?: continue
                    HorizontalDivider()
                    Text("Step ${i + 1}", fontWeight = FontWeight.SemiBold)
                    step.optInt("status_id").takeIf { it > 0 }?.let { StatusBadge(it, statuses) }
                    listOf("content" to "Step", "expected" to "Expected", "actual" to "Actual").forEach { (key, label) ->
                        step.text(key).takeIf { it.isNotBlank() }?.let { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); RichText(it) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String, retry: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(2.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(message, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            if (retry != null) TextButton(onClick = retry) { Text("Try again", color = MaterialTheme.colorScheme.onErrorContainer) }
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.Search, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
