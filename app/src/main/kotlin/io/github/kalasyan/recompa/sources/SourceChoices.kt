package io.github.kalasyan.recompa.sources

import android.content.Context
import androidx.core.content.edit
import io.github.kalasyan.recompa.core.sources.PcStore

/**
 * The game folder the player took a port's file from (or confirmed among similar names), per port
 * and file, so the file's card shows it ready next time. Kept on the device only.
 */
class SourceChoices(context: Context) {
    private val prefs = context.getSharedPreferences("source_choices", Context.MODE_PRIVATE)

    /** A game folder: [docId] in the folder tree [tree] Recompa has permission for. */
    data class Choice(val tree: String, val docId: String, val title: String, val store: PcStore)

    fun get(portId: String, assetId: String): Choice? {
        val parts = prefs.getString(key(portId, assetId), null)?.split('\n') ?: return null
        if (parts.size != 4) return null
        val store = runCatching { PcStore.valueOf(parts[3]) }.getOrDefault(PcStore.OTHER)
        return Choice(parts[0], parts[1], parts[2], store)
    }

    fun set(portId: String, assetId: String, choice: Choice?) {
        prefs.edit {
            if (choice == null) remove(key(portId, assetId))
            else putString(key(portId, assetId), listOf(choice.tree, choice.docId, choice.title.replace('\n', ' '), choice.store.name).joinToString("\n"))
        }
    }

    private fun key(portId: String, assetId: String) = "gamenative/$portId/$assetId"
}
