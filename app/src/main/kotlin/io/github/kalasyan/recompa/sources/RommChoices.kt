package io.github.kalasyan.recompa.sources

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * Which game of the player's RomM each port's file comes from: what they chose, or what Recompa
 * found by hash after installing the port ([Choice.suggested]). Kept in the no-backup folder, never
 * sent anywhere. Also remembers the ports whose suggestion the player put off ("Not now").
 */
class RommChoices(context: Context) {
    data class Choice(
        val romId: Long,
        val fileId: Long?,
        val name: String,
        val fileName: String,
        val sizeBytes: Long,
        val sha1: String? = null,
        val suggested: Boolean = false,
        /** The catalog's label of the accepted file it matched, for the suggestion's text. */
        val acceptedLabel: String? = null,
    )

    private val file = File(context.applicationContext.noBackupFilesDir, "romm_choices.json")
    private val _choices = MutableStateFlow(read())
    val choices: StateFlow<Map<String, Choice>> = _choices.asStateFlow()
    private val dismissed = MutableStateFlow(readDismissed())

    fun get(portId: String, assetId: String): Choice? = _choices.value[key(portId, assetId)]

    fun set(portId: String, assetId: String, choice: Choice?) = synchronized(this) {
        val k = key(portId, assetId)
        _choices.value = if (choice == null) _choices.value - k else _choices.value + (k to choice)
        write()
    }

    /** "Not now": the suggestion of [portId] isn't shown again. */
    fun dismiss(portId: String) = synchronized(this) {
        dismissed.value = dismissed.value + portId
        _choices.value = _choices.value.filterNot { (k, c) -> c.suggested && k.startsWith("$portId/") }
        write()
    }

    fun isDismissed(portId: String): Boolean = portId in dismissed.value

    private fun key(portId: String, assetId: String) = "$portId/$assetId"

    private fun read(): Map<String, Choice> = runCatching {
        val root = JSONObject(file.readText()).getJSONObject("choices")
        root.keys().asSequence().associateWith { k ->
            val o = root.getJSONObject(k)
            Choice(
                romId = o.getLong("romId"),
                fileId = if (o.isNull("fileId")) null else o.getLong("fileId"),
                name = o.getString("name"),
                fileName = o.getString("fileName"),
                sizeBytes = o.optLong("sizeBytes"),
                sha1 = o.optString("sha1").ifEmpty { null },
                suggested = o.optBoolean("suggested"),
                acceptedLabel = o.optString("acceptedLabel").ifEmpty { null },
            )
        }
    }.getOrDefault(emptyMap())

    private fun readDismissed(): Set<String> = runCatching {
        val a = JSONObject(file.readText()).getJSONArray("dismissed")
        (0 until a.length()).map { a.getString(it) }.toSet()
    }.getOrDefault(emptySet())

    private fun write() {
        val root = JSONObject()
        _choices.value.forEach { (k, c) ->
            root.put(k, JSONObject().put("romId", c.romId).put("fileId", c.fileId ?: JSONObject.NULL).put("name", c.name)
                .put("fileName", c.fileName).put("sizeBytes", c.sizeBytes).put("sha1", c.sha1 ?: "")
                .put("suggested", c.suggested).put("acceptedLabel", c.acceptedLabel ?: ""))
        }
        file.writeText(JSONObject().put("choices", root).put("dismissed", org.json.JSONArray(dismissed.value.toList())).toString())
    }
}
