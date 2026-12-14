package io.github.kalasyan.recompa.core.download

import java.security.MessageDigest

/**
 * Runs one [DownloadPlan]: each file into `<path>.part` (carrying on from the bytes it has), checked
 * against its SHA-1 when given, then renamed to its real name. [save] is called with the state
 * often enough to resume after Recompa closes; [shouldStop] is asked between blocks.
 */
class DownloadJob(
    private val plan: DownloadPlan,
    private val writer: GameFileWriter,
    private val source: ByteSource,
    private var state: DownloadState,
    private val save: (DownloadState) -> Unit,
    private val progress: (Long) -> Unit,
    private val shouldStop: () -> Boolean,
    /** How many files are written at the same time (a chunked source also fetches chunks in parallel). */
    private val parallelFiles: Int = 1,
) {
    sealed interface Outcome {
        data object Done : Outcome
        data object Stopped : Outcome
        data class Failed(val reason: SourceException.Reason) : Outcome
        /** A file came out with another hash: it was deleted. */
        data class BadHash(val path: String) : Outcome
    }

    private val lock = Any()
    /** Set by the first file that fails: the others stop where they are. */
    private val firstEnd = java.util.concurrent.atomic.AtomicReference<Outcome?>(null)

    /** Bytes done so far: finished files and the partial ones. */
    fun doneBytes(): Long = synchronized(lock) {
        plan.files.filter { it.path in state.done }.sumOf { it.size ?: 0 } + state.partial.values.sum()
    }

    private fun update(saveNow: Boolean, change: (DownloadState) -> DownloadState) {
        synchronized(lock) {
            state = change(state)
            if (saveNow) save(state)
        }
    }

    private fun stopping() = shouldStop() || firstEnd.get() != null

    fun run(): Outcome {
        val todo = plan.files.filter { !(it.path in synchronized(lock) { state.done } && writer.exists(it.path)) }
        val workers = minOf(parallelFiles, todo.size)
        if (workers <= 1) {
            for (file in todo) runFile(file)?.let { return it }
            return Outcome.Done
        }
        val next = java.util.concurrent.atomic.AtomicInteger(0)
        val threads = (1..workers).map {
            Thread {
                while (firstEnd.get() == null) {
                    val i = next.getAndIncrement()
                    if (i >= todo.size) break
                    val outcome = try {
                        runFile(todo[i])
                    } catch (e: Exception) {
                        Outcome.Failed(SourceException.Reason.SERVER)
                    }
                    if (outcome != null) firstEnd.compareAndSet(null, outcome)
                }
            }.apply { isDaemon = true; start() }
        }
        threads.forEach { it.join() }
        return firstEnd.get() ?: Outcome.Done
    }

    private fun runFile(file: PlannedFile): Outcome? {
        val part = file.path + PART
        val have = if (writer.exists(part)) writer.size(part) ?: 0 else 0
        val offset = minOf(have, synchronized(lock) { state.partial[file.path] } ?: have)
        val opened = try {
            source.open(file, offset)
        } catch (e: SourceException) {
            return Outcome.Failed(e.reason)
        }
        var lastSave = 0L
        opened.use { o ->
            writer.open(part).use { out ->
                out.truncate(o.start)
                var position = o.start
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    if (stopping()) {
                        update(true) { it.copy(partial = it.partial + (file.path to position)) }
                        return Outcome.Stopped
                    }
                    val n = try {
                        o.input.read(buffer)
                    } catch (e: SourceException) {
                        update(true) { it.copy(partial = it.partial + (file.path to position)) }
                        return Outcome.Failed(e.reason)
                    } catch (e: java.io.IOException) {
                        update(true) { it.copy(partial = it.partial + (file.path to position)) }
                        return Outcome.Failed(SourceException.Reason.UNREACHABLE)
                    }
                    if (n < 0) break
                    out.write(position, buffer, 0, n)
                    position += n
                    val now = position
                    val saveNow = now - lastSave >= SAVE_EVERY
                    if (saveNow) lastSave = now
                    update(saveNow) { it.copy(partial = it.partial + (file.path to now)) }
                    progress(doneBytes())
                }
                val expected = file.size ?: o.total
                if (expected != null && position != expected) {
                    update(true) { it }
                    return Outcome.Failed(SourceException.Reason.UNREACHABLE)
                }
            }
        }
        // Steam gives empty files an all-zero hash: nothing to check there.
        if (file.sha1 != null && file.sha1.any { it != '0' } && !sha1Of(part).equals(file.sha1, ignoreCase = true)) {
            writer.delete(part)
            update(true) { it.copy(partial = it.partial - file.path) }
            return Outcome.BadHash(file.path)
        }
        writer.rename(part, file.path)
        update(true) { DownloadState(done = it.done + file.path, partial = it.partial - file.path) }
        return null
    }

    private fun sha1Of(path: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val size = writer.size(path) ?: 0
        readAll(path, size) { bytes, n -> digest.update(bytes, 0, n) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readAll(path: String, size: Long, block: (ByteArray, Int) -> Unit) {
        val reader = writer as? ReadableWriter ?: error("this writer can't read files back to check them")
        reader.read(path).use { input ->
            val buffer = ByteArray(1 shl 16)
            var left = size
            while (left > 0) {
                val n = input.read(buffer)
                if (n < 0) break
                block(buffer, n)
                left -= n
            }
        }
    }

    companion object {
        const val PART = ".part"
        private const val SAVE_EVERY = 4L * 1024 * 1024
    }
}

/** A writer that can also read its files back (to check their hash). */
interface ReadableWriter {
    fun read(path: String): java.io.InputStream
}
