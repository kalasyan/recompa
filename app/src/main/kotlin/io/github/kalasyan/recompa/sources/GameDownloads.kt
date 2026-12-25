package io.github.kalasyan.recompa.sources

import android.content.Context
import androidx.core.net.toUri
import io.github.kalasyan.recompa.core.download.ByteSource
import io.github.kalasyan.recompa.core.download.DownloadCodec
import io.github.kalasyan.recompa.core.download.DownloadJob
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.DownloadSpace
import io.github.kalasyan.recompa.core.download.DownloadState
import io.github.kalasyan.recompa.core.download.DownloadTuning
import io.github.kalasyan.recompa.core.download.ZipPack
import io.github.kalasyan.recompa.core.download.FileCheck
import io.github.kalasyan.recompa.core.download.GameFileWriter
import io.github.kalasyan.recompa.core.download.LocalFileWriter
import io.github.kalasyan.recompa.core.download.ParallelChunkSource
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
        /** The files are downloaded and being packed into the port's .zip. */
        data class Zipping(val bytes: Long, val total: Long?) : Status
        /** A finished download's files, being looked at again ([repair]). */
        data class Checking(val bytes: Long, val total: Long?) : Status
        data class NoSpace(val neededBytes: Long) : Status
        data class Failed(val reason: SourceException.Reason?, val badHash: Boolean = false) : Status
        data object Done : Status
    }

    data class Item(val plan: DownloadPlan, val target: Target, val status: Status, val spaceFactor: Int = 1, val zip: String? = null) {
        val key: String get() = plan.key
        val label: String get() = plan.label
        val fileName: String get() = plan.files.firstOrNull()?.path?.substringAfterLast('/') ?: plan.label

        /** The first file on disk, for jobs written to app storage (a RomM download to prepare). */
        val firstFile: File? get() = (target as? Target.Dir)?.let { File(it.path, plan.files.first().path) }

        /** The .zip the files were packed into, for a port that takes them so. */
        val zipFile: File? get() = zip?.let(::File)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(MAX_PARALLEL)
    private val jobs = HashMap<String, Job>()
    private val stopping = HashSet<String>()
    private val root = File(context.applicationContext.noBackupFilesDir, "downloads")
    private val _items = MutableStateFlow(restore())

    val items: StateFlow<Map<String, Item>> = _items.asStateFlow()

    private val _repairs = MutableStateFlow<Map<String, Repair>>(emptyMap())
    /** How the last [repair] of each job went, since Recompa was opened. */
    val repairs: StateFlow<Map<String, Repair>> = _repairs.asStateFlow()

    /** [Found.files] had to be fetched again: 0 when all were whole. */
    sealed interface Repair {
        data class Found(val files: Int) : Repair
        data object CouldNotCheck : Repair
    }

    /**
     * Queues [plan] into [target]; [spaceFactor] 2 leaves room to prepare the file afterwards, and
     * [zip] packs the files into that .zip once downloaded (then the downloaded files go).
     */
    fun start(plan: DownloadPlan, target: Target, spaceFactor: Int = 1, zip: File? = null) {
        synchronized(jobs) {
            // Resume while a pause is still settling: the new run waits for the old one to stop.
            val previous = jobs[plan.key]?.takeIf { it.isActive }
            if (previous != null && plan.key !in stopping) return
            if (previous == null) stopping.remove(plan.key)
            // Another plan under the same key (a new build): what was done of the old one doesn't count.
            if (_items.value[plan.key]?.plan?.let { it != plan } == true) File(dir(plan.key), "state.json").delete()
            val item = Item(plan, target, Status.Queued, spaceFactor, zip?.path)
            _items.update { it + (plan.key to item) }
            persist(item)
            jobs[plan.key] = scope.launch {
                if (previous != null) {
                    previous.join()
                    synchronized(jobs) { stopping.remove(plan.key) }
                    set(plan.key, Status.Queued)
                }
                slots.withPermit { run(plan.key) }
            }
        }
        PcCopyService.start(context)
    }

    fun resume(key: String) {
        val item = _items.value[key] ?: return
        start(item.plan, item.target, item.spaceFactor, item.zipFile)
    }

    /**
     * Looks at every file of a finished download and fetches again those missing or damaged. While
     * it looks, the job is still finished on disk: stopping it, or closing Recompa, changes nothing.
     */
    fun repair(key: String) {
        synchronized(jobs) {
            val item = _items.value[key] ?: return
            // Packed into a .zip, the files themselves are gone.
            if (item.status != Status.Done || item.zip != null || jobs[key]?.isActive == true) return
            stopping.remove(key)
            _repairs.update { it - key }
            set(key, Status.Checking(0, item.plan.totalBytes), save = false)
            jobs[key] = scope.launch { slots.withPermit { check(key, item) } }
        }
        PcCopyService.start(context)
    }

    /** Kept on disk while a repair fetches files, also if Recompa closes: the rest of the game is whole, so it's never deleted. */
    private fun repairMark(key: String) = File(dir(key), "repair")

    /** Whether [key]'s download is of the files a [repair] found missing or damaged. */
    fun isRepairing(key: String): Boolean = repairMark(key).exists()

    private fun check(key: String, item: Item) {
        var last = 0L
        val good = try {
            val own = (sources(item.plan.source) as? ParallelChunkSource)?.check
            // Without its hashes (signed out of GOG), the sizes alone would call a damaged file whole.
            if (own == null && item.plan.files.any { it.sha1 == null && it.version != null }) throw SourceException(SourceException.Reason.UNAUTHORIZED)
            FileCheck(item.plan, writer(item.target), own, { bytes ->
                val now = System.currentTimeMillis()
                if (now - last >= 250) {
                    last = now
                    set(key, Status.Checking(bytes, item.plan.totalBytes), save = false)
                }
            }, { synchronized(jobs) { key in stopping } }).run()
        } catch (e: Exception) {
            _repairs.update { it + (key to Repair.CouldNotCheck) }
            null
        }
        if (good == null || good.size == item.plan.files.size) {
            if (good != null) _repairs.update { it + (key to Repair.Found(0)) }
            return set(key, Status.Done, save = false)
        }
        _repairs.update { it + (key to Repair.Found(item.plan.files.size - good.size)) }
        writeState(key, DownloadState(done = good))
        repairMark(key).createNewFile()
        set(key, Status.Queued)
        run(key)
    }

    /**
     * A new build of a downloaded game: [plan] is the whole new build, and only the files not in
     * [unchanged] are fetched (the rest are already there).
     */
    fun startUpdate(plan: DownloadPlan, target: Target, unchanged: Set<String>, zip: File? = null, spaceFactor: Int = 1) {
        synchronized(jobs) { if (jobs[plan.key]?.isActive == true) return }
        _items.update { it - plan.key }
        _repairs.update { it - plan.key }
        repairMark(plan.key).delete()
        dir(plan.key).deleteRecursively()
        writeState(plan.key, DownloadState(done = unchanged))
        start(plan, target, spaceFactor, zip)
    }

    /**
     * Deletes the files of a finished job (and its .zip, and the game's own folder in the games
     * folder), and forgets it. Returns about how many bytes were freed.
     */
    fun deleteFiles(key: String, keepFolder: Boolean): Long {
        val item = _items.value[key] ?: return 0
        var freed = 0L
        runCatching {
            item.zipFile?.let { z -> if (z.exists()) { freed += z.length(); z.delete() } }
            val target = item.target
            if (item.zip == null && !keepFolder && target is Target.Tree && target.base.isNotBlank()) {
                // The game's own folder in the games folder: gone in one go, not file by file.
                freed += item.plan.totalBytes ?: 0
                SafWriter(context, target.uri.toUri(), "").delete(target.base)
            } else if (item.zip == null) {
                val writer = writer(item.target)
                item.plan.files.forEach { f ->
                    val size = writer.size(f.path)
                    if (size != null) freed += size
                    writer.delete(f.path)
                    writer.delete(f.path + DownloadJob.PART)
                }
            }
        }
        forget(key)
        return freed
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
                    if (item.status != Status.Done && item.status !is Status.Checking && !isRepairing(key)) writer.delete(f.path)
                }
            }
        }
        forget(key)
    }

    /** Forgets a finished job (once its files were taken). */
    fun clear(key: String) = forget(key)

    private fun forget(key: String) {
        _items.update { it - key }
        _repairs.update { it - key }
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
        val parallel = if (item.plan.source in CHUNKED) DownloadTuning.FILES else 1
        val job = DownloadJob(item.plan, writer, source, state, { s -> state = s; writeState(key, s) }, { bytes ->
            if (startBytes < 0) startBytes = bytes
            val now = System.currentTimeMillis()
            if (now - last >= 250) {
                last = now
                val speed = (bytes - startBytes) * 1000 / (now - started).coerceAtLeast(1)
                set(key, Status.Running(bytes, item.plan.totalBytes, speed), save = false)
            }
        }, { synchronized(jobs) { key in stopping } }, parallelFiles = parallel)
        val outcome = runCatching { job.run() }.getOrElse { DownloadJob.Outcome.Failed(SourceException.Reason.SERVER) }
        if (outcome == DownloadJob.Outcome.Done) repairMark(key).delete()
        when (outcome) {
            DownloadJob.Outcome.Done -> if (item.zip != null) pack(key, item) else set(key, Status.Done)
            DownloadJob.Outcome.Stopped -> if (_items.value.containsKey(key)) set(key, Status.Paused(job.doneBytes(), item.plan.totalBytes))
            // A dropped network keeps what it got, to resume.
            is DownloadJob.Outcome.Failed -> set(key,
                if (outcome.reason == SourceException.Reason.UNREACHABLE) Status.Paused(job.doneBytes(), item.plan.totalBytes)
                else Status.Failed(outcome.reason))
            is DownloadJob.Outcome.BadHash -> set(key, Status.Failed(null, badHash = true))
        }
    }

    /** Packs a finished job's files into its .zip, then deletes them. */
    private fun pack(key: String, item: Item) {
        val dir = File((item.target as? Target.Dir)?.path ?: return set(key, Status.Failed(SourceException.Reason.SERVER)))
        val total = item.plan.totalBytes
        var last = 0L
        val packed = runCatching {
            ZipPack.pack(dir, item.plan.files.map { it.path }, File(item.zip!!), progress = { bytes ->
                val now = System.currentTimeMillis()
                if (now - last >= 250) {
                    last = now
                    set(key, Status.Zipping(bytes, total), save = false)
                }
            }, shouldStop = { synchronized(jobs) { key in stopping } })
        }.getOrElse { false }
        if (packed) {
            dir.deleteRecursively()
            set(key, Status.Done)
        } else if (_items.value.containsKey(key)) {
            set(key, if (synchronized(jobs) { key in stopping }) Status.Paused(item.plan.totalBytes ?: 0, total) else Status.Failed(SourceException.Reason.SERVER))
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
        if (item.zip != null) target.put("zip", item.zip)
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
            Item(plan, target, status, job.optInt("factor", 1), job.optString("zip").ifEmpty { null })
        }.getOrNull()
    }.associateBy { it.key }

    private companion object {
        const val MAX_PARALLEL = 2
        /** Sources whose files come in chunks: several files at a time. */
        val CHUNKED = setOf("steam", "gog", "epic")
    }
}
