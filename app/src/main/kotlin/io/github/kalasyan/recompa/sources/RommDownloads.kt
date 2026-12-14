package io.github.kalasyan.recompa.sources

import android.content.Context
import io.github.kalasyan.recompa.core.romm.ResumableDownload
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.data.RommAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.File

/**
 * Recompa's own queue for files from the player's RomM: one per port's file, two at a time, each
 * resumable (a `.part` next to the port's other files). Paused and unfinished ones are remembered,
 * so after Recompa closes they show as paused with Resume. The progress shows in a notification
 * (see PcCopyService). Nothing here logs the URL or the token.
 */
class RommDownloads(
    private val context: Context,
    private val account: RommAccount,
    private val freeBytes: (File) -> Long?,
) {
    sealed interface Status {
        data object Queued : Status
        data class Running(val bytes: Long, val total: Long?, val bytesPerSecond: Long) : Status
        data class Paused(val bytes: Long, val total: Long?) : Status

        /** It doesn't fit: [neededBytes] are needed (twice the file, to prepare it). */
        data class NoSpace(val neededBytes: Long) : Status
        data class Failed(val why: RommResult<Nothing>) : Status

        /** On disk as [file]: the card prepares it next. */
        data class Done(val file: File) : Status
    }

    data class Item(val key: String, val label: String, val url: String, val dir: String, val assetId: String,
                    val fileName: String, val status: Status)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(MAX_PARALLEL)
    private val jobs = HashMap<String, Job>()
    private val stopping = HashSet<String>()
    private val stateFile = File(context.applicationContext.noBackupFilesDir, "romm_downloads.json")
    private val _items = MutableStateFlow(restore())

    /** Downloads by key (`<port>/<asset>`). */
    val items: StateFlow<Map<String, Item>> = _items.asStateFlow()

    /** Queues [url] (a file of the player's RomM) for [key], into [dir] as `<assetId>.romm`. */
    fun start(key: String, label: String, url: String, dir: File, assetId: String, fileName: String) {
        synchronized(jobs) {
            if (jobs[key]?.isActive == true) return
            put(Item(key, label, url, dir.path, assetId, fileName, Status.Queued))
            stopping.remove(key)
            jobs[key] = scope.launch { slots.withPermit { run(key) } }
        }
        PcCopyService.start(context)
    }

    fun resume(key: String) {
        val item = _items.value[key] ?: return
        start(item.key, item.label, item.url, File(item.dir), item.assetId, item.fileName)
    }

    fun pause(key: String) = synchronized(jobs) { stopping += key }

    /** Stops and deletes what was downloaded. */
    fun cancel(key: String) {
        synchronized(jobs) {
            stopping += key
            jobs[key]?.cancel()
        }
        _items.value[key]?.let { part(it).delete(); done(it).delete() }
        _items.update { it - key }
        save()
    }

    /** Forgets a finished one (once the card has prepared its file). */
    fun clear(key: String) {
        _items.update { it - key }
        save()
    }

    private fun part(item: Item) = File(item.dir, "${item.assetId}.romm.part")
    private fun done(item: Item) = File(item.dir, "${item.assetId}.romm")

    private fun run(key: String) {
        val item = _items.value[key] ?: return
        val connection = account.connection.value ?: return set(key, Status.Failed(RommResult.Unauthorized))
        val download = ResumableDownload(io.github.kalasyan.recompa.data.RommHttp.downloadClient)
        File(item.dir).mkdirs()
        val part = part(item)
        val size = download.size(item.url, connection.token)
        if (size != null) {
            val needed = (size - part.length()).coerceAtLeast(0) + size   // the file, and room to prepare it
            val free = freeBytes(File(item.dir))
            if (free != null && free < needed) return set(key, Status.NoSpace(size * 2))
        }
        val started = System.currentTimeMillis()
        val startBytes = part.length()
        var lastReport = 0L
        val outcome = download.download(item.url, connection.token, part, { bytes, total ->
            val now = System.currentTimeMillis()
            if (now - lastReport >= 250 || (total != null && bytes == total)) {
                lastReport = now
                val elapsed = (now - started).coerceAtLeast(1)
                set(key, Status.Running(bytes, total ?: size, (bytes - startBytes) * 1000 / elapsed))
            }
        }, { synchronized(jobs) { key in stopping } })
        when (outcome) {
            ResumableDownload.Outcome.Done -> {
                val target = done(item)
                target.delete()
                if (part.renameTo(target)) set(key, Status.Done(target)) else set(key, Status.Failed(RommResult.ServerError(0)))
            }
            ResumableDownload.Outcome.Stopped -> if (_items.value.containsKey(key)) set(key, Status.Paused(part.length(), size))
            is ResumableDownload.Outcome.Failed ->
                // A dropped network leaves what it got, to resume.
                set(key, if (outcome.result == RommResult.Unreachable) Status.Paused(part.length(), size) else Status.Failed(outcome.result))
        }
    }

    private fun put(item: Item) {
        _items.update { it + (item.key to item) }
        save()
    }

    private fun set(key: String, status: Status) {
        var persist = false
        _items.update { all ->
            val item = all[key] ?: return@update all
            persist = status !is Status.Running
            all + (key to item.copy(status = status))
        }
        if (persist) save()
    }

    private fun save() = runCatching {
        val root = JSONObject()
        _items.value.values.forEach { i ->
            root.put(i.key, JSONObject().put("label", i.label).put("url", i.url).put("dir", i.dir).put("assetId", i.assetId)
                .put("fileName", i.fileName).put("done", i.status is Status.Done))
        }
        stateFile.writeText(root.toString())
    }

    /** After Recompa restarts: unfinished downloads come back paused, finished ones done. */
    private fun restore(): Map<String, Item> = runCatching {
        val root = JSONObject(stateFile.readText())
        root.keys().asSequence().mapNotNull { k ->
            val o = root.getJSONObject(k)
            val item = Item(k, o.getString("label"), o.getString("url"), o.getString("dir"), o.getString("assetId"),
                o.getString("fileName"), Status.Queued)
            val finished = File(item.dir, "${item.assetId}.romm")
            when {
                finished.exists() -> item.copy(status = Status.Done(finished))
                o.optBoolean("done") -> null
                else -> item.copy(status = Status.Paused(part(item).length(), null))
            }
        }.associateBy { it.key }
    }.getOrDefault(emptyMap())

    private companion object {
        const val MAX_PARALLEL = 2
    }
}
