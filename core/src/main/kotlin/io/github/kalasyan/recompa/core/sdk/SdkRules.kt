package io.github.kalasyan.recompa.core.sdk

import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.CatalogIndex
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port

/**
 * What Recompa decides when it talks to a port through recompa-sdk (the library's
 * RecompaProtocol has the names). Recompa only ever sends files to a package of the
 * catalog whose installed signing certificate is the one the catalog pinned, and only
 * files that passed the hash check.
 */
object SdkRules {
    const val PROTOCOL = 1
    const val PREFIX = "io.github.kalasyan.recompa.sdk."
    const val META_DATA_VERSION = PREFIX + "VERSION"
    const val EXTRA_PROTOCOL = PREFIX + "extra.PROTOCOL"
    const val EXTRA_PORT_ID = PREFIX + "extra.PORT_ID"
    const val EXTRA_RECOMPA_VERSION = PREFIX + "extra.RECOMPA_VERSION"
    const val EXTRA_ASSETS = PREFIX + "extra.ASSETS"
    const val EXTRA_ASSET_ID = PREFIX + "extra.ASSET_ID"
    const val EXTRA_ERROR = PREFIX + "extra.ERROR"
    const val ACTION_PICK_ASSET = PREFIX + "action.PICK_ASSET"
    const val KEY_URI = "uri"
    const val KEY_NAME = "name"
    const val KEY_SHA1 = "sha1"
    const val KEY_SIZE = "size"

    /** Files bigger than this are handed over from where the player keeps them, when possible, instead of copied. */
    const val LARGE_FILE_BYTES = 512L * 1024 * 1024

    enum class Error(val code: String) {
        UNKNOWN_PORT("unknown_port"),
        SIGNER_MISMATCH("signer_mismatch"),
        UNKNOWN_ASSET("unknown_asset"),
        CANCELLED("cancelled"),
    }

    /**
     * The files a version asks for: its own when it has them, else the port's, plus, in a
     * collection, each game's files with their collection ids ([Game.collectionAssets]).
     * Manual ones have no file.
     */
    fun assetsFor(port: Port, fork: Fork): List<Asset> =
        (fork.assets.ifEmpty { port.assets } + port.games.flatMap { it.collectionAssets }).filterNot { it.manual }

    /** The port and version whose package is [packageName], or null when the catalog has none. */
    fun findByPackage(index: CatalogIndex, packageName: String): Pair<Port, Fork>? {
        for (port in index.ports) {
            for (fork in port.forks) {
                val packages = listOfNotNull(fork.packageName) + fork.formerLines.mapNotNull { it.packageName }
                if (packageName in packages) return port to fork
            }
        }
        return null
    }

    /**
     * Whether the installed app's certificates ([installed], SHA-256 hex) include the one the
     * catalog pinned for [fork]. A fork without a pinned signer never matches: Recompa cannot
     * tell who signed it.
     */
    fun signerMatches(fork: Fork, installed: List<String>): Boolean {
        val expected = fork.signerSha256?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
        return installed.any { it.lowercase().replace(":", "") == expected }
    }

    /**
     * Why a port asking for [assetId] gets nothing, or null when it may get it. [signers] are
     * the caller's installed certificates.
     */
    fun refusal(index: CatalogIndex, callerPackage: String?, signers: List<String>, assetId: String?): Refusal {
        val found = callerPackage?.let { findByPackage(index, it) } ?: return Refusal.No(Error.UNKNOWN_PORT)
        val (port, fork) = found
        if (!signerMatches(fork, signers)) return Refusal.No(Error.SIGNER_MISMATCH)
        val asset = assetsFor(port, fork).firstOrNull { it.id == assetId } ?: return Refusal.No(Error.UNKNOWN_ASSET)
        return Refusal.Allowed(port, fork, asset)
    }

    sealed interface Refusal {
        data class No(val error: Error) : Refusal
        data class Allowed(val port: Port, val fork: Fork, val asset: Asset) : Refusal
    }

    /** Whether a prepared file with [sha1] is still one the catalog accepts for [asset]. */
    fun stillAccepted(asset: Asset, sha1: String): Boolean =
        asset.accepted.any { it.sha1.equals(sha1, ignoreCase = true) }

    /**
     * The files to hand over when Recompa opens the port: each asset of the version with a
     * prepared file that is still accepted. [prepared] maps asset id -> SHA-1 of its file.
     */
    fun launchAssets(port: Port, fork: Fork, prepared: Map<String, String>): List<Asset> =
        assetsFor(port, fork).filter { asset -> prepared[asset.id]?.let { stillAccepted(asset, it) } == true }

    /** The protocol version an app's manifest meta-data declares (an int, or a string of one). */
    fun declaredVersion(value: Any?): Int? = when (value) {
        is Int -> value
        is Number -> value.toInt()
        is String -> value.trim().toIntOrNull()
        else -> null
    }?.takeIf { it >= 1 }
}
