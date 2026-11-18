package io.github.kalasyan.recompa.data

import io.github.kalasyan.recompa.core.catalog.CatalogIndex
import io.github.kalasyan.recompa.core.catalog.CatalogParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Where a loaded catalog came from. */
enum class CatalogSource { NETWORK, CACHE }

data class LoadedCatalog(
    val index: CatalogIndex,
    val source: CatalogSource,
    /** The ETag of the downloaded `index.json`, to ask for it again only when it changed. */
    val etag: String? = null,
)

/** What a foreground refresh did. Failures are silent: the app keeps the catalog it has. */
sealed interface CatalogRefreshResult {
    data object NotModified : CatalogRefreshResult
    data class Updated(val catalog: LoadedCatalog) : CatalogRefreshResult
    data object Failed : CatalogRefreshResult
}

/**
 * Downloads `index.json` and keeps the last good copy in [cacheFile], so the
 * catalog still opens without a connection. The servers in [catalogUrls] are
 * tried in order, and the last good copy is used when none answers.
 */
class CatalogRepository(
    private val catalogUrls: List<String>,
    private val cacheFile: File,
    private val client: OkHttpClient = Http.client,
) {
    suspend fun load(): LoadedCatalog = withContext(Dispatchers.IO) {
        try {
            val fetched = downloadAny(ifNoneMatch = null) as Fetch.Body
            val index = CatalogParser.parse(fetched.body)
            save(fetched.body)
            LoadedCatalog(index, CatalogSource.NETWORK, fetched.etag)
        } catch (e: IOException) {
            readCache() ?: throw e
        }
    }

    /**
     * Asks for the catalog again with [ifNoneMatch] (the ETag of the last good download).
     * A 304 means the copy on disk is still current; a 200 is parsed and replaces it.
     */
    suspend fun refresh(ifNoneMatch: String?): CatalogRefreshResult = withContext(Dispatchers.IO) {
        try {
            when (val fetched = downloadAny(ifNoneMatch)) {
                Fetch.NotModified -> CatalogRefreshResult.NotModified
                is Fetch.Body -> {
                    val index = CatalogParser.parse(fetched.body)
                    save(fetched.body)
                    CatalogRefreshResult.Updated(LoadedCatalog(index, CatalogSource.NETWORK, fetched.etag))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CatalogRefreshResult.Failed
        }
    }

    private fun save(text: String) {
        cacheFile.parentFile?.mkdirs()
        cacheFile.writeText(text)
    }

    private fun downloadAny(ifNoneMatch: String?): Fetch {
        var failure: IOException? = null
        for (url in catalogUrls) {
            try {
                return download(url, ifNoneMatch)
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure ?: IOException("No catalog server")
    }

    private fun download(url: String, ifNoneMatch: String?): Fetch {
        val request = Request.Builder()
            .url(url)
            .apply { if (ifNoneMatch != null) header("If-None-Match", ifNoneMatch) }
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 304) return Fetch.NotModified
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            val body = response.body?.string() ?: throw IOException("Empty catalog response")
            return Fetch.Body(body, response.header("ETag"))
        }
    }

    private fun readCache(): LoadedCatalog? {
        if (!cacheFile.exists()) return null
        return runCatching { LoadedCatalog(CatalogParser.parse(cacheFile.readText()), CatalogSource.CACHE) }
            .getOrNull()
    }

    private sealed interface Fetch {
        data object NotModified : Fetch
        data class Body(val body: String, val etag: String?) : Fetch
    }
}
