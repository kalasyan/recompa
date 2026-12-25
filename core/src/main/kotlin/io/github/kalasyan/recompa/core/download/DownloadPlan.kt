package io.github.kalasyan.recompa.core.download

import kotlinx.serialization.Serializable
import java.io.InputStream

/**
 * What to download for a port's file, from one source: the files (path, size, expected hash) and,
 * for each, an opaque [PlannedFile.ref] its source turns into bytes (a RomM URL, a Steam chunk
 * list, a GOG link). The same plan is kept on disk to carry on after Recompa closes.
 */
@Serializable
data class DownloadPlan(
    /** `<port>/<asset>`: one job per port's file. */
    val key: String,
    /** The source that gives the bytes: "romm", "steam", "gog", "epic". */
    val source: String,
    /** What the notification and the card call it. */
    val label: String,
    val files: List<PlannedFile>,
    /** What the file is called where it comes from (a RomM ROM's own name), when it is one file. */
    val sourceName: String? = null,
) {
    /** Total bytes, when every file says its size. */
    val totalBytes: Long? get() = if (files.all { it.size != null }) files.sumOf { it.size ?: 0 } else null
}

@Serializable
data class PlannedFile(
    /** Where it goes, relative to the job's folder. */
    val path: String,
    val size: Long? = null,
    /** SHA-1 to check it against when finished, or null. */
    val sha1: String? = null,
    /** What the source needs to give its bytes. */
    val ref: String,
    /** What tells this file's content apart when there is no SHA-1 (GOG: its chunks' MD5s), to find changed files. */
    val version: String? = null,
)

/** Where a job stands, kept on disk next to the plan: the files finished and the bytes of the one under way. */
@Serializable
data class DownloadState(
    val done: Set<String> = emptySet(),
    /** Bytes already in each unfinished file's `.part`. */
    val partial: Map<String, Long> = emptyMap(),
)

/** Gives the bytes of a planned file, from [offset] when it can (else from 0: then [Opened.start] is 0). */
fun interface ByteSource {
    fun open(file: PlannedFile, offset: Long): Opened
}

/** An opened download: its bytes from [start], and the file's total size when known. */
class Opened(val start: Long, val input: InputStream, val total: Long? = null) : java.io.Closeable {
    override fun close() = input.close()
}

/** Thrown by a [ByteSource] when the source refuses (token turned down, gone, no network...). */
class SourceException(val reason: Reason, message: String? = null) : Exception(message) {
    enum class Reason { UNREACHABLE, UNAUTHORIZED, NOT_FOUND, SERVER }
}

/** Plans and states as text, to keep them on disk (the app has no JSON serializer of its own). */
object DownloadCodec {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun encodePlan(plan: DownloadPlan): String = json.encodeToString(DownloadPlan.serializer(), plan)
    fun decodePlan(text: String): DownloadPlan = json.decodeFromString(DownloadPlan.serializer(), text)
    fun encodeState(state: DownloadState): String = json.encodeToString(DownloadState.serializer(), state)
    fun decodeState(text: String): DownloadState = json.decodeFromString(DownloadState.serializer(), text)
}
