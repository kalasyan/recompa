package io.github.kalasyan.recompa.core.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * An app already on the device that the player added to the library, for those who use
 * Recompa as their games frontend (a game from the Play Store, an emulator, a PC launcher...).
 * It shows among the ports as a [Port] of type [Port.EXTERNAL_APP] (see [toPort]), so every
 * style, the search, the favourites and the filters work with it as they are.
 */
@Serializable
data class ExternalApp(
    @SerialName("package") val packageName: String,
    /** The name to show: the app's own label unless the player renamed it. */
    val name: String,
    /** The original platform it is shown under; Android unless the player picks another. */
    val platform: String = ANDROID,
    /** Local file of the cover the player picked, or null for the app's icon. */
    val cover: String? = null,
    /** Local file of the background the player picked, or null to use the cover. */
    val hero: String? = null,
    /** Local file of the app's icon, saved when it was added. */
    val icon: String? = null,
    /** When it was added, in milliseconds. */
    @SerialName("added_at") val addedAt: Long = 0,
) {
    val id: String get() = ID_PREFIX + packageName

    /** This app as a port of the library: one version, no release, nothing to install or report. */
    fun toPort(): Port = Port(
        id = id,
        name = name,
        game = name,
        originalPlatform = platform,
        type = Port.EXTERNAL_APP,
        forks = listOf(Fork(repo = "", assetPattern = "", packageName = packageName)),
        requirements = Requirements(abi = emptyList(), minSdk = 0),
        art = Art(cover = cover?.let(::fileUri), hero = hero?.let(::fileUri), icon = icon?.let(::fileUri)),
    )

    companion object {
        const val ID_PREFIX = "app:"
        const val ANDROID = "android"

        private val json = Json { ignoreUnknownKeys = true }

        /** The saved list of apps; an unreadable file reads as none. */
        fun decodeList(text: String): List<ExternalApp> =
            runCatching { json.decodeFromString(ListSerializer(serializer()), text) }.getOrDefault(emptyList())

        fun encodeList(apps: List<ExternalApp>): String = json.encodeToString(ListSerializer(serializer()), apps)

        private fun fileUri(path: String): String = if (path.contains("://")) path else "file://$path"

        /** The package of the external app with library id [id], or null when [id] is a catalog port's. */
        fun packageOf(id: String): String? = id.takeIf { it.startsWith(ID_PREFIX) }?.removePrefix(ID_PREFIX)
    }
}
