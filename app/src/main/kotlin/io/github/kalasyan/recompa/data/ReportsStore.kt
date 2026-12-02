package io.github.kalasyan.recompa.data

import android.content.Context
import io.github.kalasyan.recompa.core.catalog.LiveReports
import io.github.kalasyan.recompa.core.net.Servers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * The compatibility reports and stars as they stand now, kept on the phone. They are read from
 * `reports.json` on the file hosts (a static copy the feedback Worker writes every 15 minutes),
 * and only from the Worker's `GET /reports` when no host has it: every request to the Worker
 * counts toward the free plan's daily limit, shared by every player, and /reports used to be
 * over half of it (one per app start and per port page).
 */
class ReportsStore(context: Context, private val client: OkHttpClient = Http.client) {
    private val file = File(context.filesDir, "reports/reports.json")
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The last answer kept, or null when there is none (or it can't be read). */
    fun cached(): LiveReports? =
        if (!file.exists()) null else runCatching { LiveReports.parse(file.readText()) }.getOrNull()

    /** When the kept answer was fetched (epoch ms), or 0. */
    fun fetchedAt(): Long = prefs.getLong(FETCHED_AT, 0L)

    /** Makes the next check due at [at] at the earliest, say after sending a report. */
    fun dueAt(at: Long, every: Long) {
        prefs.edit().putLong(FETCHED_AT, at - every).apply()
    }

    /** Downloads the answer: the file hosts first, then the feedback endpoints; null if none answers. */
    suspend fun fetch(files: List<String>, feedback: List<String>): LiveReports? = withContext(Dispatchers.IO) {
        val urls = files.map { Servers.url(it, FILE_NAME) } + feedback.map { Servers.url(it, "reports") }
        for (url in urls) {
            val text = try {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.isSuccessful) response.body?.string() else null
                }
            } catch (e: IOException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            } ?: continue
            val parsed = runCatching { LiveReports.parse(text) }.getOrNull() ?: continue
            runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "$FILE_NAME.tmp")
                tmp.writeText(text)
                tmp.renameTo(file)
            }
            prefs.edit().putLong(FETCHED_AT, System.currentTimeMillis()).apply()
            return@withContext parsed
        }
        null
    }

    private companion object {
        const val PREFS = "reports"
        const val FETCHED_AT = "fetched_at"
        const val FILE_NAME = "reports.json"
    }
}
