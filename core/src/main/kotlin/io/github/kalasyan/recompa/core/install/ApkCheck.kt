package io.github.kalasyan.recompa.core.install

import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

sealed interface ApkCheckResult {
    data object Ok : ApkCheckResult

    /** The catalog has no SHA-256 for this asset, so the download cannot be trusted. */
    data object HashUnavailable : ApkCheckResult
    data class HashMismatch(val expected: String, val actual: String) : ApkCheckResult
    data class WrongPackage(val expected: String, val actual: String) : ApkCheckResult
    data class WrongSigner(val expected: String, val actual: List<String>) : ApkCheckResult

    /** An app with the same package but another certificate is installed: Android would refuse the update. */
    data class ConflictsWithInstalled(val installedSigners: List<String>) : ApkCheckResult
}

/** Everything a downloaded APK must pass before Recompa hands it to the system installer. */
object ApkCheck {
    /**
     * With [trusted], the user chose to install the download even though it does not match
     * the catalog: hash, package and signer are not compared, but a conflict with the
     * installed app still is, since Android would refuse the update anyway.
     *
     * [release] is the release being installed, so a build of an earlier signing line is checked
     * against that line's package and signer (see [Fork.pinsFor]). [ignoreInstalledConflict] is
     * for a download prepared before uninstalling the build in the way.
     */
    fun check(
        asset: ReleaseAsset,
        actualSha256: String,
        fork: Fork,
        apkPackage: String,
        apkSigners: List<String>,
        installed: InstalledPackage?,
        entrySha256: String? = null,
        trusted: Boolean = false,
        release: Release? = fork.release,
        ignoreInstalledConflict: Boolean = false,
    ): ApkCheckResult {
        if (!trusted) {
            catalogMismatch(asset, actualSha256, fork, apkPackage, apkSigners, entrySha256, release)?.let { return it }
        }
        if (!ignoreInstalledConflict && installed != null && installed.packageName == apkPackage &&
            installed.signerSha256.isNotEmpty() &&
            installed.signerSha256.none { s -> apkSigners.any { it.equals(s, ignoreCase = true) } }
        ) {
            return ApkCheckResult.ConflictsWithInstalled(installed.signerSha256)
        }
        return ApkCheckResult.Ok
    }

    /** True for the results the user may choose to ignore with "install anyway". */
    fun canOverride(result: ApkCheckResult): Boolean = result is ApkCheckResult.HashUnavailable ||
        result is ApkCheckResult.HashMismatch || result is ApkCheckResult.WrongPackage ||
        result is ApkCheckResult.WrongSigner

    private fun catalogMismatch(
        asset: ReleaseAsset,
        actualSha256: String,
        fork: Fork,
        apkPackage: String,
        apkSigners: List<String>,
        entrySha256: String?,
        release: Release?,
    ): ApkCheckResult? {
        val expected = asset.sha256 ?: return ApkCheckResult.HashUnavailable
        if (!expected.equals(actualSha256, ignoreCase = true)) {
            return ApkCheckResult.HashMismatch(expected, actualSha256)
        }
        asset.entry?.let { entry ->
            if (!entry.sha256.equals(entrySha256, ignoreCase = true)) {
                return ApkCheckResult.HashMismatch(entry.sha256, entrySha256.orEmpty())
            }
        }
        val (packageName, signerSha256) = fork.pinsFor(release)
        packageName?.let { if (it != apkPackage) return ApkCheckResult.WrongPackage(it, apkPackage) }
        signerSha256?.let { signer ->
            if (apkSigners.none { it.equals(signer, ignoreCase = true) }) {
                return ApkCheckResult.WrongSigner(signer, apkSigners)
            }
        }
        return null
    }
}

object ZipEntries {
    /** Copies the entry at [path] of [zip] to [target]. Returns false if the ZIP has no such entry. */
    fun extract(zip: File, path: String, target: File): Boolean = ZipFile(zip).use { archive ->
        val entry = archive.getEntry(path)?.takeIf { !it.isDirectory } ?: return false
        archive.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
        true
    }
}

object Sha256 {
    fun hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    /** Hashes [input] to the end without loading it in memory. The stream is not closed. */
    fun hex(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
