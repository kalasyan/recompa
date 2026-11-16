package io.github.kalasyan.recompa.core.net

import java.net.URI

/** Where a port's file comes from, so the app can say it and explain GitHub's failures. */
object DownloadHosts {
    /** The host of [url] (`github.com`), or null when there isn't a readable one. */
    fun host(url: String): String? =
        runCatching { URI(url).host }.getOrNull()?.lowercase()?.takeIf { it.isNotEmpty() }

    /** True for GitHub's release hosts: github.com and objects.githubusercontent.com. */
    fun isGitHub(url: String): Boolean {
        val host = host(url) ?: return false
        return host == "github.com" || host.endsWith(".github.com") || host == "objects.githubusercontent.com"
    }
}
