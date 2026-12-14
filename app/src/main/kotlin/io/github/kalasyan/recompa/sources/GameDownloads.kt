package io.github.kalasyan.recompa.sources

import android.content.Context
import androidx.core.net.toUri
import io.github.kalasyan.recompa.core.download.ByteSource
import io.github.kalasyan.recompa.core.download.DownloadCodec
import io.github.kalasyan.recompa.core.download.DownloadJob
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.DownloadSpace
import io.github.kalasyan.recompa.core.download.DownloadState
import io.github.kalasyan.recompa.core.download.GameFileWriter
import io.github.kalasyan.recompa.core.download.LocalFileWriter
import io.github.kalasyan.recompa.core.download.SourceException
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
 * Recompa's queue for game files from the player's sources (RomM now; Steam and GOG next): each
 * job is a [DownloadPlan] written by a [GameFileWriter] (app storage or a folder the player chose),
 * two at a time, resumable, checked by hash, kept on disk so after Recompa closes it shows paused
 * with Resume. Progress shows in the "copies" notification (PcCopyService). Nothing is logged.
 */
class GameDownloads(
    private val context: Context,
    /** Gives the bytes of each source ("romm", "steam"...), or null when it isn't connected. */
    private val sources: (String) -> ByteSource?,
) {
    /** Where a job writes. */
    sealed interface Target {
        data class Dir(val path: String) : Target
        data class Tree(val uri: String, val base: String) : Target
    }

    sealed interface Status {
        data object Queued : Status
        data class Running(val bytes: Long, val total: Long?, val bytesPerSecond: Long) : Status
        data class Paused(val bytes: Long, val total: Long?) : Status
        data class NoSpace(val neededBytes: Long) : Status
        data class Failed(val reason: SourceException.Reason?, val badHash: Boolean = false) : Status
        data object Done : Status
    }

    data class Item(val plan: DownloadPlan, val target: Target, val status: Status, val spaceFactor: Int = 1) {
        val key: String get() = plan.key
        val label: String get() = plan.label
        val fileName: String get() = plan.files.firstOrNull()?.path?.substringAfterLast('/') ?: plan.label

        /** The first file on disk, for jobs written to app storage (a RomM download to prepare). */
        val firstFile: File? get() = (target as? Target.Dir)?.let { File(it.path, plan.files.first().path) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(MAX_PARALLEL)
    private val jobs = HashMap<String, Job>()
    private val stopping = HashSet<String>()
    private val root = File(context.applicationContext.noBackupFilesDir, "downloads")
    private val _items = MutableStateFlow(restore())

    val items: StateFlow<Map<String, Item>> = _items.asStateFlow()

    /** Queues [plan] into [target]; [spaceFactor] 2 leaves room to prepare the file afterwards. */
    fun start(plan: DownloadPlan, target: Target, spaceFactor: Int = 1) {
        synchronized(jobs) {
            if (jobs[plan.key]?.isActive == true) return
            stopping.remove(plan.key)
            val item = Item(plan, target, Status.Queued, spaceFactor)
            _items.update { it + (plan.key to item) }
            persist(item)
            jobs[plan.key] = scope.launch { slots.withPermit { run(plan.key) } }
        }
        PcCopyService.start(context)
    }

    fun resume(key: String) {
        val item = _items.value[key] ?: return
        start(item.plan, item.target, item.spaceFactor)
    }

    fun pause(key: String) = synchronized(jobs) { stopping += key }

    /** Stops and deletes what was downloaded for [key]. */
    fun cancel(key: String) {
        synchronized(jobs) {
            stopping += key
            jobs[key]?.cancel()
        }
        _items.value[key]?.let { item ->
            runCatching {
                val writer = writer(item.target)
                item.plan.files.forEach { f ->
                    writer.delete(f.path + DownloadJob.PART)
                    if (item.status != Status.Done) writer.delete(f.path)
                }
            }
        }
        forget(key)
    }

    /** Forgets a finished job (once its files were taken). */
    fun clear(key: String) = forget(key)

    private fun forget(key: String) {
        _items.update { it - key }
        dir(key).deleteRecursively()
    }

    private fun run(key: String) {
        val item = _items.value[key] ?: return
        val source = sources(item.plan.source) ?: return set(key, Status.Failed(SourceException.Reason.UNAUTHORIZED))
        val writer = runCatching { writer(item.target) }.getOrNull() ?: return set(key, Status.Failed(SourceException.Reason.SERVER))
        var state = readState(key)
        val missing = DownloadSpace.missing(item.plan, state, writer.freeBytes(), item.spaceFactor)
        if (missing > 0) return set(key, Status.NoSpace(missing + (writer.freeBytes() ?: 0) - DownloadSpace.MARGIN))
        val started = System.currentTimeMillis()
        var startBytes = -1L
        var last = 0L
        val job = DownloadJob(item.plan, writer, source, state, { s -> state = s; writeState(key, s) }, { bytes ->
            if (startBytes < 0) startBytes = bytes
            val now = System.currentTimeMillis()
            if (now - last >= 250) {
                last = now
                val speed = (bytes - startBytes) * 1000 / (now - started).coerceAtLeast(1)
                set(key, Status.Running(bytes, item.plan.totalBytes, speed), save = false)
            }
        }, { synchronized(jobs) { key in stopping } })
        val outcome = runCatching { job.run() }.getOrElse { DownloadJob.Outcome.Failed(SourceException.Reason.SERVER) }
        when (outcome) {
            DownloadJob.Outcome.Done -> set(key, Status.Done)
            DownloadJob.Outcome.Stopped -> if (_items.value.containsKey(key)) set(key, Status.Paused(job.doneBytes(), item.plan.totalBytes))
            // A dropped network keeps what it got, to resume.
            is DownloadJob.Outcome.Failed -> set(key,
                if (outcome.reason == SourceException.Reason.UNREACHABLE) Status.Paused(job.doneBytes(), item.plan.totalBytes)
                else Status.Failed(outcome.reason))
            is DownloadJob.Outcome.BadHash -> set(key, Status.Failed(null, badHash = true))
        }
    }

    private fun writer(target: Target): GameFileWriter = when (target) {
        is Target.Dir -> LocalFileWriter(File(target.path).apply { mkdirs() })
        is Target.Tree -> SafWriter(context, target.uri.toUri(), target.base)
    }

    private fun set(key: String, status: Status, save: Boolean = true) {
        var updated: Item? = null
        _items.update { all ->
            val item = all[key] ?: return@update all
            updated = item.copy(status = status)
            all + (key to updated!!)
        }
        if (save) updated?.let(::persist)
    }

    // ---- on disk: one folder per job with its plan, target, status and progress

    private fun dir(key: String) = File(root, key.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    private fun persist(item: Item) = runCatching {
        val d = dir(item.key).apply { mkdirs() }
        File(d, "plan.json").writeText(DownloadCodec.encodePlan(item.plan))
        val target = when (val t = item.target) {
            is Target.Dir -> JSONObject().put("dir", t.path)
            is Target.Tree -> JSONObject().put("tree", t.uri).put("base", t.base)
        }
        File(d, "job.json").writeText(target.put("factor", item.spaceFactor).put("done", item.status == Status.Done).toString())
    }

    private fun readState(key: String): DownloadState =
        runCatching { DownloadCodec.decodeState(File(dir(key), "state.json").readText()) }.getOrDefault(DownloadState())

    private fun writeState(key: String, state: DownloadState) = runCatching {
        File(dir(key).apply { mkdirs() }, "state.json").writeText(DownloadCodec.encodeState(state))
    }

    /** After Recompa restarts: finished jobs stay done, the rest come back paused. */
    private fun restore(): Map<String, Item> = root.listFiles().orEmpty().mapNotNull { d ->
        runCatching {
            val plan = DownloadCodec.decodePlan(File(d, "plan.json").readText())
            val job = JSONObject(File(d, "job.json").readText())
            val target = if (job.has("tree")) Target.Tree(job.getString("tree"), job.optString("base")) else Target.Dir(job.getString("dir"))
            val state = runCatching { DownloadCodec.decodeState(File(d, "state.json").readText()) }.getOrDefault(DownloadState())
            val bytes = plan.files.filter { it.path in state.done }.sumOf { it.size ?: 0 } + state.partial.values.sum()
            val status = if (job.optBoolean("done")) Status.Done else Status.Paused(bytes, plan.totalBytes)
            Item(plan, target, status, job.optInt("factor", 1))
        }.getOrNull()
    }.associateBy { it.key }

    private companion object {
        const val MAX_PARALLEL = 2
    }
}
