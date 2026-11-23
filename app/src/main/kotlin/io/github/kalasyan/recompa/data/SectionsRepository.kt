package io.github.kalasyan.recompa.data

import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.catalog.DriversFile
import io.github.kalasyan.recompa.core.catalog.EmulatorsFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** The emulators and drivers, from their own files; empty when neither was ever loaded. */
data class Sections(val emulators: EmulatorsFile? = null, val drivers: DriversFile? = null)

/**
 * Loads `emulators.json` and `drivers.json`, which the catalog publishes apart from
 * `index.json` (so a new driver needs no new ports catalog). Each one is fetched from the
 * catalog's servers, next to their `index.json`, and kept on disk: a section that can't be
 * fetched keeps its last copy, and never holds the ports back.
 */
class SectionsRepository(
    private val catalogUrls: List<String>,
    private val cacheDir: File,
    private val client: OkHttpClient = Http.client,
) {
    /** What was cached on disk, for the first frame. */
    fun cached(): Sections = Sections(
        read(EMULATORS)?.let { runCatching { CatalogParser.parseEmulators(it) }.getOrNull() },
        read(DRIVERS)?.let { runCatching { CatalogParser.parseDrivers(it) }.getOrNull() },
    )

    /** Fetches both files; each keeps its cached copy when its download or parse fails. */
    suspend fun load(previous: Sections): Sections = withContext(Dispatchers.IO) {
        coroutineScope {
            val emulators = async { fetch(EMULATORS) { CatalogParser.parseEmulators(it) } }
            val drivers = async { fetch(DRIVERS) { CatalogParser.parseDrivers(it) } }
            Sections(emulators.await() ?: previous.emulators, drivers.await() ?: previous.drivers)
        }
    }

    private fun <T> fetch(name: String, parse: (String) -> T): T? {
        for (url in urls(name)) {
            val text = runCatching { download(url) }.getOrNull() ?: continue
            val parsed = runCatching { parse(text) }.getOrNull() ?: continue
            runCatching { File(cacheDir, name).apply { parentFile?.mkdirs() }.writeText(text) }
            return parsed
        }
        return null
    }

    /** Each catalog server's `index.json` with [name] beside it, then the files host. */
    private fun urls(name: String): List<String> =
        (catalogUrls.filter { it.endsWith("/index.json") }.map { it.removeSuffix("index.json") + name } +
            "https://files.recompa.app/$name").distinct()

    private fun download(url: String): String {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            return response.body?.string() ?: throw IOException("Empty response")
        }
    }

    private fun read(name: String): String? = File(cacheDir, name).takeIf { it.exists() }?.readText()

    private companion object {
        const val EMULATORS = "emulators.json"
        const val DRIVERS = "drivers.json"
    }
}
