package io.github.kalasyan.recompa.sources

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import io.github.kalasyan.recompa.core.download.GameFileWriter
import io.github.kalasyan.recompa.core.download.RandomWriter
import io.github.kalasyan.recompa.core.download.ReadableWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * [GameFileWriter] over a folder the player chose with the system picker (SAF), inside [base] (a
 * path under the tree's root, say the game's own subfolder). Files are written at any position
 * through a "rw" file descriptor, so chunks can arrive out of order. Existing names are found
 * without regard to case. Document ids are remembered per path to keep SAF queries few.
 */
class SafWriter(private val context: Context, private val tree: Uri, private val base: String = "") : GameFileWriter, ReadableWriter {
    private val resolver get() = context.contentResolver
    private val rootId = DocumentsContract.getTreeDocumentId(tree)
    private val ids = HashMap<String, String>()
    /** Each folder's children (lowercased name → id), listed once: a game has thousands of files. */
    private val listings = HashMap<String, HashMap<String, String>>()

    private fun listing(dirId: String): HashMap<String, String> = listings.getOrPut(dirId) {
        children(dirId).associateTo(HashMap()) { (id, name) -> name.lowercase() to id }
    }

    private fun full(path: String) = listOf(base, path).flatMap { it.split('/') }.filter { it.isNotEmpty() }

    /** The document id of [segments], creating folders on the way when [create]; null when missing. */
    // Several files are written at once (Steam, GOG): folder lookups and creation go one at a time.
    @Synchronized
    private fun find(segments: List<String>, create: Boolean, lastIsFile: Boolean = false): String? {
        var id = rootId
        for ((i, name) in segments.withIndex()) {
            val key = segments.take(i + 1).joinToString("/").lowercase()
            val cached = ids[key]
            if (cached != null) { id = cached; continue }
            val parent = id
            val child = listing(parent)[name.lowercase()]
            id = child ?: if (!create) return null else {
                val isFile = lastIsFile && i == segments.lastIndex
                val mime = if (isFile) "application/octet-stream" else DocumentsContract.Document.MIME_TYPE_DIR
                val created = DocumentsContract.createDocument(resolver, uri(parent), mime, name) ?: throw IOException("cannot create")
                DocumentsContract.getDocumentId(created).also { newId ->
                    listing(parent)[name.lowercase()] = newId
                    if (!isFile) listings[newId] = HashMap()
                }
            }
            ids[key] = id
        }
        return id
    }

    private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun children(parentId: String): List<Pair<String, String>> {
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val out = mutableListOf<Pair<String, String>>()
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId), columns, null, null, null)?.use { c ->
            while (c.moveToNext()) out += c.getString(0) to (c.getString(1) ?: "")
        }
        return out
    }

    override fun ensureDir(path: String) {
        find(full(path), create = true)
    }

    override fun open(path: String): RandomWriter {
        val id = find(full(path), create = true, lastIsFile = true) ?: throw IOException("cannot create")
        val fd: ParcelFileDescriptor = resolver.openFileDescriptor(uri(id), "rw") ?: throw IOException("cannot open")
        val stream = FileOutputStream(fd.fileDescriptor)
        val channel = stream.channel
        return object : RandomWriter {
            override fun write(position: Long, bytes: ByteArray, offset: Int, length: Int) {
                val buffer = ByteBuffer.wrap(bytes, offset, length)
                var at = position
                while (buffer.hasRemaining()) at += channel.write(buffer, at)
            }
            override fun truncate(size: Long) {
                if (channel.size() > size) channel.truncate(size)
            }
            override fun size(): Long = channel.size()
            override fun close() {
                runCatching { channel.close() }
                fd.close()
            }
        }
    }

    override fun read(path: String): InputStream {
        val id = find(full(path), create = false) ?: throw IOException("missing")
        val fd = resolver.openFileDescriptor(uri(id), "r") ?: throw IOException("cannot open")
        return ParcelFileDescriptor.AutoCloseInputStream(fd)
    }

    override fun exists(path: String): Boolean = find(full(path), create = false) != null

    override fun size(path: String): Long? {
        val id = find(full(path), create = false) ?: return null
        return resolver.query(uri(id), arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }

    @Synchronized
    override fun rename(from: String, to: String) {
        val source = find(full(from), create = false) ?: throw IOException("missing")
        val target = full(to)
        val parent = find(full(from).dropLast(1), create = false)
        find(target, create = false)?.let { existing ->
            DocumentsContract.deleteDocument(resolver, uri(existing))
            ids.keys.removeAll { it == target.joinToString("/").lowercase() }
            listings[find(target.dropLast(1), create = false)]?.remove(target.last().lowercase())
        }
        val renamed = DocumentsContract.renameDocument(resolver, uri(source), target.last()) ?: throw IOException("cannot rename")
        val newId = DocumentsContract.getDocumentId(renamed)
        ids.keys.removeAll { it.startsWith(full(from).joinToString("/").lowercase()) }
        ids[target.joinToString("/").lowercase()] = newId
        parent?.let { listings[it] }?.let { l -> l.remove(full(from).last().lowercase()); l[target.last().lowercase()] = newId }
    }

    @Synchronized
    override fun delete(path: String) {
        val segments = full(path)
        val id = find(segments, create = false) ?: return
        DocumentsContract.deleteDocument(resolver, uri(id))
        find(segments.dropLast(1), create = false)?.let { listings[it]?.remove(segments.last().lowercase()) }
        listings.remove(id)
        val prefix = segments.joinToString("/").lowercase()
        ids.keys.removeAll { it == prefix || it.startsWith("$prefix/") }
    }

    override fun freeBytes(): Long? = freeBytesOf(tree)

    companion object {
        /** Free bytes on the volume of a picked folder (internal storage or an SD card). */
        fun freeBytesOf(tree: Uri): Long? = runCatching {
            val volume = DocumentsContract.getTreeDocumentId(tree).substringBefore(':')
            val dir = if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage/$volume")
            StatFs(dir.path).availableBytes
        }.getOrNull()
    }
}
