package io.github.kalasyan.recompa.sources

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import io.github.kalasyan.recompa.core.sources.CopyPlan
import io.github.kalasyan.recompa.core.sources.CopyProgress
import io.github.kalasyan.recompa.core.sources.PcFilesPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Copies a PC game's files (from GameNative's folder) to where a port wants them: a folder the
 * player chose, or one .zip in Recompa's storage. It runs in Recompa's own scope, kept alive by
 * [PcCopyService], so leaving the screen doesn't stop it.
 *
 * Nothing goes half-written: files land in a `.recompa-tmp` folder (or a `.part` file) that is moved
 * into place at the end, and removed when the copy fails or is cancelled.
 */
class PcCopier(private val context: Context) {
    /** Where the files go. */
    sealed interface Target {
        /** Into the folder the player granted ([tree]), replacing files with the same names. */
        data class Folder(val tree: Uri) : Target

        /** One .zip with the files. */
        data class Zip(val file: File) : Target
    }

    sealed interface Status {
        data object Running : Status
        data object Done : Status
        data object Cancelled : Status
        data object Failed : Status

        /** It doesn't fit: [missingBytes] more are needed. */
        data class NoSpace(val missingBytes: Long) : Status
    }

    data class Copy(val key: String, val label: String, val status: Status, val progress: CopyProgress, val target: Target)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = HashMap<String, Job>()
    private val _copies = MutableStateFlow<Map<String, Copy>>(emptyMap())

    /** Copies by key (`<port>/<asset>`), running or finished, until [clear]. */
    val copies: StateFlow<Map<String, Copy>> = _copies.asStateFlow()

    /**
     * Starts copying [plan]'s files (read from [sourceTree] with [sourceIds], document ids by
     * path) to [target]. Checks the free space first. A copy already running under [key] goes on.
     */
    fun start(key: String, label: String, plan: CopyPlan, sourceTree: Uri, sourceIds: Map<String, String>, target: Target) {
        synchronized(running) {
            if (running[key]?.isActive == true) return
            val now = System.currentTimeMillis()
            val progress = CopyProgress(0, plan.items.size, 0, plan.totalBytes, now, now)
            set(Copy(key, label, Status.Running, progress, target))
            running[key] = scope.launch {
                val free = freeBytes(target)
                val missing = if (free == null) 0 else PcFilesPlan.shortfall(plan.totalBytes, free)
                if (missing > 0) {
                    set(Copy(key, label, Status.NoSpace(missing), progress, target))
                    return@launch
                }
                val status = try {
                    when (target) {
                        is Target.Folder -> toFolder(key, plan, sourceTree, sourceIds, target.tree)
                        is Target.Zip -> toZip(key, plan, sourceTree, sourceIds, target.file)
                    }
                    Status.Done
                } catch (e: kotlinx.coroutines.CancellationException) {
                    Status.Cancelled
                } catch (e: Exception) {
                    Status.Failed
                }
                _copies.update { all -> all[key]?.let { all + (key to it.copy(status = status)) } ?: all }
            }
        }
        PcCopyService.start(context)
    }

    fun cancel(key: String) {
        synchronized(running) { running[key]?.cancel() }
    }

    /** Forgets a finished copy. */
    fun clear(key: String) {
        if (_copies.value[key]?.status != Status.Running) _copies.update { it - key }
    }

    private fun set(copy: Copy) = _copies.update { it + (copy.key to copy) }

    private fun progressed(key: String, files: Int, bytes: Long) = _copies.update { all ->
        val copy = all[key] ?: return@update all
        all + (key to copy.copy(progress = copy.progress.copy(files = files, bytes = bytes, nowMs = System.currentTimeMillis())))
    }

    private suspend fun toFolder(key: String, plan: CopyPlan, source: Uri, ids: Map<String, String>, tree: Uri) {
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        childOf(tree, rootId, TMP)?.let { DocumentsContract.deleteDocument(resolver, it.second) }
        val tmp = DocumentsContract.createDocument(resolver, root, DocumentsContract.Document.MIME_TYPE_DIR, TMP)
            ?: throw IOException("cannot create the temporary folder")
        try {
            val dirs = HashMap<String, Uri>().apply { put("", tmp) }
            fun dir(path: String): Uri = dirs.getOrPut(path) {
                val parent = dir(path.substringBeforeLast('/', ""))
                DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, path.substringAfterLast('/'))
                    ?: throw IOException("cannot create a folder")
            }
            var bytes = 0L
            plan.items.forEachIndexed { index, item ->
                val parent = dir(item.target.substringBeforeLast('/', ""))
                val created = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", item.target.substringAfterLast('/'))
                    ?: throw IOException("cannot create a file")
                open(source, ids, item.source).use { input ->
                    (resolver.openOutputStream(created, "w") ?: throw IOException("cannot write")).use { output ->
                        bytes = copy(input, output, bytes) { progressed(key, index, it) }
                    }
                }
                progressed(key, index + 1, bytes)
            }
            // Into place: each top-level entry of the temporary folder replaces its namesake.
            val tmpId = DocumentsContract.getDocumentId(tmp)
            for ((name, uri) in children(tree, tmpId)) {
                childOf(tree, rootId, name)?.let { DocumentsContract.deleteDocument(resolver, it.second) }
                DocumentsContract.moveDocument(resolver, uri, tmp, root) ?: throw IOException("cannot move")
            }
            DocumentsContract.deleteDocument(resolver, tmp)
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, tmp) }
            throw e
        }
    }

    private suspend fun toZip(key: String, plan: CopyPlan, source: Uri, ids: Map<String, String>, file: File) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        try {
            var bytes = 0L
            ZipOutputStream(part.outputStream().buffered()).use { zip ->
                plan.items.forEachIndexed { index, item ->
                    zip.putNextEntry(ZipEntry(item.target))
                    open(source, ids, item.source).use { input -> bytes = copy(input, zip, bytes) { progressed(key, index, it) } }
                    zip.closeEntry()
                    progressed(key, index + 1, bytes)
                }
            }
            if (file.exists()) file.delete()
            if (!part.renameTo(file)) throw IOException("cannot rename")
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    private fun open(tree: Uri, ids: Map<String, String>, path: String): InputStream {
        val id = ids[path] ?: throw IOException("file gone")
        return context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))
            ?: throw IOException("cannot read")
    }

    /** Copies one file, telling how many bytes the whole copy has done now and then. */
    private suspend fun copy(input: InputStream, output: OutputStream, before: Long, report: (Long) -> Unit): Long {
        val buffer = ByteArray(1 shl 16)
        var total = before
        var lastReport = 0L
        while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            total += n
            val now = System.currentTimeMillis()
            if (now - lastReport > REPORT_MS) {
                report(total)
                lastReport = now
            }
        }
        return total
    }

    private fun children(tree: Uri, parentId: String): List<Pair<String, Uri>> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val out = mutableListOf<Pair<String, Uri>>()
        context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) out += c.getString(1) to DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
        }
        return out
    }

    private fun childOf(tree: Uri, parentId: String, name: String) =
        children(tree, parentId).firstOrNull { it.first.equals(name, ignoreCase = true) }

    /** Free bytes where [target] writes, or null when Recompa can't tell. */
    private fun freeBytes(target: Target): Long? = runCatching {
        when (target) {
            is Target.Zip -> {
                val existing = generateSequence(target.file) { it.parentFile }.first { it.exists() }
                StatFs(existing.path).availableBytes
            }
            is Target.Folder -> {
                val volume = DocumentsContract.getTreeDocumentId(target.tree).substringBefore(':')
                val dir = if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage/$volume")
                StatFs(dir.path).availableBytes
            }
        }
    }.getOrNull()

    private companion object {
        const val TMP = ".recompa-tmp"
        const val REPORT_MS = 250L
    }
}
