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

    private val pendingSection = MutableStateFlow<Pair<AppSection, String?>?>(null)

    /** Nightlies only: a section (and an entry to open in it) asked for with extras, for screenshots. */
    val section: StateFlow<Pair<AppSection, String?>?> = pendingSection.asStateFlow()

    fun consumeSection() {
        pendingSection.value = null
    }

    fun handle(intent: Intent?) {
        if (io.github.kalasyan.recompa.BuildConfig.DEBUG) {
            intent?.getStringExtra("hub_section")?.let { name ->
                AppSection.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let {
                    pendingSection.value = it to intent.getStringExtra("hub_detail")
                }
            }
        }
        val data = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        if (data.scheme != "recompa" || data.host != "port") return
        val id = data.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return
        pending.value = id
    }

    /** Opens the page of port [id] (or of the port that took that id over) from inside the app. */
    fun open(id: String) {
        pending.value = id
    }

    fun consume() {
        pending.value = null
    }
}
