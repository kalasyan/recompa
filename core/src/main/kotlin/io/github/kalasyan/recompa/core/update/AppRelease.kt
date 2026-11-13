package io.github.kalasyan.recompa.core.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A published version of Recompa itself, from recompa.app's version.json or GitHub's releases API. */
data class AppRelease(
    val tag: String,
    val version: String,
    val apkUrl: String,
    val size: Long?,
    val sha256: String?,
)

object AppReleases {
    /**
     * The latest stable version, on Recompa's own servers (Cloudflare), next to the APK. Asked
     * first, in this order, so updates don't depend on GitHub; see RELEASING.md.
     */
    val VERSION_URLS = listOf(
        "https://files.recompa.app/version.json",
        "https://recompa.app/version.json",
    )

    /** GitHub's latest release, the fallback (and the only source of versions up to 0.4.2). */
    const val LATEST_URL = "https://api.github.com/repos/kalasyan/recompa/releases/latest"
    const val APK_NAME = "recompa.apk"

    /** Nightlies live in a private bucket; the feedback Worker serves them with a token. */
    const val NIGHTLY_LATEST_URL = "https://feedback.recompa.app/nightly/latest.json"
    const val NIGHTLY_APK_PREFIX = "https://feedback.recompa.app/nightly/"

    private val nightlyTag = Regex("""nightly-(\d+)""")

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GitHubRelease(
        @SerialName("tag_name") val tagName: String,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GitHubAsset> = emptyList(),
    )

    @Serializable
    private data class GitHubAsset(
        val name: String,
        @SerialName("browser_download_url") val url: String,
        val size: Long? = null,
        val digest: String? = null,
    )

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

    /** Parses the API response; null for drafts, prereleases or a release without the APK. */
    fun parse(body: String): AppRelease? {
        val release = json.decodeFromString<GitHubRelease>(body)
        if (release.draft || release.prerelease) return null
        return release.toAppRelease(release.tagName.removePrefix("v"))
    }

    /**
     * Parses the nightly server's latest.json
     * (`{"number": 1005, "apk": "1005.apk", "sha256": "…"}`); null when it names no build.
     */
    fun parseNightly(body: String): AppRelease? {
        val file = json.decodeFromString<NightlyFile>(body)
        if (file.number <= 0) return null
        return AppRelease(
            tag = "nightly-${file.number}",
            version = "nightly ${file.number}",
            apkUrl = "$NIGHTLY_APK_PREFIX${file.number}.apk",
            size = file.size?.takeIf { it > 0 },
            sha256 = file.sha256?.lowercase()?.removePrefix("sha256:")?.takeIf { sha256Hex.matches(it) },
        )
    }

    /** The build number of a `nightly-N` tag, or null for any other tag. */
    fun nightlyNumber(tag: String): Int? = nightlyTag.matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()

    private fun GitHubRelease.toAppRelease(version: String): AppRelease? {
        val apk = assets.firstOrNull { it.name == APK_NAME } ?: return null
        return AppRelease(
            tag = tagName,
            version = version,
            apkUrl = apk.url,
            size = apk.size,
            sha256 = apk.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
        )
    }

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
