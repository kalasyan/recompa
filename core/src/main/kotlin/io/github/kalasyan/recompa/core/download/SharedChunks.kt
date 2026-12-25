package io.github.kalasyan.recompa.core.download

import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/**
 * The last chunks fetched, up to [maxBytes], for stores where several files share a chunk (Epic
 * packs small files together): each is fetched once, also when two files ask for it at a time.
 */
class SharedChunks(private val maxBytes: Long = 32L * 1024 * 1024) {
    /** By key, the least recently used first. */
    private val chunks = LinkedHashMap<String, CompletableFuture<ByteArray>>(16, 0.75f, true)
    private var bytes = 0L

    /** The chunk [key], from [fetch] when it isn't at hand. Throws [SourceException] or [IOException]. */
    fun get(key: String, fetch: () -> ByteArray): ByteArray {
        val mine = CompletableFuture<ByteArray>()
        val other = synchronized(chunks) { chunks[key] ?: null.also { chunks[key] = mine } }
        if (other != null) {
            try {
                return other.get()
            } catch (e: ExecutionException) {
                throw (e.cause as? SourceException) ?: IOException("chunk", e.cause)
            } catch (e: InterruptedException) {
                throw IOException("interrupted")
            }
        }
        val data = try {
            fetch()
        } catch (e: Throwable) {
            // Not kept: the next one to ask tries again.
            synchronized(chunks) { chunks.remove(key) }
            mine.completeExceptionally(e)
            throw e
        }
        mine.complete(data)
        synchronized(chunks) {
            bytes += data.size
            val oldest = chunks.entries.iterator()
            while (bytes > maxBytes && oldest.hasNext()) {
                val (k, chunk) = oldest.next()
                if (k == key || !chunk.isDone) continue
                bytes -= chunk.get().size
                oldest.remove()
            }
        }
        return data
    }
}
