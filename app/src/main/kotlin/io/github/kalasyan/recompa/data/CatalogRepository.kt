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
 * catalog still opens without a connection. Its ETag is kept beside it, so a
 * catalog that did not change is not downloaded again. The servers in
 * [catalogUrls] are tried in order, and the last good copy is used when none answers.
 */
class CatalogRepository(
    private val catalogUrls: List<String>,
    private val cacheFile: File,
    private val client: OkHttpClient = Http.client,
) {
    private val etagFile = File(cacheFile.path + ".etag")

    /** The current catalog: the copy on disk when a server says it has not changed, else a new download. */
    suspend fun load(): LoadedCatalog = withContext(Dispatchers.IO) {
        try {
            when (val fetched = downloadAny(savedEtag())) {
                is Fetch.Body -> keep(fetched)
                // A copy that can no longer be read is downloaded again.
                Fetch.NotModified -> readCache()?.copy(source = CatalogSource.NETWORK)
                    ?: keep(downloadAny(ifNoneMatch = null) as Fetch.Body)
            }
        } catch (e: IOException) {
            readCache() ?: throw e
        }
    }

    /**
     * Asks for the catalog again with [ifNoneMatch], the ETag of the catalog the caller is showing
     * (the copy on disk may be newer: the background check replaces it too). A 304 means the
     * caller's is still current; a 200 is parsed and replaces the copy on disk.
     */
    suspend fun refresh(ifNoneMatch: String?): CatalogRefreshResult = withContext(Dispatchers.IO) {
        try {
            when (val fetched = downloadAny(ifNoneMatch)) {
                Fetch.NotModified -> CatalogRefreshResult.NotModified
                is Fetch.Body -> CatalogRefreshResult.Updated(keep(fetched))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CatalogRefreshResult.Failed
        }
    }

    /** Parses a download and, only if it is a catalog, makes it the copy on disk. */
    private fun keep(fetched: Fetch.Body): LoadedCatalog {
        val index = CatalogParser.parse(fetched.body)
        save(fetched)
        return LoadedCatalog(index, CatalogSource.NETWORK, fetched.etag)
    }

    /**
     * The old ETag goes first and the new one is written last: whatever fails in between, no ETag
     * is left beside a catalog it does not describe, and the next check downloads it in full.
     */
    private fun save(fetched: Fetch.Body) = synchronized(DISK) {
        cacheFile.parentFile?.mkdirs()
        val part = File(cacheFile.path + ".part")
        try {
            part.writeText(fetched.body)
            if (etagFile.exists() && !etagFile.delete()) throw IOException("Can't replace $etagFile")
            if (!part.renameTo(cacheFile)) throw IOException("Can't replace $cacheFile")
        } finally {
            part.delete()
        }
        if (fetched.etag != null) etagFile.writeText(fetched.etag)
    }

    private fun savedEtag(): String? = synchronized(DISK) {
        if (!cacheFile.exists() || !etagFile.exists()) return null
        runCatching { etagFile.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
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
        val (text, etag) = synchronized(DISK) {
            if (!cacheFile.exists()) return null
            (runCatching { cacheFile.readText() }.getOrNull() ?: return null) to savedEtag()
        }
        return runCatching { LoadedCatalog(CatalogParser.parse(text), CatalogSource.CACHE, etag) }.getOrNull()
    }

    private sealed interface Fetch {
        data object NotModified : Fetch
        data class Body(val body: String, val etag: String?) : Fetch
    }

    private companion object {
        /** The app and the background check have their own repository over the same files. */
        val DISK = Any()
    }
}
