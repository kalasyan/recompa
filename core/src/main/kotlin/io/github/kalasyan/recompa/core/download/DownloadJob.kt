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
) {
    sealed interface Outcome {
        data object Done : Outcome
        data object Stopped : Outcome
        data class Failed(val reason: SourceException.Reason) : Outcome
        /** A file came out with another hash: it was deleted. */
        data class BadHash(val path: String) : Outcome
    }

    /** Bytes done so far: finished files and the partial ones. */
    fun doneBytes(): Long = plan.files.filter { it.path in state.done }.sumOf { it.size ?: 0 } + state.partial.values.sum()

    fun run(): Outcome {
        for (file in plan.files) {
            if (file.path in state.done && writer.exists(file.path)) continue
            val outcome = runFile(file)
            if (outcome != null) return outcome
        }
        return Outcome.Done
    }

    private fun runFile(file: PlannedFile): Outcome? {
        val part = file.path + PART
        val have = if (writer.exists(part)) writer.size(part) ?: 0 else 0
        val offset = minOf(have, state.partial[file.path] ?: have)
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
                    if (shouldStop()) {
                        state = state.copy(partial = state.partial + (file.path to position))
                        save(state)
                        return Outcome.Stopped
                    }
                    val n = try {
                        o.input.read(buffer)
                    } catch (e: java.io.IOException) {
                        state = state.copy(partial = state.partial + (file.path to position))
                        save(state)
                        return Outcome.Failed(SourceException.Reason.UNREACHABLE)
                    }
                    if (n < 0) break
                    out.write(position, buffer, 0, n)
                    position += n
                    state = state.copy(partial = state.partial + (file.path to position))
                    progress(doneBytes())
                    if (position - lastSave >= SAVE_EVERY) {
                        lastSave = position
                        save(state)
                    }
                }
                val expected = file.size ?: o.total
                if (expected != null && position != expected) {
                    save(state)
                    return Outcome.Failed(SourceException.Reason.UNREACHABLE)
                }
            }
        }
        if (file.sha1 != null && !sha1Of(part).equals(file.sha1, ignoreCase = true)) {
            writer.delete(part)
            state = state.copy(partial = state.partial - file.path)
            save(state)
            return Outcome.BadHash(file.path)
        }
        writer.rename(part, file.path)
        state = DownloadState(done = state.done + file.path, partial = state.partial - file.path)
        save(state)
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
