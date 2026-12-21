package io.github.kalasyan.recompa.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.notice.Notice
import io.github.kalasyan.recompa.data.AppLanguage
import io.github.kalasyan.recompa.data.AppStyle
import io.github.kalasyan.recompa.data.NoticeCenter
import io.github.kalasyan.recompa.ui.theme.LocalAppStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun rememberNoticeCenter(): NoticeCenter {
    val context = LocalContext.current
    return remember(context) { NoticeCenter(context.applicationContext) }
}

/** Reads notice.json on open and shows the due notice as a dialog, once per id. */
@Composable
fun NoticeOnOpen(center: NoticeCenter, enabled: Boolean = true) {
    val context = LocalContext.current
    val notice by center.notice.collectAsStateWithLifecycle()
    // While [enabled] is false (the release notes are open) nothing is read or shown yet.
    LaunchedEffect(center, enabled) { if (enabled) center.check() }
    if (!enabled) return
    notice?.let { due ->
        NoticeDialog(
            notice = due,
            onClose = { center.seen(due) },
            onOpenLink = {
                due.url?.let { context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
                center.linkOpened(due)
            },
        )
    }
}

/** A critical notice stays at the top of the app until its link is opened. */
@Composable
fun CriticalNoticeBanner(center: NoticeCenter, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val notice by center.critical.collectAsStateWithLifecycle()
    val critical = notice ?: return
    Card(modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(critical.title ?: stringResource(R.string.notice_critical), style = MaterialTheme.typography.titleSmall)
            Text(critical.message(AppLanguage.current(context)))
            critical.url?.let { url ->
                TextButton(onClick = {
                    context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    center.linkOpened(critical)
                }) { Text(stringResource(R.string.notice_open_link)) }
            }
        }
    }
}

/**
 * A notice, drawn with the same shells and skin as the release notes: title, message,
 * the link's button and Close. Up/Down scroll; A opens the link (or closes when there
 * is none) and B closes.
 */
@Composable
fun NoticeDialog(notice: Notice, onClose: () -> Unit, onOpenLink: () -> Unit) {
    val context = LocalContext.current
    val language = AppLanguage.current(context)
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val style = LocalAppStyle.current
        val skin = skinFor(style)
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            // The dialog's window takes a moment to get focus after it opens.
            withFrameNanos { }
            delay(250)
            runCatching { focus.requestFocus() }
        }
        val title = notice.title ?: stringResource(R.string.notice_title)
        val subtitle = when (notice.level) {
            "critical" -> stringResource(R.string.notice_critical)
            "warning" -> stringResource(R.string.notice_warning)
            else -> null
        }
        val hints = listOf(
            "▲ ▼" to stringResource(R.string.whats_new_scroll),
            "A" to stringResource(if (notice.url != null) R.string.notice_open_link else R.string.whats_new_ok),
        )
        val content: @Composable ColumnScope.() -> Unit = { NoticeContent(notice, language, skin, onOpenLink) }
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(focus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    val step = (scroll.viewportSize * 0.6f).coerceAtLeast(200f)
                    when (event.key) {
                        Key.DirectionDown, Key.PageDown -> {
                            if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(step) }
                            true
                        }
                        Key.DirectionUp, Key.PageUp -> {
                            if (event.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(-step) }
                            true
                        }
                        Key.ButtonA, Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> {
                            if (event.type == KeyEventType.KeyUp) {
                                if (notice.url != null) onOpenLink() else onClose()
                            }
                            true
                        }
                        Key.ButtonB, Key.Back, Key.Escape -> {
                            if (event.type == KeyEventType.KeyUp) onClose()
                            true
                        }
                        else -> false
                    }
                },
        ) {
            when (style) {
                AppStyle.CLASSIC -> ClassicSettings(skin, onClose, title, scroll, rows = content)
                AppStyle.SHELVES -> ShelvesSettings(skin, onClose, title, scroll, rows = content)
                AppStyle.LIST -> ListSettings(skin, subtitle, title, hints, scroll, rows = content)
                AppStyle.ARCADE -> ArcadeSettings(skin, subtitle, title, hints, scroll, rows = content)
                AppStyle.MOSAIC -> MosaicSettings(skin, onClose, title, scroll, rows = content)
                AppStyle.SHOWCASE -> ShowcaseSettings(skin, onClose, title, scroll, rows = content)
                AppStyle.PANORAMA -> ShelvesSettings(skin, onClose, title, scroll, rows = content)
                AppStyle.GALLERY -> MosaicSettings(skin, onClose, title, scroll, rows = content)
                AppStyle.SIMPLE -> ClassicSettings(skin, onClose, title, scroll, rows = content)
            }
        }
    }
}

@Composable
private fun NoticeContent(notice: Notice, language: String, skin: SettingsSkin, onOpenLink: () -> Unit) {
    val body = skin.help.copy(color = Color.White.copy(alpha = 0.87f), fontSize = 15.sp, lineHeight = 22.sp, fontStyle = FontStyle.Normal)
    val card = skin.row.takeIf { it.alpha > 0f }
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (card != null) Modifier.clip(skin.shape).background(card).padding(16.dp) else Modifier)
            .padding(horizontal = if (skin.inline) 24.dp else 0.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(notice.message(language), style = body)
        if (notice.url != null) {
            SkinButton(skin, stringResource(R.string.notice_open_link), onOpenLink)
        }
    }
}

@Composable
private fun SkinButton(skin: SettingsSkin, label: String, onClick: () -> Unit) {
    Text(
        label,
        style = skin.label.copy(color = Color.White),
        modifier = Modifier
            .clip(skin.shape)
            .background(skin.option)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
