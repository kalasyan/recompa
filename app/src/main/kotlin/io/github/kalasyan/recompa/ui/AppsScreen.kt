package io.github.kalasyan.recompa.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.ExternalApp
import io.github.kalasyan.recompa.data.ExternalApps
import io.github.kalasyan.recompa.install.LinkCandidate
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.LocalAppStyle
import io.github.kalasyan.recompa.ui.theme.Night
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberExternalApps(): ExternalApps {
    val context = LocalContext.current
    return remember { (context.applicationContext as RecompaApplication).externalApps }
}

/**
 * The Apps section of the main menu: apps already on the device (Play Store games, emulators,
 * other launchers...) that the player added, to open them from Recompa when it is their
 * frontend. A grid of covers: the app's icon until the player picks an image. A opens the app,
 * X (or a long press) shows its options, Y adds more apps and START goes back to the menu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppsScreen(onHub: () -> Unit, onSettings: () -> Unit) {
    val store = rememberExternalApps()
    val apps by store.apps.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val skin = hubSkin()
    val style = LocalAppStyle.current
    val portrait = isPortrait()
    val secondScreen = rememberSecondScreen()

    // Installed or not is read again on coming back, after the player uninstalled one.
    var revision by remember { mutableStateOf(0) }
    LifecycleResumeEffect(Unit) {
        revision++
        onPauseOrDispose { }
    }
    val sorted = remember(apps) { apps.sortedBy { it.name.lowercase() } }
    val installed = remember(apps, revision) { apps.filter { store.isInstalled(it.packageName) }.map { it.packageName }.toSet() }

    var selectedPkg by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = sorted.firstOrNull { it.packageName == selectedPkg }
    var options by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selected) { secondScreen.select(selected?.let { PortItem(it.toPort(), emptyList()) }) }

    val open: (ExternalApp) -> Unit = { app ->
        val intent = store.launchIntent(app.packageName)
        if (intent != null && app.packageName in installed) context.startSafely(intent) else options = app.packageName
    }

    val focusFirst = remember { FocusRequester() }
    LaunchedEffect(sorted.isEmpty()) {
        // A dialog's window takes a moment to attach: keep trying for about two seconds.
        repeat(40) {
            kotlinx.coroutines.delay(50)
            if (runCatching { focusFirst.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key.nativeKeyCode) {
                // Consumed even on the Add tile: unhandled, Android turns X into another key that clicks it.
                AndroidKeyEvent.KEYCODE_BUTTON_X -> selected?.let { options = it.packageName }
                AndroidKeyEvent.KEYCODE_BUTTON_Y -> adding = true
                AndroidKeyEvent.KEYCODE_BUTTON_START -> onHub()
                else -> return@onPreviewKeyEvent false
            }
            true
        },
    ) {
        HubBackground()
        if (selected != null) PortBackdrop(selected.toPort(), Modifier.fillMaxSize().graphicsLayer { alpha = 0.6f })
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val title = stringResource(R.string.hub_apps)
            val header: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HubButton(onHub, tint = if (style == io.github.kalasyan.recompa.data.AppStyle.ARCADE) Color(0xFF00FFF0) else Color.White, shape = if (skin.shape == RectangleShape) RectangleShape else CircleShape)
                    Spacer(Modifier.width(6.dp))
                    HubBrand()
                    Text(
                        "  ·  " + (if (skin.upper) title.uppercase() else title),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                    )
                    Text("  ${apps.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val actions: @Composable () -> Unit = {
                IconButton(onClick = { adding = true }, modifier = Modifier.focusRing(CircleShape)) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.apps_add), tint = Color.White)
                }
                IconButton(onClick = onSettings, modifier = Modifier.focusRing(CircleShape)) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title), tint = Color.White)
                }
            }
            HeaderLine(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp), name = header, actions = actions)

            if (sorted.isEmpty()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.apps_empty),
                        textAlign = TextAlign.Center,
                        color = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.widthIn(max = 520.dp),
                    )
                    Spacer(Modifier.size(16.dp))
                    androidx.compose.material3.Button(
                        onClick = { adding = true },
                        modifier = Modifier.focusRequester(focusFirst).focusRing(),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Night),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.apps_add))
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (portrait) 104.dp else 128.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    items(sorted, key = { it.packageName }) { app ->
                        AppTile(
                            app,
                            installed = app.packageName in installed,
                            skin = skin,
                            focus = focusFirst.takeIf { app == sorted.first() },
                            onFocused = { selectedPkg = app.packageName },
                            onOpen = { open(app) },
                            onOptions = { options = app.packageName },
                        )
                    }
                    item(key = "#add") { AddTile(skin, onFocused = { selectedPkg = null }) { adding = true } }
                }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ButtonHint("A", stringResource(R.string.apps_open))
                if (sorted.isNotEmpty()) ButtonHint("X", stringResource(R.string.apps_options))
                ButtonHint("Y", stringResource(R.string.apps_add))
                ButtonHint("START", stringResource(R.string.hint_hub))
            }
        }
    }

    if (adding) {
        AddAppsDialog(store, onDismiss = { adding = false })
    }
    val optionsApp = sorted.firstOrNull { it.packageName == options }
    if (optionsApp != null) {
        BackHandler { options = null }
        AppOptionsDialog(optionsApp, installed = optionsApp.packageName in installed, store = store, onDismiss = { options = null })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    app: ExternalApp,
    installed: Boolean,
    skin: HubSkin,
    focus: FocusRequester?,
    onFocused: () -> Unit,
    onOpen: () -> Unit,
    onOptions: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "appTile")
    val port = remember(app) { app.toPort() }
    Column(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (installed) 1f else 0.45f }
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onOpen, onLongClick = onOptions),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PortCover(
            port,
            Modifier.fillMaxWidth().then(if (focused) Modifier.border(3.dp, skin.focus, CoverShape) else Modifier),
        )
        Spacer(Modifier.size(6.dp))
        Text(
            if (installed) app.name else stringResource(R.string.apps_not_installed_short, app.name),
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** The last tile of the grid: adds more apps. */
@Composable
private fun AddTile(skin: HubSkin, onFocused: () -> Unit, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .background(Panel, CoverShape)
                .border(if (focused) 3.dp else 1.dp, if (focused) skin.focus else Color.White.copy(alpha = 0.2f), CoverShape)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
        }
        Spacer(Modifier.size(6.dp))
        Text(stringResource(R.string.apps_add), style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1)
    }
}

/** The device's apps with a launcher icon that are not in the section yet, to tick several at once. */
@Composable
private fun AddAppsDialog(store: ExternalApps, onDismiss: () -> Unit) {
    val manager = rememberInstallManager()
    val added by store.apps.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var candidates by remember { mutableStateOf<List<LinkCandidate>?>(null) }
    LaunchedEffect(Unit) {
        val known = added.map { it.packageName }.toSet()
        candidates = withContext(Dispatchers.IO) { manager.linkCandidates() }.filter { it.packageName !in known }
    }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var saving by remember { mutableStateOf(false) }
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(candidates) {
        if (candidates.isNullOrEmpty()) return@LaunchedEffect
        // A dialog's window takes a moment to attach: keep trying for about two seconds.
        repeat(40) {
            kotlinx.coroutines.delay(50)
            if (runCatching { firstRow.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.apps_add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.apps_add_help), style = MaterialTheme.typography.bodySmall)
                val list = candidates
                when {
                    list == null -> Text(stringResource(R.string.loading_apps))
                    list.isEmpty() -> Text(stringResource(R.string.apps_add_empty))
                    else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(list, key = { it.packageName }) { app ->
                            val checked = app.packageName in picked
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .then(if (app == list.first()) Modifier.focusRequester(firstRow) else Modifier)
                                    .focusRing(RoundedCornerShape(8.dp))
                                    .clickable { picked = if (checked) picked - app.packageName else picked + app.packageName }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIcon(app.packageName, 40)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Checkbox(checked = checked, onCheckedChange = null)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val chosen = candidates.orEmpty().filter { it.packageName in picked }.map { it.packageName to it.label }
                    saving = true
                    scope.launch {
                        store.add(chosen)
                        onDismiss()
                    }
                },
                enabled = picked.isNotEmpty() && !saving,
                modifier = Modifier.focusRing(),
            ) {
                if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.apps_add_confirm, picked.size))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** An installed app's launcher icon, read off the main thread. */
@Composable
private fun AppIcon(packageName: String, size: Int) {
    val context = LocalContext.current
    val px = (size * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, px, px)
                drawable.draw(Canvas(bitmap))
                bitmap.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(size.dp)) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}

/** Open, rename, pick a cover or a background, the system's app info, or take it out of Recompa. */
@Composable
private fun AppOptionsDialog(app: ExternalApp, installed: Boolean, store: ExternalApps, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { store.setImage(app.packageName, uri, hero = false) }
    }
    val pickHero = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { store.setImage(app.packageName, uri, hero = true) }
    }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    if (renaming) {
        var name by remember { mutableStateOf(app.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.apps_rename)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.apps_name)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.rename(app.packageName, name)
                        renaming = false
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.focusRing(),
                ) { Text(stringResource(R.string.apps_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = false }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
            },
        )
        return
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // A dialog's window takes a moment to attach: keep trying for about two seconds.
        repeat(40) {
            kotlinx.coroutines.delay(50)
            if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!installed) {
                    Text(
                        stringResource(R.string.apps_not_installed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                val row: @Composable (Int, Modifier, () -> Unit) -> Unit = { label, modifier, action ->
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = modifier
                            .fillMaxWidth()
                            .focusRing(RoundedCornerShape(8.dp))
                            .clickable(onClick = action)
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                }
                if (installed) {
                    row(R.string.apps_open, Modifier.focusRequester(first)) {
                        store.launchIntent(app.packageName)?.let(context::startSafely)
                        onDismiss()
                    }
                }
                row(R.string.apps_rename, if (installed) Modifier else Modifier.focusRequester(first)) { renaming = true }
                row(R.string.apps_cover, Modifier) { pickCover.launch(images) }
                row(R.string.apps_hero, Modifier) { pickHero.launch(images) }
                if (app.cover != null || app.hero != null) row(R.string.apps_reset_art, Modifier) { store.resetArt(app.packageName) }
                if (installed) row(R.string.apps_info, Modifier) { context.startSafely(store.appInfoIntent(app.packageName)) }
                row(R.string.apps_remove, Modifier) {
                    store.remove(app.packageName)
                    onDismiss()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) { Text(stringResource(R.string.apps_close)) }
        },
    )
}
