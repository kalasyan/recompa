package io.github.kalasyan.recompa.core.update

import io.github.kalasyan.recompa.core.net.Servers
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A published version of Recompa itself, from version.json on Recompa's own servers. */
data class AppRelease(
    val tag: String,
    val version: String,
    val apkUrl: String,
    val size: Long?,
    val sha256: String?,
)

object AppReleases {
    const val APK_NAME = "recompa.apk"

    private val nightlyTag = Regex("""nightly-(\d+)""")

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class NightlyFile(
        val number: Int,
        val apk: String? = null,
        val size: Long? = null,
        val sha256: String? = null,
    )

    @Serializable
    private data class VersionFile(
        val version: String,
        val tag: String? = null,
        @SerialName("apk_url") val apkUrl: String,
        val size: Long? = null,
        val sha256: String? = null,
    )

    private val sha256Hex = Regex("[0-9a-f]{64}")

    /**
     * Parses version.json (`{"version": "0.4.3", "apk_url": "https://…", "size": …, "sha256": "…"}`);
     * null when it doesn't name a version and an https APK URL.
     */
    fun parseVersionFile(body: String): AppRelease? {
        val file = json.decodeFromString<VersionFile>(body)
        val version = file.version.trim().removePrefix("v")
        if (version.isEmpty() || !file.apkUrl.startsWith("https://")) return null
        return AppRelease(
            tag = file.tag ?: "v$version",
            version = version,
            apkUrl = file.apkUrl,
            size = file.size?.takeIf { it > 0 },
            sha256 = file.sha256?.lowercase()?.removePrefix("sha256:")?.takeIf { sha256Hex.matches(it) },
        )
    }

    /**
     * Parses the nightly server's latest.json
     * (`{"number": 1005, "apk": "1005.apk", "sha256": "…"}`); null when it names no build.
     */
    fun parseNightly(body: String, baseUrl: String): AppRelease? {
        val file = json.decodeFromString<NightlyFile>(body)
        if (file.number <= 0) return null
        return AppRelease(
            tag = "nightly-${file.number}",
            version = "nightly ${file.number}",
            apkUrl = Servers.url(baseUrl, "nightly/${file.number}.apk"),
            size = file.size?.takeIf { it > 0 },
            sha256 = file.sha256?.lowercase()?.removePrefix("sha256:")?.takeIf { sha256Hex.matches(it) },
        )
    }

    /** The build number of a `nightly-N` tag, or null for any other tag. */
    fun nightlyNumber(tag: String): Int? = nightlyTag.matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * True when [candidate] is a newer version than [current], comparing the numeric
     * parts (`0.10.0` > `0.9.2`). Anything after a `-` (like `-nightly.12`) is ignored.
     */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = numbers(candidate)
        val b = numbers(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun numbers(version: String) =
        version.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
}
