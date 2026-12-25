package io.github.kalasyan.recompa.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.sources.LibraryFilters
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.NewPorts
import io.github.kalasyan.recompa.core.catalog.Genres
import io.github.kalasyan.recompa.core.catalog.PortSearch
import io.github.kalasyan.recompa.core.install.PortStatus
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.Night
import io.github.kalasyan.recompa.ui.theme.LocalAppStyle
import io.github.kalasyan.recompa.data.AppStyle
import kotlinx.coroutines.launch

private val TopBarHeight = 56.dp
private const val FocusScale = 1.12f

internal enum class Filter(val label: Int) {
    ALL(R.string.filter_all),
    NEW(R.string.filter_new),
    COMPATIBLE(R.string.filter_compatible),
    INSTALLED(R.string.filter_installed),
    FAVORITES(R.string.filter_favorites),
    DUAL_SCREEN(R.string.filter_dual_screen),
    /** Versions whose author says they run well on Mali GPUs (MediaTek, Tensor...). */
    MALI(R.string.filter_mali),
    /** "You have it": ports whose game the player surely has in an account or source (see SourceMatches). */
    HAVE(R.string.filter_have),
    /** "Ready to play": the port installed and its files downloaded or prepared. */
    READY(R.string.filter_ready),
}

@Composable
fun CatalogScreen(
    state: CatalogState,
    onRetry: () -> Unit,
    onOpen: (PortItem) -> Unit,
    onDiagnostics: () -> Unit,
    onSettings: () -> Unit,
    /** Whether the settings are showing over the library. */
    settingsOpen: Boolean = false,
    /** Opens the main menu (Ports, Emulators, Drivers). */
    onHub: () -> Unit = {},
) {
    when (state) {
        is CatalogState.Ready -> Library(state, onOpen, onDiagnostics, onSettings, settingsOpen, onHub)
        else -> Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            TopBar(filter = null, onFilter = {}, offline = false, onDiagnostics = onDiagnostics, onSettings = onSettings)
            Column(
                Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state is CatalogState.Failed) {
                    val message = when (state.reason) {
                        CatalogState.Reason.NETWORK -> R.string.error_network
                        CatalogState.Reason.NEWER_CATALOG -> R.string.error_newer_catalog
                    }
                    Text(stringResource(message), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                    if (state.reason == CatalogState.Reason.NETWORK) {
                        val context = LocalContext.current
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { context.openStatus() }, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.service_status_link))
                        }
                    }
                } else {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.loading))
                }
            }
        }
    }
}

/**
 * The library: the selected port's art fills the background, its details sit beside or above
 * a grid of covers. Built for a gamepad: the D-pad moves between covers, A opens one, L1/R1
 * switch between All, New (the ports added on the latest day that added any),
 * Compatible, Installed and Favourites, L2/R2 between original platforms,
 * Y marks the selected port as a favourite, X opens the search and Select changes the order
 * (game name, recently added, recently updated, best rated). Compatible ports come first in
 * every order.
 */
@Composable
private fun Library(
    state: CatalogState.Ready,
    onOpen: (PortItem) -> Unit,
    onDiagnostics: () -> Unit,
    onSettings: () -> Unit,
    settingsOpen: Boolean,
    onHub: () -> Unit,
) {
    val manager = rememberInstallManager()
    val prefs = rememberUserPrefs()
    val favorites by prefs.favorites.collectAsStateWithLifecycle()
    val sort by prefs.sort.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val nextSort: () -> Unit = {
        val next = sort.next()
        prefs.setSort(next)
        android.widget.Toast.makeText(
            context,
            context.getString(R.string.sort_toast, context.getString(next.label)),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }
    val updatingAll by manager.updatingAll.collectAsStateWithLifecycle()
    val revision by manager.revision.collectAsStateWithLifecycle()
    LifecycleResumeEffect(manager) {
        manager.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(state.items) { manager.recoverRecords(state.items.map { it.port }) }
    val statuses = remember(state.items, revision) { state.items.associate { it.port.id to manager.status(it.port) } }
    val updates = remember(state.items, revision) { manager.pendingUpdates(state.items.map { it.port }) }
    val signatureBreaks = remember(state.items, revision) { manager.signatureBreaks(state.items.map { it.port }) }
    val signatureChanges = remember(signatureBreaks) { signatureBreaks.map { it.port.id }.toSet() }
    val newIds = remember(state.items) { NewPorts.latestBatch(state.items.map { it.port }) }
    val app = LocalContext.current.applicationContext as RecompaApplication
    val gameNativeState by app.localFolder.state.collectAsStateWithLifecycle()
    val gameNativeFolder by app.prefs.gameNativeTree.collectAsStateWithLifecycle()
    LaunchedEffect(state.items, gameNativeState) { app.sourceMatches.updateGameNative(state.items.map { it.port }, gameNativeState) }
    val steamGames by app.steam.library.collectAsStateWithLifecycle()
    val steamLogin by app.steam.login.collectAsStateWithLifecycle()
    LaunchedEffect(state.items, steamGames) { app.sourceMatches.updateSteam(state.items.map { it.port }, steamGames) }
    val gogGames by app.gog.library.collectAsStateWithLifecycle()
    val gogLogin by app.gog.login.collectAsStateWithLifecycle()
    LaunchedEffect(state.items, gogGames) { app.sourceMatches.updateGog(state.items.map { it.port }, gogGames) }
    val epicGames by app.epic.library.collectAsStateWithLifecycle()
    val epicLogin by app.epic.login.collectAsStateWithLifecycle()
    val epicChoices by app.epic.choices.collectAsStateWithLifecycle()
    LaunchedEffect(state.items, epicGames, epicChoices) { app.sourceMatches.updateEpic(state.items.map { it.port }, epicChoices, app.epic::owned) }
    val readyIds by app.sourceMatches.ready.collectAsStateWithLifecycle()
    val bySource by app.sourceMatches.sources.collectAsStateWithLifecycle()
    val readyMarks by app.filesReady.ids.collectAsStateWithLifecycle()
    val gameFiles by app.gameDownloads.items.collectAsStateWithLifecycle()
    val filesReady = remember(readyMarks, gameFiles) {
        readyMarks + gameFiles.values.filter { it.status == io.github.kalasyan.recompa.sources.GameDownloads.Status.Done }.map { it.key.substringBefore('/') }
    }
    val installedIds = remember(statuses) { statuses.filterValues { it != PortStatus.NotInstalled }.keys }

    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var platform by rememberSaveable { mutableStateOf<String?>(null) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var suggesting by rememberSaveable { mutableStateOf(false) }
    if (suggesting) {
        SuggestPortDialog(state.items.map { it.port }, initialGame = query.trim(), onDismiss = { suggesting = false })
    }
    if (searching) {
        BackHandler {
            query = ""
            searching = false
        }
    }
    val inFilter: (PortItem, Filter) -> Boolean = { item, f ->
        when (f) {
            Filter.ALL -> true
            Filter.NEW -> item.port.id in newIds
            Filter.COMPATIBLE -> item.compatible && item.port.recommendedFork != null
            Filter.INSTALLED -> statuses[item.port.id] != PortStatus.NotInstalled
            Filter.FAVORITES -> item.port.id in favorites
            Filter.DUAL_SCREEN -> item.port.dualScreen
            Filter.MALI -> item.port.maliGood
            Filter.HAVE -> LibraryFilters.have(item.port.id, bySource)
            Filter.READY -> LibraryFilters.readyToPlay(item.port.id, installedIds, filesReady)
        }
    }
    // Compatible ports first, then the chosen order (the sort is stable).
    val sorted = remember(state.items, sort) { sort.sort(state.items) { it.port }.sortedBy { !it.compatible } }
    val searched = sorted.filter { inFilter(it, filter) && PortSearch.matches(it.port, query) }
    val genres = remember(searched) { Genres.counts(searched.map { it.port }) }
    // A genre with no ports in the current list is dropped, like a platform.
    val activeGenre = genre?.takeIf { id -> genres.any { it.first == id } }
    LaunchedEffect(activeGenre) { genre = activeGenre }
    val inList = searched.filter { activeGenre == null || activeGenre in it.port.genres }
    // Platforms of the current list, the most common first and "other" last.
    // A port counts once under each platform its versions come from.
    val platforms = inList.flatMap { it.port.platforms }.groupingBy { it }.eachCount().entries
        .sortedWith(compareBy({ it.key == "other" }, { -it.value }))
        .map { it.key to it.value }
    // A platform with no ports in the current list (say, after switching to Installed) is dropped.
    val activePlatform = platform?.takeIf { code -> platforms.any { it.first == code } }
    LaunchedEffect(activePlatform) { platform = activePlatform }
    val visible = inList.filter { activePlatform == null || activePlatform in it.port.platforms }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    // A new order starts at the top of the list (with Select, the sort button or Settings);
    // staying on the same port could jump from the start to the end of the list.
    var sortShown by rememberSaveable { mutableStateOf(sort.id) }
    if (sortShown != sort.id) {
        sortShown = sort.id
        selectedId = null
    }
    val selected = visible.firstOrNull { it.port.id == selectedId } ?: visible.firstOrNull()
    val secondScreen = rememberSecondScreen()
    // With a second screen showing the selected port, the layouts leave out their own details.
    val secondShowing by secondScreen.showing.collectAsStateWithLifecycle()
    LaunchedEffect(selected) { secondScreen.select(selected) }
    val focusTarget = remember { FocusRequester() }
    // Changing the style in the settings rebuilds the library under them, so the button that
    // opened them is gone and nothing has focus when they close: the gamepad buttons (Select,
    // Y, X...) then reach nothing until the D-pad moves. Give focus back to the selected port.
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(settingsOpen) {
        if (settingsOpen) {
            wasOpen = true
        } else if (wasOpen) {
            wasOpen = false
            withFrameNanos { }
            runCatching { focusTarget.requestFocus() }
        }
    }
    val hasDual = remember(state.items) { state.items.any { it.port.dualScreen } }
    val hasMali = remember(state.items) { state.items.any { it.port.maliGood } }
    val filters = availableFilters(hasNew = newIds.isNotEmpty(), hasDual = hasDual, hasMali = hasMali, hasSources = gameNativeFolder != null || steamLogin != null || gogLogin != null || epicLogin != null || readyIds.isNotEmpty())

    val ui = LibraryUi(
        items = visible,
        listCount = inList.size,
        catalogEmpty = state.items.isEmpty(),
        selected = selected,
        statuses = statuses,
        signatureChanges = signatureChanges,
        signatureBreakCount = signatureBreaks.size,
        favorites = favorites,
        newIds = newIds,
        filter = filter,
        filters = filters,
        filterCounts = remember(state.items, statuses, favorites, newIds, bySource, filesReady) {
            filters.associateWith { f -> state.items.count { inFilter(it, f) } }
        },
        onFilter = { filter = it },
        platforms = platforms,
        platform = activePlatform,
        onPlatform = { platform = it },
        genres = genres,
        genreTotal = searched.size,
        genre = activeGenre,
        onGenre = { genre = it },
        sort = sort,
        onNextSort = nextSort,
        onSort = { prefs.setSort(it) },
        offline = state.fromCache,
        updates = updates.size,
        updatingAll = updatingAll,
        onUpdateAll = { manager.updateAll(state.items.map { it.port }) },
        searching = searching,
        query = query,
        onSearch = { searching = true },
        onSuggest = { suggesting = true },
        onSettings = onSettings,
        onDiagnostics = onDiagnostics,
        onOpen = {
            selectedId = it.port.id
            OpenedPlatform.set(it.port, activePlatform)
            onOpen(it)
        },
        onOpenOn = { item, code ->
            selectedId = item.port.id
            OpenedPlatform.set(item.port, code ?: activePlatform)
            onOpen(item)
        },
        onSelect = { selectedId = it.port.id },
        focusTarget = focusTarget,
        secondShowing = secondShowing,
        onHub = onHub,
        searchBar = { modifier ->
            if (searching) {
                SearchField(
                    query,
                    onQuery = { query = it },
                    onClose = {
                        query = ""
                        searching = false
                    },
                    onDone = { runCatching { focusTarget.requestFocus() } },
                    modifier = modifier,
                )
            }
        },
        emptyState = { modifier ->
            Column(
                modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(if (state.items.isEmpty()) R.string.empty_catalog else R.string.empty_filter),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (query.isNotBlank()) {
                    TextButton(onClick = { suggesting = true }, modifier = Modifier.focusRing()) {
                        Text(stringResource(R.string.suggest_missing))
                    }
                }
            }
        },
    )

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key.nativeKeyCode) {
                AndroidKeyEvent.KEYCODE_BUTTON_L1 -> filter = filter.cycle(-1, filters)
                AndroidKeyEvent.KEYCODE_BUTTON_R1 -> filter = filter.cycle(1, filters)
                AndroidKeyEvent.KEYCODE_BUTTON_L2, AndroidKeyEvent.KEYCODE_BUTTON_R2 -> {
                    val options = listOf(null) + platforms.map { it.first }
                    val step = if (event.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_BUTTON_L2) -1 else 1
                    platform = options[(options.indexOf(activePlatform) + step).mod(options.size)]
                }
                AndroidKeyEvent.KEYCODE_BUTTON_Y -> selected?.let { prefs.toggleFavorite(it.port.id) }
                AndroidKeyEvent.KEYCODE_BUTTON_X -> searching = true
                AndroidKeyEvent.KEYCODE_BUTTON_SELECT -> nextSort()
                AndroidKeyEvent.KEYCODE_BUTTON_START -> onHub()
                else -> return@onPreviewKeyEvent false
            }
            true
        },
    ) {
        when (LocalAppStyle.current) {
            AppStyle.CLASSIC -> ClassicLibrary(ui)
            AppStyle.SHELVES -> ShelvesLibrary(ui)
            AppStyle.LIST -> ListLibrary(ui)
            AppStyle.ARCADE -> ArcadeLibrary(ui)
            AppStyle.MOSAIC -> MosaicLibrary(ui)
            AppStyle.SHOWCASE -> ShowcaseLibrary(ui)
            AppStyle.PANORAMA -> ConsoleLibrary(ui)
            AppStyle.GALLERY -> GalleryLibrary(ui)
            AppStyle.SIMPLE -> SimpleLibrary(ui)
        }
    }
}

/**
 * Moves the gamepad focus to the selected port once the layout is drawn: on entering the
 * library, coming back from a port's page and after changing filter or platform.
 */
@Composable
internal fun FocusSelectedOnChange(ui: LibraryUi, vararg keys: Any?, scrollTo: suspend (index: Int) -> Unit) {
    LaunchedEffect(ui.filter, ui.platform, ui.sort, *keys) {
        scrollTo(ui.selectedIndex.coerceAtLeast(0))
        withFrameNanos { }
        runCatching { ui.focusTarget.requestFocus() }
    }
}

/** The original look: the selected port's details beside or above a grid of covers. */
@Composable
private fun ClassicLibrary(ui: LibraryUi) {
    val selected = ui.selected
    PortBackdrop(selected?.port, Modifier.fillMaxSize())
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        // Landscape handhelds have little height: details on the left, covers on the right.
        val side = maxWidth > maxHeight && maxHeight < 600.dp
        val portrait = maxHeight > maxWidth
        val gridState = rememberLazyGridState()
        // Keep the selected cover in view and focused, also when coming back from a port's page.
        FocusSelectedOnChange(ui, side) { gridState.scrollToItem(it) }
        val grid: @Composable (Modifier, Dp) -> Unit = { modifier, minCover ->
            if (ui.items.isEmpty()) {
                ui.emptyState(modifier)
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = minCover),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = modifier,
                ) {
                    items(ui.items, key = { it.port.id }) { item ->
                        Poster(
                            item = item,
                            status = ui.statuses[item.port.id],
                            favorite = item.port.id in ui.favorites,
                            new = item.port.id in ui.newIds,
                            signature = item.port.id in ui.signatureChanges,
                            onClick = { ui.onOpen(item) },
                            onFocused = { ui.onSelect(item) },
                            focusRequester = ui.focusTarget.takeIf { item == selected },
                        )
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            TopBar(
                ui.filter,
                filters = ui.filters,
                onFilter = ui.onFilter,
                offline = ui.offline,
                onDiagnostics = ui.onDiagnostics,
                onSettings = ui.onSettings,
                onHub = ui.onHub,
                onSearch = ui.onSearch,
                onSuggest = ui.onSuggest,
                updates = ui.updates,
                updatingAll = ui.updatingAll,
                onUpdateAll = ui.onUpdateAll,
                signatureBreaks = ui.signatureBreakCount,
            )
            ui.searchBar(Modifier.padding(horizontal = 24.dp, vertical = 4.dp).fillMaxWidth(if (portrait) 1f else 0.6f))
            // The order and the genre sit beside the platforms: in the top bar they left no room for the filters.
            // In portrait the order is just its icon: its name ("Actualizados recientemente") took
            // half the line from the platforms. Its menu and Settings still say which one it is.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = if (portrait) 8.dp else 16.dp, top = if (portrait) 6.dp else 0.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    PlatformBar(ui.platforms, ui.platform, total = ui.listCount, onPlatform = ui.onPlatform)
                }
                SortButton(ui.sort, ui.onSort, iconOnly = portrait)
                if (ui.genres.isNotEmpty() || ui.genre != null) GenreButton(ui, iconOnly = portrait)
            }
            if (side) {
                Row(Modifier.weight(1f)) {
                    if (selected != null && !ui.secondShowing) {
                        Featured(
                            selected,
                            ui.statuses[selected.port.id],
                            compact = true,
                            modifier = Modifier.fillMaxWidth(0.38f).padding(start = 24.dp, top = 12.dp),
                        )
                    }
                    grid(Modifier.weight(1f), 96.dp)
                }
            } else {
                if (selected != null && !ui.secondShowing) {
                    Featured(
                        selected,
                        ui.statuses[selected.port.id],
                        compact = false,
                        dense = portrait,
                        // Portrait: the whole width, so the description isn't a narrow strip, and
                        // only as tall as its few lines, so the covers keep most of the screen.
                        modifier = if (portrait) {
                            Modifier.heightIn(max = 150.dp).padding(horizontal = 16.dp).fillMaxWidth()
                        } else {
                            Modifier.height(232.dp).padding(horizontal = 24.dp).fillMaxWidth(0.7f)
                        },
                    )
                }
                grid(Modifier.weight(1f), if (portrait) 100.dp else 128.dp)
            }
        }
    }
}

/**
 * The filters on offer: New is left out when the catalog has no dates, Dual screen when no port
 * says it uses a second screen (catalogs older than the field, or none marked yet), Mali / MediaTek
 * when no port says it runs well there, and Ready to play when no game source (GameNative...) is set up.
 */
internal fun availableFilters(hasNew: Boolean, hasDual: Boolean, hasSources: Boolean = false, hasMali: Boolean = false): List<Filter> =
    Filter.entries.filter {
        (hasNew || it != Filter.NEW) && (hasDual || it != Filter.DUAL_SCREEN) && (hasMali || it != Filter.MALI) &&
            (hasSources || (it != Filter.READY && it != Filter.HAVE))
    }

/** The next filter of [options] in [step]'s direction. */
internal fun Filter.cycle(step: Int, options: List<Filter>): Filter {
    if (options.isEmpty()) return this
    return options[(options.indexOf(this) + step).mod(options.size)]
}

@Composable
private fun TopBar(
    filter: Filter?,
    filters: List<Filter> = emptyList(),
    onFilter: (Filter) -> Unit,
    offline: Boolean,
    onDiagnostics: () -> Unit,
    onSettings: () -> Unit,
    onHub: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    onSuggest: (() -> Unit)? = null,
    updates: Int = 0,
    updatingAll: Boolean = false,
    onUpdateAll: () -> Unit = {},
    signatureBreaks: Int = 0,
) {
    // Portrait screens are too narrow for the filters and the buttons on one line: the filters
    // go on a second line under the name and the buttons.
    val chips: @Composable (Modifier) -> Unit = { modifier ->
        // The chips scroll when the bar is too narrow; a focused chip scrolls itself into view, and
        // so does the picked one when it was half hidden under an edge or the Update button.
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = modifier.horizontalScroll(rememberScrollState()),
        ) {
            filter?.let { current ->
                filters.forEach { option ->
                    val reveal = remember { BringIntoViewRequester() }
                    if (option == current) LaunchedEffect(current) { reveal.bringIntoView() }
                    Chip(
                        stringResource(option.label),
                        selected = option == current,
                        onClick = { onFilter(option) },
                        modifier = Modifier.bringIntoViewRequester(reveal),
                    )
                }
            }
        }
    }
    val actions: @Composable () -> Unit = {
        val context = LocalContext.current
        if (offline) Pill(
            stringResource(R.string.offline_badge),
            modifier = Modifier.clip(RoundedCornerShape(50)).clickable { context.openStatus() }.focusRing(),
        )
        if (updates > 0 || updatingAll) {
            Button(
                onClick = onUpdateAll,
                enabled = !updatingAll,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Night),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.padding(start = 8.dp).focusRing(),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (updatingAll) stringResource(R.string.updating_all) else stringResource(R.string.update_all, updates),
                    maxLines = 1,
                )
            }
        }
        if (signatureBreaks > 0) SignatureBreaksButton(signatureBreaks) { onFilter(Filter.INSTALLED) }
        IconButton(onClick = { context.openKofi() }, modifier = Modifier.focusRing(CircleShape)) {
            Icon(KofiCup, contentDescription = stringResource(R.string.settings_kofi))
        }
        if (onSearch != null) {
            IconButton(onClick = onSearch, modifier = Modifier.focusRing(CircleShape)) {
                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.search))
            }
        }
        if (onSuggest != null) {
            IconButton(onClick = onSuggest, modifier = Modifier.focusRing(CircleShape)) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.suggest_title))
            }
        }
        IconButton(onClick = onSettings, modifier = Modifier.focusRing(CircleShape)) {
            Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title))
        }
        // Diagnostics (hashes and signers of installed apps) only in nightlies, not in releases.
        if (BuildConfig.DEBUG) {
            IconButton(onClick = onDiagnostics, modifier = Modifier.focusRing(CircleShape)) {
                Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.diagnostics_title))
            }
        }
    }
    // The menu button goes before the name, which stays where and as it was.
    val title: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onHub != null) {
                HubButton(onHub)
                Spacer(Modifier.width(4.dp))
            }
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                color = Accent,
            )
        }
    }
    val bar = Modifier
        .fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Panel, Color.Transparent)))
    if (isPortrait()) {
        Column(bar) {
            HeaderLine(
                Modifier.fillMaxWidth().heightIn(min = TopBarHeight).padding(start = 8.dp, end = 4.dp, top = 4.dp),
                name = title,
                actions = actions,
            )
            if (filter != null) chips(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp))
        }
    } else {
        Row(
            bar.height(TopBarHeight).padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            title()
            Spacer(Modifier.width(20.dp))
            chips(Modifier.weight(1f))
            actions()
        }
    }
}

/** Search by name or game; opens with the keyboard focused, closes with Back or the X. */
@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, onClose: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.search_hint)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            IconButton(onClick = onClose, modifier = Modifier.focusRing(CircleShape)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.search_close))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            keyboard?.hide()
            onDone()
        }),
        shape = RoundedCornerShape(50),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Panel,
            unfocusedContainerColor = Panel,
            focusedBorderColor = Accent,
        ),
        modifier = modifier.focusRequester(focus).freesSecondScreen(),
    )
}

/** One chip per original platform in the current list, with how many ports each has. */
@Composable
private fun PlatformBar(platforms: List<Pair<String, Int>>, selected: String?, total: Int, onPlatform: (String?) -> Unit) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Lazy rows don't scroll to a focused chip on their own: bring it fully into view, one chip
    // of context to its left, whenever it gets focus or is picked with L2/R2.
    val reveal: (Int) -> Unit = { index ->
        val info = listState.layoutInfo
        val shown = info.visibleItemsInfo.firstOrNull { it.index == index }
        val fits = shown != null && shown.offset >= info.viewportStartOffset &&
            shown.offset + shown.size <= info.viewportEndOffset - info.afterContentPadding
        if (!fits) scope.launch { listState.animateScrollToItem((index - 1).coerceAtLeast(0)) }
    }
    LaunchedEffect(selected) {
        reveal(if (selected == null) 0 else platforms.indexOfFirst { it.first == selected } + 1)
    }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = if (isPortrait()) 16.dp else 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().height(44.dp),
    ) {
        item(key = "all") {
            Chip(
                stringResource(R.string.platform_all, total),
                selected = selected == null,
                onClick = { onPlatform(null) },
                onFocused = { reveal(0) },
            )
        }
        itemsIndexed(platforms, key = { _, it -> it.first }) { index, (code, count) ->
            Chip(
                "${platformName(code)} · $count",
                selected = code == selected,
                onClick = { onPlatform(code) },
                onFocused = { reveal(index + 1) },
            )
        }
    }
}

@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // The focus ring is the chip's own border, so it follows the chip's exact shape.
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    FilterChip(
        interactionSource = interaction,
        shape = RoundedCornerShape(50),
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Panel,
            labelColor = MaterialTheme.colorScheme.onSurface,
            selectedContainerColor = Color.White,
            selectedLabelColor = Night,
        ),
        border = if (focused) BorderStroke(2.dp, Accent) else null,
        modifier = modifier,
    )
}

/** Logo, labels and description of the selected port. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Featured(
    item: PortItem,
    status: PortStatus?,
    compact: Boolean,
    modifier: Modifier = Modifier,
    /** Portrait: a small logo and two lines of description. */
    dense: Boolean = false,
) {
    val port = item.port
    // A translucent panel keeps the text readable over bright art.
    Box(modifier) {
        Column(
            Modifier
                .padding(top = if (compact) 0.dp else if (dense) 8.dp else 16.dp)
                .background(Panel, RoundedCornerShape(16.dp))
                .padding(horizontal = if (dense) 12.dp else 16.dp, vertical = if (dense) 8.dp else 12.dp),
        ) {
            PortTitle(
                port,
                logoHeight = if (dense) 40.dp else if (compact) 64.dp else 96.dp,
                style = when {
                    dense -> MaterialTheme.typography.titleLarge
                    compact -> MaterialTheme.typography.headlineSmall
                    else -> MaterialTheme.typography.headlineMedium
                },
            )
            Spacer(Modifier.height(if (dense) 6.dp else 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill(platformLabel(port))
                Pill(typeName(port))
                // Portrait: one line of pills; the genres are on the port's page.
                if (!dense) port.genres.forEach { Pill(genreName(it)) }
                StatusPill(item, status)
            }
            port.description?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = if (dense) 2 else if (compact) 5 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun StatusPill(item: PortItem, status: PortStatus?) {
    when {
        status is PortStatus.SignatureChanged || status is PortStatus.PackageChanged ->
            Pill(stringResource(R.string.status_signature_changed),
                color = MaterialTheme.colorScheme.errorContainer,
                textColor = MaterialTheme.colorScheme.onErrorContainer)
        status is PortStatus.UpdateAvailable ->
            Pill(stringResource(R.string.status_update), color = Accent, textColor = Night)
        status != null && status != PortStatus.NotInstalled ->
            Pill(stringResource(R.string.status_installed), color = MaterialTheme.colorScheme.secondary, textColor = Night)
        item.port.recommendedFork == null && item.port.collections.isEmpty() -> Pill(stringResource(R.string.no_release))
        !item.compatible ->
            Pill(stringResource(R.string.not_compatible), color = MaterialTheme.colorScheme.errorContainer, textColor = MaterialTheme.colorScheme.onErrorContainer)
        else -> Unit
    }
}

@Composable
private fun Poster(
    item: PortItem,
    status: PortStatus?,
    favorite: Boolean,
    new: Boolean,
    signature: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) FocusScale else 1f, label = "poster-scale")
    // Only the cover takes focus, so the grid would scroll just the cover into view and leave the
    // name under the bottom edge. Bring in the whole poster, name included, as big as it grows.
    val reveal = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        onFocused()
        val growX = size.width * (FocusScale - 1f) / 2
        val growY = size.height * (FocusScale - 1f) / 2
        reveal.bringIntoView(Rect(-growX, -growY, size.width + growX, size.height + growY))
    }
    val unavailable = !item.compatible || item.port.recommendedFork == null

    Column(
        modifier
            .bringIntoViewRequester(reveal)
            .onSizeChanged { size = it }
            .graphicsLayer { scaleX = scale; scaleY = scale },
    ) {
        Box(
            Modifier
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .shadow(if (focused) 24.dp else 0.dp, CoverShape, ambientColor = Accent, spotColor = Accent)
                .border(
                    width = if (focused) 4.dp else 1.dp,
                    color = if (focused) Color.White else Color.White.copy(alpha = 0.08f),
                    shape = CoverShape,
                )
                .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick),
        ) {
            PortCover(item.port, Modifier.fillMaxWidth().graphicsLayer { alpha = if (unavailable) 0.45f else 1f })
            val badge = when {
                signature -> stringResource(R.string.status_signature_badge) to SignatureWarn
                status is PortStatus.UpdateAvailable -> stringResource(R.string.status_update) to Accent
                status != null && status != PortStatus.NotInstalled ->
                    stringResource(R.string.status_installed) to MaterialTheme.colorScheme.secondary
                new -> stringResource(R.string.status_new) to Color.White
                else -> null
            }
            badge?.let { (text, color) ->
                Pill(text, color = color, textColor = Night, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            if (item.port.isCollection) {
                Pill(stringResource(R.string.library_games, item.port.games.size), color = Panel,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
            }
            if (favorite) {
                Icon(
                    Icons.Filled.Favorite,
                    contentDescription = stringResource(R.string.favorite),
                    tint = Accent,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Panel, CircleShape)
                        .padding(4.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            item.port.name,
            style = MaterialTheme.typography.labelLarge,
            color = if (focused) Night else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (focused) {
                Modifier.background(Accent, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
            } else {
                Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            },
        )
    }
}
