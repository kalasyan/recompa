package io.github.kalasyan.recompa.core.download

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** How many chunks and files are fetched at the same time (Steam, GOG). */
object DownloadTuning {
    /** Chunks fetched at once, for all the files of all the jobs together. */
    const val CHUNKS = 6
    /** Files of one job written at once. */
    const val FILES = 4
}

/** Where a chunk goes in its file, and how long it is once unpacked. */
data class ChunkSpan(val offset: Long, val length: Long)

/** A source whose files come in chunks that can be fetched one by one, in any order (Steam, GOG). */
interface ChunkedFiles {
    /** The file's chunks, by offset. Throws [SourceException]. */
    fun spans(file: PlannedFile): List<ChunkSpan>

    /** The bytes of chunk [index] of [file], unpacked and checked. Throws [SourceException] or [IOException]. */
    fun fetch(file: PlannedFile, index: Int): ByteArray
}

object ChunkResume {
    /** The first chunk not fully in the first [have] bytes, and where it starts (chunks are whole or redone). */
    fun resumeAt(spans: List<ChunkSpan>, have: Long): Pair<Int, Long> {
        for ((i, c) in spans.withIndex()) if (c.offset + c.length > have) return i to c.offset
        return spans.size to (spans.lastOrNull()?.let { it.offset + it.length } ?: 0)
    }
}

/**
 * A [ByteSource] over [files] that fetches the chunks ahead, [parallel] at a time on threads shared
 * by every file it opens, and hands them out in order. The written bytes stay a prefix of the file,
 * so resuming works as with any source.
 */
class ParallelChunkSource(
    private val files: ChunkedFiles,
    private val parallel: Int = DownloadTuning.CHUNKS,
    /** Tells whether a file already written is whole, for a store without SHA-1s ([FileCheck]). */
    val check: ((PlannedFile, InputStream) -> Boolean)? = null,
) : ByteSource, Closeable {
    private val pool: ExecutorService = Executors.newFixedThreadPool(parallel) { r -> Thread(r, "chunks").apply { isDaemon = true } }

    override fun open(file: PlannedFile, offset: Long): Opened {
        val spans = files.spans(file).sortedBy { it.offset }
        val (first, start) = ChunkResume.resumeAt(spans, offset)
        return Opened(start, Ahead(file, first, spans.size), file.size ?: spans.sumOf { it.length })
    }

    override fun close() {
        pool.shutdownNow()
    }

    /** A chunk, tried again a couple of times when the network drops for a moment. */
    private fun fetchWithRetries(file: PlannedFile, index: Int): ByteArray {
        var attempt = 0
        while (true) {
            try {
                return files.fetch(file, index)
            } catch (e: IOException) {
                if (++attempt >= RETRIES || Thread.currentThread().isInterrupted) throw e
                Thread.sleep(RETRY_MS * attempt)
            }
        }
    }

    private companion object {
        const val RETRIES = 3
        const val RETRY_MS = 1_000L
    }

    private inner class Ahead(private val file: PlannedFile, first: Int, private val count: Int) : InputStream() {
        private val window = ArrayDeque<Future<ByteArray>>()
        private var nextIndex = first
        private var buffer = ByteArray(0)
        private var pos = 0

        private fun topUp() {
            while (window.size < parallel && nextIndex < count) {
                val i = nextIndex++
                window.addLast(pool.submit(Callable { fetchWithRetries(file, i) }))
            }
        }

        private fun fill(): Boolean {
            while (pos >= buffer.size) {
                topUp()
                val next = window.removeFirstOrNull() ?: return false
                buffer = try {
                    next.get()
                } catch (e: ExecutionException) {
                    when (val cause = e.cause) {
                        is SourceException -> throw cause
                        is IOException -> throw cause
                        else -> throw IOException(cause?.javaClass?.simpleName ?: "chunk")
                    }
                } catch (e: InterruptedException) {
                    throw IOException("interrupted")
                }
                pos = 0
                topUp()
            }
            return true
        }

        override fun read(): Int = if (!fill()) -1 else buffer[pos++].toInt() and 0xff

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!fill()) return -1
            val n = minOf(len, buffer.size - pos)
            System.arraycopy(buffer, pos, b, off, n)
            pos += n
            return n
        }

        override fun close() {
            window.forEach { it.cancel(true) }
            window.clear()
        }
    }
}
