package io.github.kalasyan.recompa.sdk

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.sdk.SdkRules
import java.security.MessageDigest

/** What Recompa reads from installed ports that use recompa-sdk, and what it sends them. */
object SdkApps {
    /** The protocol version [packageName] declares in its manifest, or null when it doesn't use the library. */
    fun declaredVersion(context: Context, packageName: String): Int? = runCatching {
        val info = context.packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
        @Suppress("DEPRECATION")
        SdkRules.declaredVersion(info.metaData?.get(SdkRules.META_DATA_VERSION))
    }.getOrNull()

    /** SHA-256 (lowercase hex) of each certificate [packageName] is signed with; empty if it isn't installed. */
    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION")
    fun signers(context: Context, packageName: String): List<String> = runCatching {
        val pm = context.packageManager
        val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
            when {
                info == null -> emptyArray()
                info.hasMultipleSigners() -> info.apkContentsSigners
                else -> info.signingCertificateHistory
            }
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
        }
        signatures.map { sig -> MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) } }
    }.getOrDefault(emptyList())

    /**
     * Adds the protocol's extras and the files kept for [port] to the intent that opens it,
     * when the installed [packageName] uses the library and is signed with the key the
     * catalog pinned for [fork]. Otherwise [intent] is returned as it was.
     */
    fun decorate(context: Context, port: Port, fork: Fork, packageName: String, intent: Intent): Intent {
        declaredVersion(context, packageName) ?: return intent
        if (!SdkRules.signerMatches(fork, signers(context, packageName))) return intent
        val files = SdkFiles(context)
        val kept = files.keptFor(port.id)
        val wanted = SdkRules.launchAssets(port, fork, kept.mapValues { it.value.sha1 }).mapNotNull { kept[it.id] }
        val (bundle, uris) = runCatching { files.bundle(wanted) }.getOrElse { android.os.Bundle() to emptyList() }
        intent.putExtra(SdkRules.EXTRA_PROTOCOL, SdkRules.PROTOCOL)
            .putExtra(SdkRules.EXTRA_PORT_ID, port.id)
            .putExtra(SdkRules.EXTRA_RECOMPA_VERSION, BuildConfig.VERSION_NAME)
            .putExtra(SdkRules.EXTRA_ASSETS, bundle)
        return files.grant(intent, uris)
    }

    /** Whether the files for [port] should be kept for the library: its installed version or its catalog release uses it. */
    fun usesSdk(context: Context, port: Port, installedPackage: String?): Boolean =
        installedPackage?.let { declaredVersion(context, it) } != null ||
            port.forks.any { (it.release?.sdk ?: 0) >= 1 }
}
