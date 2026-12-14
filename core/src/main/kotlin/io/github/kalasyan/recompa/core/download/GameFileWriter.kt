package io.github.kalasyan.recompa.core.download

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Where a game's files are written: a folder tree, by paths relative to its root (with `/`). An
 * existing folder or file is found without regard to case, as Windows games expect. The app has
 * one over Android's folder picker (SAF); [LocalFileWriter] is the plain-files one.
 */
interface GameFileWriter {
    /** Creates the folder [path] and its parents (or finds them, in any case). */
    fun ensureDir(path: String)

    /** A file to write at any position (chunks can come out of order); created when missing. */
    fun open(path: String): RandomWriter

    fun exists(path: String): Boolean

    /** The size of [path], or null when it isn't there. */
    fun size(path: String): Long?

    /** Renames a file in place (the `.part` to its real name), replacing what was there. */
    fun rename(from: String, to: String)

    /** Deletes a file, or a folder with everything in it. */
    fun delete(path: String)

    /** Free bytes where it writes, or null when it can't tell. */
    fun freeBytes(): Long?
}

interface RandomWriter : Closeable {
    fun write(position: Long, bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)
    fun truncate(size: Long)
    fun size(): Long
}

/** [GameFileWriter] over plain files under [root] (app storage, and the JVM tests). */
class LocalFileWriter(private val root: File) : GameFileWriter, ReadableWriter {
    /** [path] under [root], reusing the case of what already exists. */
    fun resolve(path: String): File {
        var dir = root
        for (segment in path.split('/').filter { it.isNotEmpty() }) {
            val existing = dir.listFiles()?.firstOrNull { it.name.equals(segment, ignoreCase = true) }
            dir = existing ?: File(dir, segment)
        }
        return dir
    }

    override fun ensureDir(path: String) {
        resolve(path).mkdirs()
    }

    override fun open(path: String): RandomWriter {
        val file = resolve(path)
        file.parentFile?.mkdirs()
        val raf = RandomAccessFile(file, "rw")
        return object : RandomWriter {
            override fun write(position: Long, bytes: ByteArray, offset: Int, length: Int) {
                raf.seek(position)
                raf.write(bytes, offset, length)
            }
            override fun truncate(size: Long) = raf.setLength(size)
            override fun size(): Long = raf.length()
            override fun close() = raf.close()
        }
    }

    override fun exists(path: String): Boolean = resolve(path).exists()

    override fun size(path: String): Long? = resolve(path).takeIf { it.isFile }?.length()

    override fun rename(from: String, to: String) {
        val source = resolve(from)
        val target = resolve(to)
        target.parentFile?.mkdirs()
        if (target.exists() && target != source) target.delete()
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    override fun delete(path: String) {
        resolve(path).deleteRecursively()
    }

    override fun read(path: String): java.io.InputStream = resolve(path).inputStream()

    override fun freeBytes(): Long? = generateSequence(root) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace
}
