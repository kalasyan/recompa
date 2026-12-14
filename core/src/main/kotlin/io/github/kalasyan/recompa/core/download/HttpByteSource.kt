package io.github.kalasyan.recompa.core.download

import io.github.kalasyan.recompa.core.install.DownloadResume
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Bytes over HTTP, where [PlannedFile.ref] is the URL: a Range request from the offset (206 carries
 * on, 200 starts again), with [headers] (a RomM token). Nothing here logs the URL or the headers.
 */
class HttpByteSource(private val client: OkHttpClient, private val headers: Map<String, String> = emptyMap()) : ByteSource {
    override fun open(file: PlannedFile, offset: Long): Opened {
        val request = Request.Builder().url(file.ref).apply {
            headers.forEach { (k, v) -> header(k, v) }
            DownloadResume.rangeHeader(offset)?.let { header("Range", it) }
        }.build()
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw SourceException(SourceException.Reason.UNREACHABLE)
        }
        val reason = when (response.code) {
            401, 403 -> SourceException.Reason.UNAUTHORIZED
            404, 410 -> SourceException.Reason.NOT_FOUND
            else -> if (response.isSuccessful) null else SourceException.Reason.SERVER
        }
        if (reason != null) {
            response.close()
            throw SourceException(reason)
        }
        val start = DownloadResume.bodyStart(response.code, response.header("Content-Range"), offset)
        val body = response.body
        if (start == null || body == null) {
            response.close()
            throw SourceException(SourceException.Reason.SERVER)
        }
        val length = body.contentLength().takeIf { it >= 0 }
        return Opened(start, body.byteStream(), length?.let { start + it })
    }
}

/** How much more room a plan needs, keeping a margin; 0 when it fits. */
object DownloadSpace {
    const val MARGIN: Long = 64L * 1024 * 1024

    fun missing(plan: DownloadPlan, state: DownloadState, free: Long?, factor: Int = 1): Long {
        free ?: return 0
        val left = plan.files.filter { it.path !in state.done }.sumOf { (it.size ?: 0) - (state.partial[it.path] ?: 0) }
        return (left * factor + MARGIN - free).coerceAtLeast(0)
    }
}
