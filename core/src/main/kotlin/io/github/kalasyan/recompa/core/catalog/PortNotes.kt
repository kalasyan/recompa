package io.github.kalasyan.recompa.core.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A port's release notes, `notes/<port id>.json` next to `index.json`. The catalog keeps them
 * apart (every app downloads the index whole) and marks the releases that have some with
 * [Release.notes]; the app only asks for this file when someone opens a version's notes.
 */
@Serializable
data class PortNotes(
    val port: String,
    /** Fork repository -> release tag -> its notes. */
    val forks: Map<String, Map<String, ReleaseNote>> = emptyMap(),
) {
    /** [tag]'s notes in [repo]; the repository is compared ignoring case, as GitHub does. */
    fun of(repo: String, tag: String): ReleaseNote? =
        (forks[repo] ?: forks.entries.firstOrNull { it.key.equals(repo, ignoreCase = true) }?.value)?.get(tag)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        fun parse(text: String): PortNotes = json.decodeFromString(serializer(), text)
    }
}

@Serializable
data class ReleaseNote(
    /** Markdown, already cleaned by the catalog: no HTML, images as links. */
    val body: String,
    /** The catalog cut long notes; the rest is on the release page. */
    val truncated: Boolean = false,
)
