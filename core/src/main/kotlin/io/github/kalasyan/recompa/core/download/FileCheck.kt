package io.github.kalasyan.recompa.core.download

import java.io.InputStream
import java.security.MessageDigest

/**
 * Looks at the files of a finished download again: which are whole. By SHA-1 when the plan has it,
 * else by [check] (a store with its own hashes, GOG), else by size alone.
 */
class FileCheck(
    private val plan: DownloadPlan,
    private val writer: GameFileWriter,
    private val check: ((PlannedFile, InputStream) -> Boolean)? = null,
    private val progress: (Long) -> Unit = {},
    private val shouldStop: () -> Boolean = { false },
) {
    /** The paths of the whole files, or null when it was stopped. Throws [SourceException] when [check] can't tell. */
    fun run(): Set<String>? {
        val good = LinkedHashSet<String>()
        var before = 0L
        for (file in plan.files) {
            if (shouldStop()) return null
            if (isWhole(file, before) ?: return null) good += file.path
            before += file.size ?: 0
            progress(before)
        }
        return good
    }

    private fun isWhole(file: PlannedFile, before: Long): Boolean? {
        val size = writer.size(file.path) ?: return false
        if (file.size != null && size != file.size) return false
        val reader = writer as? ReadableWriter ?: return true
        // Steam gives empty files an all-zero hash: nothing to check there.
        val sha1 = file.sha1?.takeIf { s -> s.any { it != '0' } }
        if (sha1 == null && check == null) return true
        var stopped = false
        return try {
            reader.read(file.path).use { raw ->
                var read = 0L
                val input = object : InputStream() {
                    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (shouldStop()) { stopped = true; return -1 }
                        return raw.read(b, off, len).also { if (it > 0) { read += it; progress(before + read) } }
                    }
                }
                val whole = if (sha1 != null) sha1Of(input).equals(sha1, ignoreCase = true) else check!!(file, input)
                if (stopped) null else whole
            }
        } catch (e: java.io.IOException) {
            // Can't be read: as good as damaged.
            false
        }
    }

    companion object {
        private fun sha1Of(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-1")
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /** Whether [input] is exactly these chunks, one after another: (size, MD5) each. */
        fun matchesChunks(input: InputStream, chunks: List<Pair<Long, String>>): Boolean {
            val buffer = ByteArray(1 shl 16)
            for ((size, md5) in chunks) {
                val digest = MessageDigest.getInstance("MD5")
                var left = size
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n < 0) return false
                    digest.update(buffer, 0, n)
                    left -= n
                }
                if (md5.isNotEmpty() && !digest.digest().joinToString("") { "%02x".format(it) }.equals(md5, ignoreCase = true)) return false
            }
            return input.read() < 0
        }
    }
}
