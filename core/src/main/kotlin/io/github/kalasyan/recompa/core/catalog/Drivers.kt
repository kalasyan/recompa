package io.github.kalasyan.recompa.core.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A GPU driver package (a ZIP for AdrenoTools-style importers) as `index.json` publishes it.
 * Recompa only downloads it; the player imports it from their emulator. Every published
 * version can be downloaded, since an older one sometimes runs a game better.
 */
@Serializable
data class Driver(
    val id: String,
    val name: String,
    @SerialName("sort_name") val sortName: String? = null,
    val vendor: String,
    /** The GPU families it is made for: ids of [CatalogIndex.gpus]. */
    val gpus: List<String>,
    val description: String? = null,
    @SerialName("instructions_md") val instructionsMd: String? = null,
    @SerialName("min_sdk") val minSdk: Int? = null,
    val art: Art? = null,
    @SerialName("added_at") val addedAt: String? = null,
    val forks: List<DriverFork> = emptyList(),
) {
    /** Every version that can be downloaded, the newest first, across its forks. */
    val versions: List<DriverVersion>
        get() = forks.flatMap { fork ->
            listOfNotNull(fork.release).plus(fork.history).map { DriverVersion(fork.repo, it) }
        }.sortedByDescending { it.release.publishedAt.orEmpty() }

    val latest: DriverVersion? get() = versions.firstOrNull()

    /** Whether it suits a device with [family] (null: unknown, so not a no) and [sdk]. */
    fun compatibility(family: String?, sdk: Int): DriverFit = when {
        minSdk != null && sdk < minSdk -> DriverFit.NO
        family == null -> DriverFit.UNKNOWN
        family in gpus -> DriverFit.YES
        else -> DriverFit.NO
    }
}

enum class DriverFit { YES, NO, UNKNOWN }

@Serializable
data class DriverFork(
    val repo: String,
    val channel: String = "stable",
    val release: DriverRelease? = null,
    val history: List<DriverRelease> = emptyList(),
)

@Serializable
data class DriverRelease(
    val tag: String,
    val name: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val asset: DriverAsset,
)

@Serializable
data class DriverAsset(
    val name: String,
    val url: String,
    val size: Long? = null,
    val sha256: String? = null,
)

/** One downloadable version of a driver, with the repository it comes from. */
data class DriverVersion(val repo: String, val release: DriverRelease) {
    val tag: String get() = release.tag
    /** A stable key for this version among all of a driver's. */
    val key: String get() = "$repo@${release.tag}"
}

/** A GPU family: [rendererRegex] is searched in the device's GL_RENDERER. */
@Serializable
data class Gpu(
    val id: String,
    val name: String,
    @SerialName("renderer_regex") val rendererRegex: String,
) {
    companion object {
        /** The family of [renderer] among [gpus]: the first whose expression matches. */
        fun familyOf(renderer: String?, gpus: List<Gpu>): Gpu? {
            if (renderer.isNullOrBlank()) return null
            return gpus.firstOrNull { gpu -> runCatching { Regex(gpu.rendererRegex).containsMatchIn(renderer) }.getOrDefault(false) }
        }
    }
}

/** `emulators.json`: the catalog's emulators, published on their own. */
@Serializable
data class EmulatorsFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val emulators: List<Port> = emptyList(),
)

/** `drivers.json`: the catalog's drivers and GPU families, published on their own. */
@Serializable
data class DriversFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val drivers: List<Driver> = emptyList(),
    val gpus: List<Gpu> = emptyList(),
)
