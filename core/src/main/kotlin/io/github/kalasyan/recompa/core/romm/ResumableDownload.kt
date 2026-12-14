package io.github.kalasyan.recompa.core.romm

import io.github.kalasyan.recompa.core.install.DownloadResume
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import javax.net.ssl.SSLException

/**
 * A file from the player's RomM, written to a `.part` file that carries on where it stopped (a
 * Range request; RomM's nginx answers 206) or starts over when the server sends it whole (200, as
 * RomM does for a game it zips on the fly).
 */
class ResumableDownload(private val client: OkHttpClient) {
    sealed interface Outcome {
        data object Done : Outcome
        /** Stopped on purpose ([shouldStop]): the part stays for later. */
        data object Stopped : Outcome
        data class Failed(val result: RommResult<Nothing>) : Outcome
    }

    /** The size RomM says the file has (a HEAD request), or null when it doesn't say. */
    fun size(url: String, token: String): Long? = runCatching {
        client.newCall(Request.Builder().url(url).head().header("Authorization", "Bearer $token").build()).execute().use { r ->
            if (r.isSuccessful) r.header("Content-Length")?.toLongOrNull() else null
        }
    }.getOrNull()

    /**
     * Downloads [url] into [part] (resuming the bytes it has), reporting (bytes so far, total or
     * null). [shouldStop] is asked between blocks: pause or cancel.
     */
    fun download(
        url: String,
        token: String,
        part: File,
        progress: (Long, Long?) -> Unit,
        shouldStop: () -> Boolean,
    ): Outcome {
        val offset = if (part.exists()) part.length() else 0L
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").apply {
            DownloadResume.rangeHeader(offset)?.let { header("Range", it) }
        }.build()
        return try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    401 -> return Outcome.Failed(RommResult.Unauthorized)
                    403 -> return Outcome.Failed(RommResult.Forbidden)
                    404 -> return Outcome.Failed(RommResult.NotRomm)
                }
                if (!response.isSuccessful) return Outcome.Failed(RommResult.ServerError(response.code))
                val start = DownloadResume.bodyStart(response.code, response.header("Content-Range"), offset)
                    ?: return Outcome.Failed(RommResult.ServerError(response.code))
                val length = response.body?.contentLength()?.takeIf { it >= 0 }
                val total = length?.let { start + it }
                RandomAccessFile(part, "rw").use { out ->
                    out.setLength(start)
                    out.seek(start)
                    val input = response.body?.byteStream() ?: return Outcome.Failed(RommResult.ServerError(response.code))
                    val buffer = ByteArray(1 shl 16)
                    var done = start
                    progress(done, total)
                    while (true) {
                        if (shouldStop()) return Outcome.Stopped
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        progress(done, total)
                    }
                    if (total != null && done != total) return Outcome.Failed(RommResult.Unreachable)
                }
                Outcome.Done
            }
        } catch (e: SSLException) {
            Outcome.Failed(RommResult.BadCertificate)
        } catch (e: IOException) {
            Outcome.Failed(RommResult.Unreachable)
        }
    }
}
