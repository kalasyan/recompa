package io.github.kalasyan.recompa.ui

import android.os.SystemClock
import androidx.compose.runtime.mutableStateMapOf
import coil3.ImageLoader
import coil3.network.HttpException
import java.io.IOException

/**
 * Image hosts that could not be reached a moment ago. Spanish ISPs block Cloudflare's addresses
 * during football matches, and SteamGridDB's CDN sits behind Cloudflare: once one of its images
 * fails to connect, every other cover goes straight to its next source instead of waiting for
 * its own timeout. A host is tried again after a while.
 */
object ArtHosts {
    private const val RETRY_AFTER_MS = 10 * 60 * 1000L

    /** Host to when it last failed. A state map, so open images reorder when it changes. */
    private val failed = mutableStateMapOf<String, Long>()

    fun host(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()

    /** A failure that means the host can't be reached, not that the image is missing. */
    fun report(url: String, error: Throwable?) {
        if (error is HttpException || error !is IOException) return
        failed[host(url)] = SystemClock.elapsedRealtime()
    }

    fun reachable(url: String) {
        if (failed.isNotEmpty()) failed.remove(host(url))
    }

    private fun isDown(url: String): Boolean {
        val at = failed[host(url)] ?: return false
        return SystemClock.elapsedRealtime() - at < RETRY_AFTER_MS
    }

    /**
     * [urls] with the ones on unreachable hosts moved to the end, unless they are already in the
     * disk cache, so a cover seen before keeps showing.
     */
    fun order(urls: List<String>, loader: ImageLoader): List<String> {
        if (urls.size < 2 || failed.isEmpty()) return urls
        val cache = loader.diskCache
        fun cached(url: String) = cache?.openSnapshot(url)?.use { true } ?: false
        val (down, up) = urls.partition { isDown(it) && !cached(it) }
        return if (down.isEmpty()) urls else up + down
    }
}
