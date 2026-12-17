package io.github.kalasyan.recompa.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged

/**
 * For text fields: while one has focus, the second screen steps aside. On the AYN Thor the
 * keyboard can be pinned to the lower screen, and with Recompa's second screen there it never
 * showed, so the player couldn't type a search, a report or a suggestion.
 */
@Composable
fun Modifier.freesSecondScreen(): Modifier {
    val secondScreen = rememberSecondScreen()
    val key = remember { Any() }
    DisposableEffect(key) { onDispose { secondScreen.hold(key, false) } }
    return onFocusChanged { secondScreen.hold(key, it.isFocused) }
}

/**
 * Steps the second screen aside for as long as the caller is shown: for pages whose text fields
 * Compose can't see, such as a web view's login form.
 */
@Composable
fun HoldSecondScreen() {
    val secondScreen = rememberSecondScreen()
    val key = remember { Any() }
    DisposableEffect(key) {
        secondScreen.hold(key, true)
        onDispose { secondScreen.hold(key, false) }
    }
}
