package io.github.kalasyan.recompa.core.romm

import java.net.URI
import java.util.Locale

/** The address of a RomM server as the player types it. */
object RommUrl {
    /**
     * A clean base URL (scheme and host, maybe a port and a path, no trailing slash), or null when it
     * can't be one: a password in it (`user:pass@`), a fragment, or no host. Without a scheme it is
     * http:// (most RomM servers are on the home network).
     */
    fun normalize(input: String): String? {
        var text = input.trim().replace(Regex("\\s+"), "")
        if (text.isEmpty() || '#' in text) return null
        if (!Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(text)) text = "http://$text"
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        if (uri.rawUserInfo != null || uri.host.isNullOrEmpty() || uri.rawQuery != null) return null
        val host = uri.host.lowercase(Locale.ROOT)
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val path = uri.rawPath.orEmpty().trimEnd('/')
        return "$scheme://$host$port$path"
    }

    /** The host of a base URL, for messages ("Can't reach romm.lan"). */
    fun host(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url

    /** Whether [url] is plain http. */
    fun isCleartext(url: String): Boolean = url.startsWith("http://", ignoreCase = true)

    /**
     * Whether the host is on a private network (home LAN, Tailscale, the device itself), where plain
     * http is expected; on the internet it would send the token in the clear.
     */
    fun isPrivate(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase(Locale.ROOT)?.trim('[', ']') ?: return false
        if (host == "localhost" || PRIVATE_SUFFIXES.any { host == it.trimStart('.') || host.endsWith(it) }) return true
        if (!host.contains('.') && !host.contains(':')) return true   // a bare LAN name ("nas")
        ipv4(host)?.let { (a, b) ->
            return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 100 && b in 64..127) || (a == 169 && b == 254)
        }
        if (host.contains(':')) {
            val first = host.substringBefore(':').ifEmpty { "0" }.toIntOrNull(16) ?: return false
            return host == "::1" || (first and 0xfe00) == 0xfc00 || (first and 0xffc0) == 0xfe80
        }
        return false
    }

    private val PRIVATE_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".ts.net")

    private fun ipv4(host: String): Pair<Int, Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        if (nums.any { it !in 0..255 }) return null
        return nums[0] to nums[1]
    }

    /** A pairing code as RomM wants it: no spaces or dashes, in capitals. */
    fun normalizePairCode(code: String): String = code.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)

    /** Whether a pasted text looks like a RomM client token. */
    fun looksLikeToken(text: String): Boolean = text.trim().startsWith("rmm_") && text.trim().length > 8
}
