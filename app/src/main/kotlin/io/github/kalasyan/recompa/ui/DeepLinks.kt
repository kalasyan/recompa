package io.github.kalasyan.recompa.ui

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Links from the website (recompa://port/<id>) that ask to open a port's page. */
object DeepLinks {
    private val pending = MutableStateFlow<String?>(null)

    /** The port id waiting to be opened, until [consume]. */
    val portId: StateFlow<String?> = pending.asStateFlow()

    fun handle(intent: Intent?) {
        val data = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        if (data.scheme != "recompa" || data.host != "port") return
        val id = data.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return
        pending.value = id
    }

    fun consume() {
        pending.value = null
    }
}
