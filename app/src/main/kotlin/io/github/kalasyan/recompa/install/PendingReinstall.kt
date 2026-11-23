package io.github.kalasyan.recompa.install

import android.content.Context

/**
 * An install waiting for the build in the way to be uninstalled: the newer APK was downloaded
 * (and verified, when [apkPath] is set) before the uninstall, so coming back only has to install it.
 */
data class PendingReinstall(
    val portId: String,
    val repo: String,
    val tag: String,
    /** The verified APK on disk, or null when it has to be downloaded again (the older flow). */
    val apkPath: String?,
    val trusted: Boolean,
    val createdAt: Long,
    /** When the user came back without uninstalling; the APK is kept an hour for another try. */
    val cancelledAt: Long? = null,
)

/** The installs waiting for an uninstall, kept on disk so they survive the app being killed. */
class PendingReinstalls(context: Context) {
    private val prefs = context.getSharedPreferences("pending_reinstall", Context.MODE_PRIVATE)

    fun get(portId: String): PendingReinstall? {
        val repo = prefs.getString("$portId.repo", null) ?: return null
        return PendingReinstall(
            portId = portId,
            repo = repo,
            tag = prefs.getString("$portId.tag", null).orEmpty(),
            apkPath = prefs.getString("$portId.apk", null),
            trusted = prefs.getBoolean("$portId.trusted", false),
            createdAt = prefs.getLong("$portId.created", 0L),
            cancelledAt = prefs.getLong("$portId.cancelled", 0L).takeIf { it > 0L },
        )
    }

    fun put(pending: PendingReinstall) {
        prefs.edit()
            .putString("${pending.portId}.repo", pending.repo)
            .putString("${pending.portId}.tag", pending.tag)
            .putString("${pending.portId}.apk", pending.apkPath)
            .putBoolean("${pending.portId}.trusted", pending.trusted)
            .putLong("${pending.portId}.created", pending.createdAt)
            .putLong("${pending.portId}.cancelled", pending.cancelledAt ?: 0L)
            .apply()
    }

    /** Removes and returns the pending one, so the caller can delete its APK. */
    fun remove(portId: String): PendingReinstall? {
        val pending = get(portId) ?: return null
        prefs.edit()
            .remove("$portId.repo")
            .remove("$portId.tag")
            .remove("$portId.apk")
            .remove("$portId.trusted")
            .remove("$portId.created")
            .remove("$portId.cancelled")
            .apply()
        return pending
    }
}
