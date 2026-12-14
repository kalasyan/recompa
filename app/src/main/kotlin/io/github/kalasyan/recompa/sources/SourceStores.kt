package io.github.kalasyan.recompa.sources

import android.content.Context
import androidx.core.content.edit
import io.github.kalasyan.recompa.core.catalog.CatalogIndex
import io.github.kalasyan.recompa.core.catalog.CatalogParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** The catalog as last downloaded, for work done in the background (null before the first one). */
fun cachedCatalog(context: Context): CatalogIndex? =
    runCatching { CatalogParser.parse(File(context.filesDir, "catalog/index.json").readText()) }.getOrNull()

/**
 * The folders of ports that read their game from a shared folder (`delivery: shared_folder`): the
 * player grants each once, and Recompa downloads straight into it. By port id.
 */
class PortFolders(context: Context) {
    private val prefs = context.getSharedPreferences("port_folders", Context.MODE_PRIVATE)
    private val _folders = MutableStateFlow(prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap())
    val folders: StateFlow<Map<String, String>> = _folders.asStateFlow()

    fun set(portId: String, treeUri: String) {
        prefs.edit { putString(portId, treeUri) }
        _folders.value = _folders.value + (portId to treeUri)
    }
}

/** Ports whose files the player prepared by hand or from the local folder ("Ready to play" with downloads). */
class FilesReadyMarks(context: Context) {
    private val prefs = context.getSharedPreferences("files_ready", Context.MODE_PRIVATE)
    private val _ids = MutableStateFlow(prefs.getStringSet(IDS, emptySet()).orEmpty().toSet())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    fun mark(portId: String, ready: Boolean) = synchronized(this) {
        val now = if (ready) _ids.value + portId else _ids.value - portId
        if (now == _ids.value) return@synchronized
        prefs.edit { putStringSet(IDS, now) }
        _ids.value = now
    }

    private companion object { const val IDS = "ids" }
}

/** PC ports installed for the first time: their page offers the game from Steam or GOG, until Not now. */
class StoreOffers(context: Context) {
    private val prefs = context.getSharedPreferences("store_offers", Context.MODE_PRIVATE)
    private val _pending = MutableStateFlow(prefs.getStringSet(PENDING, emptySet()).orEmpty().toSet())
    val pending: StateFlow<Set<String>> = _pending.asStateFlow()

    fun offer(portId: String) = change(_pending.value + portId)
    fun dismiss(portId: String) = change(_pending.value - portId)

    private fun change(ids: Set<String>) = synchronized(this) {
        prefs.edit { putStringSet(PENDING, ids) }
        _pending.value = ids
    }

    private companion object { const val PENDING = "pending" }
}

/**
 * New builds of games downloaded from Steam or GOG, found by the daily library check: by job key
 * (`<port>/<asset>`), the source. Not now keeps that build from being offered again.
 */
class UpdateFlags(context: Context) {
    private val prefs = context.getSharedPreferences("game_updates", Context.MODE_PRIVATE)
    private val _flags = MutableStateFlow(read())
    val flags: StateFlow<Map<String, String>> = _flags.asStateFlow()

    private fun read() = prefs.all.filterKeys { it.startsWith(FLAG) }.mapNotNull { (k, v) ->
        (v as? String)?.substringBefore(':')?.let { k.removePrefix(FLAG) to it }
    }.toMap()

    fun mark(key: String, source: String, build: String) = synchronized(this) {
        if (prefs.getString(DISMISSED + key, null) == build) return@synchronized
        prefs.edit { putString(FLAG + key, "$source:$build") }
        _flags.value = read()
    }

    fun clear(key: String) = synchronized(this) {
        prefs.edit { remove(FLAG + key) }
        _flags.value = read()
    }

    fun dismiss(key: String) = synchronized(this) {
        val build = prefs.getString(FLAG + key, null)?.substringAfter(':')
        prefs.edit {
            remove(FLAG + key)
            if (build != null) putString(DISMISSED + key, build)
        }
        _flags.value = read()
    }

    private companion object {
        const val FLAG = "flag_"
        const val DISMISSED = "dismissed_"
    }
}
