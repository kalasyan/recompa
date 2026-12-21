package io.github.kalasyan.recompa.data

import io.github.kalasyan.recompa.core.catalog.PortNotes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * A port's release notes, `notes/<port id>.json` beside each catalog server's `index.json`.
 * Asked for only when someone opens a version's notes, and kept on disk: a copy younger than
 * [MAX_AGE_MS] is used as it is, an older one only when no server answers.
 */
class PortNotesRepository(
    private val catalogUrls: List<String>,
    private val cacheDir: File,
    private val client: OkHttpClient = Http.client,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun load(portId: String): PortNotes? = withContext(Dispatchers.IO) {
        val name = "${safe(portId)}.json"
        val cached = File(cacheDir, name)
        if (cached.exists() && now() - cached.lastModified() < MAX_AGE_MS) {
            parse(cached.readText())?.let { return@withContext it }
        }
        for (url in urls(portId)) {
            val text = runCatching { download(url) }.getOrNull() ?: continue
            val parsed = parse(text) ?: continue
            runCatching { cached.apply { parentFile?.mkdirs() }.writeText(text) }
            return@withContext parsed
        }
        if (cached.exists()) parse(cached.readText()) else null
    }

    private fun parse(text: String): PortNotes? = runCatching { PortNotes.parse(text) }.getOrNull()

    private fun urls(portId: String): List<String> =
        catalogUrls.filter { it.endsWith("/index.json") }
            .map { it.removeSuffix("index.json") + "notes/" + java.net.URLEncoder.encode(portId, "UTF-8") + ".json" }
            .distinct()

    private fun download(url: String): String {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            return response.body?.string() ?: throw IOException("Empty response")
        }
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private companion object {
        const val MAX_AGE_MS = 60 * 60 * 1000L
    }
}
