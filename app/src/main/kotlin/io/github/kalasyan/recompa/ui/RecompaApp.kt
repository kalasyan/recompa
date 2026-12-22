package io.github.kalasyan.recompa.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private const val DIAGNOSTICS = "#diagnostics"

/** Three screens for now: the catalog, a port's detail page and diagnostics, plus the settings dialog. */
@Composable
fun RecompaApp(viewModel: CatalogViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Back from the background: check the catalog if its interval has passed, without a spinner.
    LifecycleStartEffect(Unit) {
        viewModel.refreshIfStale()
        onStopOrDispose { }
    }
    var route by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val prefs = rememberUserPrefs()
    val frontendMode by prefs.frontendMode.collectAsStateWithLifecycle()
    // Ports by default; the settings can make the app open on the main menu.
    var section by rememberSaveable { mutableStateOf(if (prefs.startScreen.value == "hub") AppSection.HUB else AppSection.PORTS) }
    var lastSection by rememberSaveable { mutableStateOf(AppSection.PORTS) }
    var sectionDetail by rememberSaveable { mutableStateOf<String?>(null) }
    val goHub: () -> Unit = {
        if (section != AppSection.HUB) lastSection = section
        section = AppSection.HUB
    }
    val asked by DeepLinks.section.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        val (target, detail) = asked ?: return@LaunchedEffect
        route = null
        settings = false
        if (target != AppSection.HUB) lastSection = target
        section = target
        sectionDetail = detail
        DeepLinks.consumeSection()
    }
    // Keeps the catalog's list, selection and scroll while another screen is open.
    val screens = rememberSaveableStateHolder()
    // The catalog outlives the activity, which is recreated when the language changes.
    val language = LocalConfiguration.current.locales[0].language
    LaunchedEffect(language) { viewModel.setLanguage(language) }

    val ready = state as? CatalogState.Ready
    // A port asked for by a link opens once the catalog is there (by its id or an old id).
    val link by DeepLinks.portId.collectAsStateWithLifecycle()
    LaunchedEffect(link, ready?.items) {
        val id = link ?: return@LaunchedEffect
        val items = ready?.items ?: return@LaunchedEffect
        items.firstOrNull { it.port.id == id || id in it.port.aliases }?.let {
            section = AppSection.PORTS
            route = it.port.id
            settings = false
        }
        DeepLinks.consume()
    }
    val installs = rememberInstallManager()
    LaunchedEffect(ready?.emulators) { installs.emulatorIds = ready?.emulators.orEmpty().map { it.port.id }.toSet() }
    val secondScreen = rememberSecondScreen()
    LaunchedEffect(ready?.items) { secondScreen.setItems(ready?.items.orEmpty()) }
    val notices = rememberNoticeCenter()
    // On open: welcome on a new install, then the release notes after an update, then a notice.
    val welcomeDue = rememberWelcomeDue()
    var showWelcome by rememberSaveable { mutableStateOf(welcomeDue) }
    val whatsNewDue = rememberWhatsNewDue()
    var showWhatsNew by rememberSaveable { mutableStateOf(whatsNewDue) }
    // The guide to the main menu, once: after the welcome or the release notes, on Ports.
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var tourDue by rememberSaveable { mutableStateOf(!HubTour.seen(appContext)) }
    val tourReplays by HubTour.replays.collectAsStateWithLifecycle()
    val tourTarget = HubTour.target()
    val tourVisible = tourDue && route == null && section == AppSection.PORTS && ready != null && !settings &&
        !showWelcome && !showWhatsNew && tourTarget != null
    val tourClose: () -> Unit = {
        HubTour.markSeen(appContext)
        tourDue = false
    }
    val tourOpen: () -> Unit = {
        tourClose()
        goHub()
    }
    LaunchedEffect(tourReplays) {
        if (tourReplays == 0) return@LaunchedEffect
        route = null
        section = AppSection.PORTS
        tourDue = true
    }
    CompositionLocalProvider(
        LocalFeedbackUrls provides ready?.feedbackUrls.orEmpty(),
        LocalPlatformNames provides ready?.platformNames.orEmpty(),
        LocalPlatformRomm provides ready?.platformRomm.orEmpty(),
    ) {
        // Surface sets the default text colour; without it, text outside a Scaffold is black.
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // While the guide is up, the gamepad answers it and nothing behind it: A opens the
            // menu, B closes the guide. Caught here, above the library, which keeps the focus.
            Box(
                Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                    if (!tourVisible) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyUp) {
                        when (event.key.nativeKeyCode) {
                            android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_ENTER,
                            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_BUTTON_START -> tourOpen()
                            android.view.KeyEvent.KEYCODE_BUTTON_B, android.view.KeyEvent.KEYCODE_ESCAPE -> tourClose()
                        }
                    }
                    // Back is left to the BackHandler, which closes the guide.
                    event.key.nativeKeyCode != android.view.KeyEvent.KEYCODE_BACK
                },
            ) {
                if (route == DIAGNOSTICS) {
                    BackHandler { route = null }
                    DiagnosticsScreen(onBack = { route = null })
                    return@Box
                }
                val selected = (state as? CatalogState.Ready)?.let { r -> r.items + r.emulators }?.firstOrNull { it.port.id == route }
                LaunchedEffect(selected) { secondScreen.open(selected) }
                if (selected != null) {
                    BackHandler { route = null }
                    PortDetailScreen(item = selected, onBack = { route = null })
                } else {
                    when (section) {
                        AppSection.HUB -> {
                            // As the home app, Back on the menu has nowhere to go.
                            if (frontendMode) BackHandler { }
                            LaunchedEffect(Unit) { secondScreen.select(null) }
                            HubScreen(
                                state = state,
                                last = lastSection,
                                onOpen = {
                                    section = it
                                    sectionDetail = null
                                },
                                onSettings = { settings = true },
                            )
                        }
                        AppSection.PORTS -> {
                            // Composed before the library, so its own Back (closing the search) wins.
                            BackHandler { goHub() }
                            screens.SaveableStateProvider("catalog") {
                                CatalogScreen(
                                    state = state,
                                    onRetry = viewModel::refresh,
                                    onOpen = { route = it.port.id },
                                    onDiagnostics = { route = DIAGNOSTICS },
                                    onSettings = { settings = true },
                                    settingsOpen = settings,
                                    onHub = goHub,
                                )
                            }
                        }
                        AppSection.APPS -> {
                            BackHandler { goHub() }
                            screens.SaveableStateProvider(section.name) {
                                AppsScreen(onHub = goHub, onSettings = { settings = true })
                            }
                        }
                        AppSection.EMULATORS, AppSection.DRIVERS -> {
                            BackHandler { goHub() }
                            LaunchedEffect(section) { secondScreen.select(null) }
                            screens.SaveableStateProvider(section.name) {
                                SectionScreen(
                                    section,
                                    state = state,
                                    onHub = goHub,
                                    onSettings = { settings = true },
                                    onOpenEmulator = { route = it.port.id },
                                    initialDetail = sectionDetail,
                                )
                            }
                        }
                    }
                    UpdateBanner(Modifier.align(Alignment.BottomCenter))
                    if (tourVisible) tourTarget?.let { HubTourOverlay(it, onOpen = tourOpen, onDismiss = tourClose) }
                    WelcomeDialog(showWelcome) { showWelcome = false }
                    WhatsNewOnUpdate(showWhatsNew) { showWhatsNew = false }
                    NotificationPermissionRequest()
                }
                if (settings) SettingsDialog(onDismiss = { settings = false })
                NoticeOnOpen(notices, enabled = !showWhatsNew && !showWelcome)
                CriticalNoticeBanner(notices, Modifier.align(Alignment.TopCenter))
            }
        }
    }
}
