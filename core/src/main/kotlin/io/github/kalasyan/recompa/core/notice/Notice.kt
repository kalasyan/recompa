package io.github.kalasyan.recompa.core.notice

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.OffsetDateTime

/** A message from Recompa's team, read from notice.json on Recompa's own servers. */
@Serializable
data class Notice(
    val id: String,
    val title: String? = null,
    val message: String,
    @SerialName("message_es") val messageEs: String? = null,
    val url: String? = null,
    val level: String = Notices.INFO,
    @SerialName("min_version") val minVersion: String? = null,
    @SerialName("max_version") val maxVersion: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
) {
    val isCritical: Boolean get() = level == Notices.CRITICAL

    /** The message in [language], falling back to English. */
    fun message(language: String): String =
        if (language.equals("es", ignoreCase = true) && !messageEs.isNullOrBlank()) messageEs else message
}

/**
 * notice.json: one optional message, next to version.json in the recompa-files bucket.
 * An empty or missing file means there is no notice.
 */
object Notices {
    const val INFO = "info"
    const val WARNING = "warning"
    const val CRITICAL = "critical"

    val LEVELS = setOf(INFO, WARNING, CRITICAL)

    /** Recompa's own servers, the same ones version.json comes from (GitHub is never asked). */
    val NOTICE_URLS = listOf(
        "https://files.recompa.app/notice.json",
        "https://recompa.app/notice.json",
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val https = Regex("^https://\\S+$")

    @Serializable
    private data class File(
        val id: String? = null,
        val title: String? = null,
        val message: String? = null,
        @SerialName("message_es") val messageEs: String? = null,
        val url: String? = null,
        val level: String? = null,
        @SerialName("min_version") val minVersion: String? = null,
        @SerialName("max_version") val maxVersion: String? = null,
        @SerialName("expires_at") val expiresAt: String? = null,
    )

    /**
     * The notice in [body], or null when the file is empty, broken, or names no id and
     * message. An unknown level counts as [INFO]; a URL that isn't https is dropped.
     */
    fun parse(body: String?): Notice? {
        if (body.isNullOrBlank()) return null
        val file = runCatching { json.decodeFromString<File>(body) }.getOrNull() ?: return null
        val id = file.id?.trim().orEmpty()
        val message = file.message?.trim().orEmpty()
        if (id.isEmpty() || message.isEmpty()) return null
        return Notice(
            id = id,
            title = file.title?.trim()?.takeIf { it.isNotEmpty() },
            message = message,
            messageEs = file.messageEs?.trim()?.takeIf { it.isNotEmpty() },
            url = file.url?.trim()?.takeIf { https.matches(it) },
            level = file.level?.trim()?.lowercase()?.takeIf { it in LEVELS } ?: INFO,
            minVersion = file.minVersion?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() },
            maxVersion = file.maxVersion?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() },
            expiresAt = file.expiresAt?.trim()?.takeIf { instant(it) != null },
        )
    }

    /** The JSON the app keeps, so a critical notice survives until its link is opened. */
    fun encode(notice: Notice): String = json.encodeToString(notice)

    /** True when [notice] has a valid expires_at that is not after [now]. */
    fun isExpired(notice: Notice, now: Instant): Boolean =
        notice.expiresAt?.let { expires -> instant(expires)?.let { !now.isBefore(it) } ?: false } ?: false

    /** Whether [notice] is meant for the installed version (both bounds included). */
    fun appliesTo(notice: Notice, appVersion: String): Boolean {
        val version = appVersion.removePrefix("v").substringBefore('-')
        notice.minVersion?.let { if (compare(version, it) < 0) return false }
        notice.maxVersion?.let { if (compare(version, it) > 0) return false }
        return true
    }

    /** Whether to show [notice] now: due for this version, not expired and not seen yet. */
    fun shouldShow(notice: Notice?, appVersion: String, now: Instant, seenIds: Set<String>): Boolean =
        notice != null && notice.id !in seenIds && appliesTo(notice, appVersion) && !isExpired(notice, now)

    /** Compares versions by their numeric parts (`0.10.0` > `0.9.2`); a `-nightly.1` is ignored. */
    fun compare(a: String, b: String): Int {
        val x = numbers(a)
        val y = numbers(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val left = x.getOrElse(i) { 0 }
            val right = y.getOrElse(i) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    private fun numbers(version: String) =
        version.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

    private fun instant(text: String): Instant? =
        runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
}
