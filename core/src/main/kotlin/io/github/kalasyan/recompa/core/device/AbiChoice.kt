package io.github.kalasyan.recompa.core.device

import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset

/**
 * Picks, when a release publishes one APK per architecture, the one the device can run.
 * The catalog also publishes each APK's `abis`; older catalogs and release names are guessed.
 */
object AbiChoice {
    // The same rules the catalog uses when it reads an asset name (tools/catalog/build_index.py).
    private val NAME_ABIS = listOf(
        Regex("arm64|aarch64|arm-?v8|v8a", RegexOption.IGNORE_CASE) to listOf("arm64-v8a"),
        Regex("armeabi|armv7|arm-?v7|v7a|arm32|(?<![a-z0-9])arm(?![a-z0-9])", RegexOption.IGNORE_CASE)
            to listOf("armeabi-v7a"),
        Regex("x86[_-]?64|x64|amd64", RegexOption.IGNORE_CASE) to listOf("x86_64"),
        Regex("(?<![a-z0-9])x86(?![a-z0-9])|i[36]86", RegexOption.IGNORE_CASE) to listOf("x86"),
    )

    /** The ABIs an asset name suggests; `[]` for a universal APK, null when the name says nothing. */
    fun guessFromName(name: String): List<String>? {
        if (name.contains("universal", ignoreCase = true)) return emptyList()
        return NAME_ABIS.firstOrNull { (regex, _) -> regex.containsMatchIn(name) }?.second
    }

    /** The APK's ABIs: what the catalog says, else what its name suggests; null when unknown. */
    fun abisOf(asset: ReleaseAsset): List<String>? = asset.abis ?: guessFromName(asset.name)

    /**
     * The APK of [this] release for a device with [deviceAbis] (in the system's order of
     * preference): the first one that supports the preferred ABI, else one without native
     * code, else the main asset. A release without variants always returns its main asset.
     *
     * When no APK says it has the preferred ABI but one says nothing at all (a name without
     * an architecture, like `GDroid-0.1.31.apk` next to `GDroid-0.1.31-armv7.apk`), that one
     * is taken before falling back to a less preferred ABI: on a 64-bit device the plain
     * build is almost always the 64-bit one, and a 32-bit APK fails on 64-bit-only devices.
     */
    fun assetFor(release: Release, deviceAbis: List<String>): ReleaseAsset {
        if (release.variants.isEmpty()) return release.asset
        for ((i, abi) in deviceAbis.withIndex()) {
            release.allAssets.firstOrNull { abisOf(it)?.contains(abi) == true }?.let { return it }
            if (i == 0) release.allAssets.firstOrNull { abisOf(it) == null }?.let { return it }
        }
        release.allAssets.firstOrNull { abisOf(it)?.isEmpty() == true }?.let { return it }
        return release.asset
    }

    /**
     * Every ABI the release has an APK for, for checking compatibility. Null when it cannot
     * be known: no variants and the main APK's ABIs are not published.
     */
    fun supportedAbis(release: Release): Set<String>? {
        val known = release.allAssets.map(::abisOf)
        if (release.variants.isEmpty() && known.any { it == null }) return null
        return known.filterNotNull().flatten().toSet()
    }
}
