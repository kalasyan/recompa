package io.github.kalasyan.recompa.install

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import io.github.kalasyan.recompa.core.install.ApkCheck
import io.github.kalasyan.recompa.core.install.ApkCheckResult
import io.github.kalasyan.recompa.core.install.DownloadResume
import io.github.kalasyan.recompa.core.install.InstalledRelease
import io.github.kalasyan.recompa.core.install.PortStatus
import io.github.kalasyan.recompa.core.install.PortStatusResolver
import io.github.kalasyan.recompa.core.install.Sha256
import io.github.kalasyan.recompa.core.install.ZipEntries
import io.github.kalasyan.recompa.core.net.DownloadHosts
import io.github.kalasyan.recompa.core.net.Servers
import io.github.kalasyan.recompa.core.device.AbiChoice
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.data.DownloadStorage
import io.github.kalasyan.recompa.data.NightlyToken
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.data.StorageChoice
import io.github.kalasyan.recompa.data.Http
import io.github.kalasyan.recompa.data.UserPrefs
import io.github.kalasyan.recompa.sdk.SdkApps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

sealed interface InstallPhase {
    data object Idle : InstallPhase
    data class Downloading(val progress: Float?) : InstallPhase

    /** The user paused the download; the bytes so far stay on disk until it resumes or is cancelled. */
    data class Paused(val progress: Float?) : InstallPhase
    data object Verifying : InstallPhase
    data object Installing : InstallPhase
    data object AwaitingUser : InstallPhase
    data object NeedsPermission : InstallPhase

    /** The new APK is downloaded and verified, waiting for the build in the way to be uninstalled. */
    data class ReadyToReplace(val tag: String) : InstallPhase
    data class Failed(val error: InstallError) : InstallPhase
}

sealed interface InstallError {
    data object Network : InstallError
    /** GitHub did not answer: the port's APK lives in its author's release there. */
    data object GitHub : InstallError
    data object InvalidApk : InstallError
    data class Check(val result: ApkCheckResult) : InstallError

    /** The system refused the install, for example because of developer verification. */
    data class Blocked(val message: String?) : InstallError
    data class Aborted(val message: String? = null) : InstallError
    data class Conflict(val message: String?) : InstallError
    data class Incompatible(val message: String?) : InstallError

    /** The release is older than the installed build: Android only accepts it after an uninstall. */
    data object Downgrade : InstallError
    data object Storage : InstallError
    /** Not enough free space to download and install: [needed] and [available] bytes. */
    data class NoSpace(val needed: Long, val available: Long, val onSdCard: Boolean = false) : InstallError
    data class Other(val message: String?) : InstallError
}

/** An installed app the user can pick as a port. */
data class LinkCandidate(val label: String, val packageName: String)

/** An installed version of a port with a newer release. */
data class PendingUpdate(val port: Port, val fork: Fork)

/**
 * Downloads, verifies and installs ports with PackageInstaller sessions, and reports
 * what is installed. One install runs per port at a time.
 */
class InstallManager(
    private val context: Context,
    private val storage: DownloadStorage,
    /** Where each port downloads, internal memory or the SD card (Settings, or the port's page). */
    private val storageFor: (String) -> StorageChoice,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val records = InstallRecords(context)
    private val client = Http.client
    private val pending = mutableMapOf<String, InstallRecord>()
    private val labels = ConcurrentHashMap<String, String>()

    /** What each port is installing, so a paused download can resume with the same release. */
    private val requests = ConcurrentHashMap<String, InstallRequest>()

    /** The last install of each port, so a failed one can be retried with "install anyway" or after an uninstall. */
    private val lastRequests = ConcurrentHashMap<String, InstallRequest>()

    /** Installs that wait for the user to uninstall the port's current build, kept on disk. */
    private val pendingReinstalls = PendingReinstalls(context)

    /** Ports whose uninstaller was opened, to tell a cancelled one from a page shown again. */
    private val uninstallLaunched = ConcurrentHashMap<String, Boolean>()
    private val jobs = ConcurrentHashMap<String, Job>()

    /** The system's session and confirmation of each port that waits for the player to accept it. */
    private val confirmations = ConcurrentHashMap<String, Confirmation>()

    /** Sessions the player cancelled here: their result, which comes later, is not the port's any more. */
    private val abandoned: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    private val calls = ConcurrentHashMap<String, Call>()

    private val _phases = MutableStateFlow<Map<String, InstallPhase>>(emptyMap())
    val phases: StateFlow<Map<String, InstallPhase>> = _phases.asStateFlow()

    /** Bumped whenever installed packages may have changed, so screens recompute statuses. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** The port whose uninstall was cancelled, for the UI to say that nothing was uninstalled. */
    private val _reinstallCancelled = MutableStateFlow<String?>(null)
    val reinstallCancelled: StateFlow<String?> = _reinstallCancelled.asStateFlow()

    fun clearReinstallCancelled() {
        _reinstallCancelled.value = null
    }

    fun refresh() = _revision.update { it + 1 }

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesSettingsIntent(): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /**
     * What Recompa recorded installing as [fork] of [port], under the port's id or one it had
     * before a merge. A link made before players could pick a version names no fork: it is
     * the one the app recommended then, the catalog's first with a release.
     */
    private fun record(port: Port, fork: Fork): InstallRecord? {
        // A collection's APK may have been recorded under one of its games' pages (see Port.recordIds).
        for (id in port.recordIds) records.get(id, fork.repo)?.let { return it }
        return records.legacy(port.id)?.takeIf { it.repo.isEmpty() && fork == port.versions.firstOrNull() }
    }

    private fun forget(port: Port, fork: Fork) {
        for (id in port.recordIds) records.remove(id, fork.repo)
    }

    /**
     * Rebuilds the install records that are missing for versions already on the device, for
     * example after Recompa was uninstalled to switch between stable and nightly builds.
     * Without a record every such port looks out of date. The release is found by the hash of
     * the installed APK, or by its version name. Each package is only looked at once per
     * version, so a port that matches no release is not hashed again on every launch.
     */
    suspend fun recoverRecords(ports: List<Port>) = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val checked = context.getSharedPreferences(RECOVERY_PREFS, Context.MODE_PRIVATE)
        var recovered = false
        for (port in ports) {
            if (port.id == SELF_ID || phaseOf(port.id) !in IDLE_PHASES) continue
            // A package already recorded for one version is not another version's.
            val known = port.forks.mapNotNull { record(port, it)?.packageName }.toMutableSet()
            val hashes = mutableMapOf<String, String?>()
            for (fork in port.forks) {
                if (record(port, fork) != null) continue
                val pkg = fork.packageName?.takeIf { it !in known } ?: continue
                val info = pm.packageInfoOrNull(pkg) ?: continue
                val stamp = "${info.versionCodeCompat}:${info.lastUpdateTime}:${fork.release?.tag}"
                val key = "${port.id}@${fork.repo}.$pkg"
                if (checked.getString(key, null) == stamp) continue
                val signers = info.signerSha256()
                val signed = fork.signerSha256?.let { signer -> signers.any { it.equals(signer, ignoreCase = true) } } ?: true
                if (signed) {
                    val apkSha = hashes.getOrPut(pkg) {
                        info.applicationInfo?.sourceDir?.let { path ->
                            try {
                                File(path).inputStream().use { Sha256.hex(it) }
                            } catch (e: IOException) {
                                null
                            }
                        }
                    }
                    val release = InstalledRelease.find(fork, apkSha, info.versionName)
                    if (release != null) {
                        records.put(port.id, InstallRecord(pkg, release.tag, fork.repo))
                        known += pkg
                        recovered = true
                    }
                }
                checked.edit().putString(key, stamp).apply()
            }
        }
        if (recovered) refresh()
    }

    /** The package [fork] is installed as, from what Recompa installed or from the catalog. */
    fun packageName(port: Port, fork: Fork): String? {
        val record = record(port, fork)?.packageName
        val candidates = listOfNotNull(record, fork.packageName) + fork.formerLines.mapNotNull { it.packageName }
        return candidates.firstOrNull(::isInstalled) ?: record ?: fork.packageName
    }

    /** The package of the version of [port] that is installed, else of the recommended one. */
    fun packageName(port: Port): String? =
        (installedFork(port) ?: port.recommendedFork)?.let { packageName(port, it) }

    /** Whether [fork], one version of [port], is installed and up to date. */
    fun status(port: Port, fork: Fork): PortStatus {
        val record = record(port, fork)
        val pkg = (listOfNotNull(record?.packageName, fork.packageName) +
            fork.formerLines.mapNotNull { it.packageName }).firstOrNull(::isInstalled)
        if (record != null && !isInstalled(record.packageName)) forget(port, fork)
        val installed = pkg?.let { context.packageManager.packageInfoOrNull(it)?.toInstalledPackage() }
            ?: return PortStatus.NotInstalled
        val claimedBy = port.forks.firstOrNull { it.repo != fork.repo && record(port, it)?.packageName == pkg }
        val tag = record?.takeIf { it.packageName == pkg }?.tag?.takeIf { it.isNotEmpty() }
        return PortStatusResolver.resolve(fork, port.forks, installed, tag, claimedBy)
    }

    /**
     * The port as a whole, for the library: an update when an installed version has one, else
     * installed when any version is.
     */
    fun status(port: Port): PortStatus {
        val statuses = port.forks.map { status(port, it) }
        return statuses.firstOrNull { it is PortStatus.UpdateAvailable }
            ?: statuses.firstOrNull { it is PortStatus.SignatureChanged || it is PortStatus.PackageChanged }
            ?: statuses.firstOrNull { it == PortStatus.UpToDate }
            ?: statuses.firstOrNull { it == PortStatus.UnknownSigner }
            ?: PortStatus.NotInstalled
    }

    /** The versions of [port] on the device. */
    fun installedForks(port: Port): List<Fork> = port.forks.filter { status(port, it).installed }

    /** The version of [port] on the device (the first one, if several are). */
    fun installedFork(port: Port): Fork? = port.forks.firstOrNull { status(port, it).installed }

    /** The release tag Recompa installed as [fork], or null when it did not install it. */
    fun installedTag(port: Port, fork: Fork): String? = record(port, fork)?.tag?.takeIf { it.isNotEmpty() }

    /** True when the user chose to stay on an earlier release of [fork]. */
    fun isHeld(port: Port, fork: Fork): Boolean = record(port, fork)?.held == true

    /** Stops badges and notifications for a version the player chose to skip (a signature change). */
    fun hold(port: Port, fork: Fork) {
        val pkg = packageName(port, fork) ?: return
        records.put(port.id, InstallRecord(pkg, record(port, fork)?.tag.orEmpty(), fork.repo, held = true))
        refresh()
    }

    /** Installed versions with an update that "update all" would install: not held on an earlier release. */
    fun pendingUpdates(ports: List<Port>): List<PendingUpdate> = ports
        .filter { it.id != SELF_ID }
        .flatMap { port ->
            port.forks
                .filter { status(port, it) is PortStatus.UpdateAvailable && !isHeld(port, it) }
                .map { PendingUpdate(port, it) }
        }

    /**
     * Installed versions whose author changed signing keys: they need an uninstall (or side by
     * side) instead of an update. Held ones are left out of notifications and badges.
     */
    fun signatureBreaks(ports: List<Port>): List<PendingUpdate> = ports
        .filter { it.id != SELF_ID }
        .flatMap { port ->
            port.forks
                .filter {
                    val status = status(port, it)
                    (status is PortStatus.SignatureChanged || status is PortStatus.PackageChanged) &&
                        !isHeld(port, it)
                }
                .map { PendingUpdate(port, it) }
        }

    private val _updatingAll = MutableStateFlow(false)
    val updatingAll: StateFlow<Boolean> = _updatingAll.asStateFlow()

    /**
     * Updates the installed versions of [ports] one after another, so at most one confirmation
     * shows at a time. A port that fails is skipped; its error stays on its page.
     */
    fun updateAll(ports: List<Port>) {
        if (_updatingAll.value) return
        val queue = pendingUpdates(ports)
        if (queue.isEmpty()) return
        if (!canInstall()) {
            setPhase(queue.first().port.id, InstallPhase.NeedsPermission)
            return
        }
        _updatingAll.value = true
        scope.launch {
            try {
                for ((port, fork) in queue) {
                    install(port, fork)
                    // A paused port waits for the user; the others go on.
                    phases.first { phase ->
                        phase[port.id].let { it == null || it in IDLE_PHASES || it is InstallPhase.Failed || it is InstallPhase.Paused }
                    }
                }
            } finally {
                _updatingAll.value = false
            }
        }
    }

    /**
     * Apps the user can link to a port by hand: those with a launcher icon, which are the ones
     * Recompa can see, without system apps or Recompa itself.
     */
    fun linkCandidates(): List<LinkCandidate> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.launcherActivities(launcher)
            .mapNotNull { it.activityInfo?.applicationInfo }
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .map { LinkCandidate(it.loadLabel(pm).toString(), it.packageName) }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * The version of [port] that [packageName] looks like a build of: same package (when the
     * catalog knows it) and signed with the same certificate. Only then can Recompa update it
     * in place. Null when it matches none.
     */
    fun matchingFork(port: Port, packageName: String): Fork? {
        val installed = context.packageManager.packageInfoOrNull(packageName)?.toInstalledPackage() ?: return null
        return port.forks.firstOrNull { fork ->
            val signer = fork.signerSha256 ?: return@firstOrNull false
            (fork.packageName == null || fork.packageName == packageName) &&
                installed.signerSha256.any { it.equals(signer, ignoreCase = true) }
        }
    }

    /** Treats [packageName], installed outside Recompa, as version [fork] of this port from now on. */
    fun link(port: Port, fork: Fork, packageName: String) {
        records.put(port.id, InstallRecord(packageName, tag = "", repo = fork.repo, linked = true))
        refresh()
    }

    fun unlink(port: Port, fork: Fork) {
        forget(port, fork)
        refresh()
    }

    /** True when the user picked the installed app by hand, rather than Recompa installing it. */
    fun isLinked(port: Port, fork: Fork): Boolean {
        val record = record(port, fork) ?: return false
        return record.linked && isInstalled(record.packageName)
    }

    /**
     * Opens the installed version. A port that uses recompa-sdk (and is signed with the key the
     * catalog pinned) also gets the files Recompa kept for it (see SdkApps.decorate).
     */
    fun launchIntent(port: Port, fork: Fork): Intent? {
        val pkg = packageName(port, fork) ?: return null
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return null
        return SdkApps.decorate(context, port, fork, pkg, intent)
    }

    fun uninstallIntent(port: Port, fork: Fork): Intent? =
        packageName(port, fork)?.let { Intent(Intent.ACTION_DELETE, Uri.parse("package:$it")) }

    /** The system's page of the installed app, where players clear its data or cache. */
    fun appInfoIntent(port: Port, fork: Fork): Intent? =
        packageName(port, fork)?.let { Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$it")) }

    /**
     * Bytes of the installed app's APK files. Its data and cache are left out: Android only
     * shows them to apps with usage access, which Recompa does not ask for (see [appInfoIntent]).
     */
    fun installedSize(port: Port, fork: Fork): Long? {
        val pkg = packageName(port, fork) ?: return null
        val info = runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return null
        val apks = listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()
        return apks.sumOf { File(it).length() }.takeIf { it > 0 }
    }

    fun dismiss(portId: String) {
        uninstallLaunched.remove(portId)
        pendingReinstalls.remove(portId)?.apkPath?.let { File(it).delete() }
        setPhase(portId, InstallPhase.Idle)
    }

    /**
     * Retries the failed install of [portId] without comparing the download with the catalog:
     * the user chose to trust it, for example when the developer replaced the file of a release.
     */
    fun installAnyway(portId: String) {
        val request = lastRequests[portId] ?: return
        install(request.port, request.fork, request.release, trusted = true, prepareOnly = request.prepareOnly)
    }

    /** The release whose install failed last, for the guided flow that fixes a signing change. */
    fun failedRelease(portId: String): Release? = lastRequests[portId]?.release

    /**
     * For a build Android only installs once the current one is gone (another signer, or an
     * older version): returns the system uninstall screen and remembers the install, which
     * [resumeReinstall] starts when the port is no longer on the device.
     */
    fun uninstallToReinstall(port: Port): Intent? {
        val request = lastRequests[port.id] ?: return null
        // The build in the way is in the package the picked version installs as.
        val intent = uninstallIntent(port, request.fork) ?: return null
        val kept = pendingReinstalls.get(port.id)
            ?.takeIf { it.repo == request.fork.repo && it.tag == request.release.tag }?.apkPath
        pendingReinstalls.put(PendingReinstall(port.id, request.fork.repo, request.release.tag, kept,
            request.trusted, System.currentTimeMillis()))
        uninstallLaunched[port.id] = true
        return intent
    }

    /**
     * The uninstall screen for a replacement prepared with [prepareReplacement]: the APK is already
     * on disk, so [resumeReinstall] installs it when the port is gone.
     */
    fun uninstallToReplace(port: Port): Intent? {
        val pending = pendingReinstalls.get(port.id) ?: return null
        val fork = port.forks.firstOrNull { it.repo == pending.repo } ?: return null
        val intent = uninstallIntent(port, fork) ?: return null
        uninstallLaunched[port.id] = true
        return intent
    }

    /** Starts the install that waited for an uninstall, once [port] is not installed any more. */
    fun resumeReinstall(port: Port) {
        val pending = pendingReinstall(port) ?: return
        val fork = port.forks.firstOrNull { it.repo == pending.repo }
        if (fork == null) {
            pendingReinstalls.remove(port.id)?.apkPath?.let { File(it).delete() }
            return
        }
        if (status(port, fork) != PortStatus.NotInstalled) {
            // Only a return from the uninstaller says the user cancelled it.
            if (uninstallLaunched.remove(port.id) == true && phaseOf(port.id) is InstallPhase.ReadyToReplace) {
                pendingReinstalls.put(pending.copy(cancelledAt = System.currentTimeMillis()))
                setPhase(port.id, InstallPhase.Idle)
                _reinstallCancelled.value = port.id
            }
            return
        }
        uninstallLaunched.remove(port.id)
        pendingReinstalls.remove(port.id)
        val release = fork.allReleases.firstOrNull { it.tag == pending.tag } ?: fork.release ?: return
        val apk = pending.apkPath?.let(::File)?.takeIf { it.exists() }
        if (apk != null) installPrepared(port, fork, release, apk, pending.trusted)
        else install(port, fork, release, pending.trusted)
    }

    /**
     * The install waiting for [port], when there is one; a pending one older than a day whose
     * build is still installed is forgotten, with its APK.
     */
    fun pendingReinstall(port: Port): PendingReinstall? {
        val pending = pendingReinstalls.get(port.id) ?: return null
        val fork = port.forks.firstOrNull { it.repo == pending.repo }
        val installed = fork != null && packageName(port, fork)?.let(::isInstalled) == true
        val now = System.currentTimeMillis()
        val expired = installed && (pending.cancelledAt?.let { now - it > HOUR_MS }
            ?: (now - pending.createdAt > DAY_MS))
        if (fork == null || expired) {
            pendingReinstalls.remove(port.id)?.apkPath?.let { File(it).delete() }
            return null
        }
        return pending
    }

    /** True while an install waits for the user to uninstall [portId]. */
    fun awaitsUninstall(portId: String): Boolean = pendingReinstalls.get(portId) != null

    /** Stops [portId]'s download and keeps what it got so far, to carry on later with [resume]. */
    fun pause(portId: String) {
        // Set before cancelling, so the download that stops does not report a network error.
        // Only while downloading: once the file is complete, the install goes on.
        var paused = false
        _phases.update { phases ->
            val phase = phases[portId]
            paused = phase is InstallPhase.Downloading
            if (phase is InstallPhase.Downloading) phases + (portId to InstallPhase.Paused(phase.progress)) else phases
        }
        if (!paused) return
        calls.remove(portId)?.cancel()
        jobs[portId]?.cancel()
        DownloadService.notifyPaused(context, portId, label(portId))
    }

    /** Carries on a paused download from where it stopped. */
    fun resume(portId: String) {
        if (phaseOf(portId) !is InstallPhase.Paused) return
        val request = requests[portId] ?: return
        install(request.port, request.fork, request.release, request.trusted, request.prepareOnly)
    }

    /** Drops a paused download and the bytes it got. */
    fun cancelDownload(portId: String) {
        if (phaseOf(portId) !is InstallPhase.Paused) return
        DownloadService.cancelPaused(context, portId)
        val dir = dirOf(portId)
        requests.remove(portId)
        listOf(apkFile(dir, portId), zipFile(dir, portId)).forEach { discard(it) }
        setPhase(portId, InstallPhase.Idle)
    }

    /** The port's name, for notifications about an install in progress. */
    fun label(portId: String): String = labels[portId] ?: portId

    /**
     * Downloads and verifies the APK for [release] without installing it, so a signing-line
     * change can ask to uninstall the current build first. [resumeReinstall] then installs it.
     */
    fun prepareReplacement(port: Port, fork: Fork, release: Release? = fork.release) {
        install(port, fork, release, prepareOnly = true)
    }

    /**
     * Installs [release] of [fork], the fork's latest by default. Installing an earlier
     * release marks the port as held, so "update all" does not undo the user's choice.
     */
    fun install(port: Port, fork: Fork, release: Release? = fork.release, trusted: Boolean = false,
                prepareOnly: Boolean = false) {
        release ?: return
        val current = phaseOf(port.id)
        if (current !is InstallPhase.Failed && current !is InstallPhase.Paused && current !in IDLE_PHASES) return
        if (!canInstall()) {
            setPhase(port.id, InstallPhase.NeedsPermission)
            return
        }
        // The APK for this device: a release may publish one per architecture.
        val asset = AbiChoice.assetFor(release, AndroidDevice.profile(context).supportedAbis)
        // A paused download resumes where its bytes are, but only for the same file.
        val paused = requests[port.id]?.takeIf { current is InstallPhase.Paused }
        val dir = paused?.dir ?: downloadDir(port.id)
        val restart = paused != null && paused.asset.name != asset.name
        if (restart) listOf(apkFile(dir, port.id), zipFile(dir, port.id)).forEach { discard(it) }
        noSpace(asset, dir, port.id)?.let {
            setPhase(port.id, InstallPhase.Failed(it))
            return
        }
        val held = release.tag != fork.release?.tag
        // Set before the download starts, so callers waiting on the phase see the install begin.
        val progress = if (restart) null else (current as? InstallPhase.Paused)?.progress
        setPhase(port.id, InstallPhase.Downloading(progress))
        labels[port.id] = port.name
        val request = InstallRequest(port, fork, release, trusted, dir, asset, prepareOnly)
        requests[port.id] = request
        lastRequests[port.id] = request
        uninstallLaunched.remove(port.id)
        pendingReinstalls.remove(port.id)?.apkPath?.let { File(it).delete() }
        DownloadService.cancelPaused(context, port.id)
        DownloadService.start(context)
        // A download paused a moment ago may still be closing its file.
        val previous = jobs[port.id]
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                previous?.join()
                val entry = asset.entry
                val apk = apkFile(dir, port.id)
                val downloaded = download(port.id, asset, if (entry != null) zipFile(dir, port.id) else apk)
                if (port.id == SELF_ID) countUpdateDownload()
                // A pause that came as the last bytes arrived wins: the file stays for resume.
                if (!startVerifying(port.id)) return@launch
                val (sha, entrySha, info) = withContext(Dispatchers.IO) {
                    val sha = downloaded.inputStream().use { Sha256.hex(it) }
                    var entrySha: String? = null
                    if (entry != null) {
                        // Some ports only publish a ZIP; the catalog names the APK inside it.
                        apk.delete()
                        val found = (trusted || sha.equals(asset.sha256, ignoreCase = true)) &&
                            ZipEntries.extract(downloaded, entry.path, apk)
                        downloaded.delete()
                        if (found) entrySha = apk.inputStream().use { Sha256.hex(it) }
                    }
                    val info = if (apk.exists()) context.packageManager.archiveInfo(apk.absolutePath) else null
                    Triple(sha, entrySha, info)
                }
                val expected = asset.sha256
                if (!trusted && (expected == null || !expected.equals(sha, ignoreCase = true))) {
                    val result = if (expected == null) ApkCheckResult.HashUnavailable else ApkCheckResult.HashMismatch(expected, sha)
                    fail(port.id, InstallError.Check(result), apk)
                    return@launch
                }
                if (info == null) {
                    fail(port.id, InstallError.InvalidApk, apk)
                    return@launch
                }
                val installedInfo = context.packageManager.packageInfoOrNull(info.packageName)
                val installed = installedInfo?.toInstalledPackage()
                val check = ApkCheck.check(asset, sha, fork, info.packageName, info.signerSha256(), installed, entrySha,
                    trusted, release, ignoreInstalledConflict = prepareOnly)
                if (check != ApkCheckResult.Ok) {
                    fail(port.id, InstallError.Check(check), apk)
                    return@launch
                }
                if (!prepareOnly && installedInfo != null && info.versionCodeCompat < installedInfo.versionCodeCompat) {
                    fail(port.id, InstallError.Downgrade, apk)
                    return@launch
                }
                if (prepareOnly) {
                    pendingReinstalls.put(PendingReinstall(port.id, fork.repo, release.tag, apk.absolutePath,
                        trusted, System.currentTimeMillis()))
                    setPhase(port.id, InstallPhase.ReadyToReplace(release.tag))
                    return@launch
                }
                setPhase(port.id, InstallPhase.Installing)
                synchronized(pending) { pending[port.id] = InstallRecord(info.packageName, release.tag, fork.repo, held) }
                withContext(Dispatchers.IO) { commitSession(port.id, info.packageName, apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // Cancelling the request on pause ends the download with an IOException too.
                if (phaseOf(port.id) !is InstallPhase.Paused) {
                    val error = if (DownloadHosts.isGitHub(asset.url)) InstallError.GitHub else InstallError.Network
                    setPhase(port.id, InstallPhase.Failed(error))
                }
            } catch (e: Exception) {
                setPhase(port.id, InstallPhase.Failed(InstallError.Other(e.message)))
            } finally {
                jobs.remove(port.id, job)
                if (phaseOf(port.id) !is InstallPhase.Paused) requests.remove(port.id, request)
            }
        }
        jobs[port.id] = job
        job.start()
    }

    internal fun onAwaitingUser(portId: String, sessionId: Int, confirm: Intent?) {
        if (confirm != null) confirmations[portId] = Confirmation(sessionId, confirm)
        setPhase(portId, InstallPhase.AwaitingUser)
    }

    /** True when [sessionId] was cancelled with [cancelConfirmation], so its result is ignored. */
    internal fun isAbandoned(sessionId: Int): Boolean = sessionId in abandoned

    /**
     * The system's confirmation of [portId] again: some phones close it on a touch outside, or
     * never show it, and report nothing, so the install would wait for ever.
     */
    fun confirmationIntent(portId: String): Intent? = confirmations[portId]?.intent?.let(::Intent)

    /** Gives up on an install that waits for the system's confirmation. */
    fun cancelConfirmation(portId: String) {
        if (phaseOf(portId) != InstallPhase.AwaitingUser) return
        confirmations.remove(portId)?.sessionId?.takeIf { it > 0 }?.let { id ->
            abandoned += id
            runCatching { context.packageManager.packageInstaller.abandonSession(id) }
                .onFailure { Log.w(TAG, "Could not abandon the install session of $portId", it) }
        }
        synchronized(pending) { pending.remove(portId) }
        apkFile(dirOf(portId), portId).delete()
        pendingReinstalls.remove(portId)?.apkPath?.let { File(it).delete() }
        DownloadService.cancelConfirm(context, portId)
        setPhase(portId, InstallPhase.Idle)
        refresh()
    }

    /**
     * The catalog's emulators by id: once one is installed, its verified APK is also kept in
     * Download/Recompa/emuladores/<id>/, to reinstall it offline or copy it to another device.
     */
    @Volatile var emulatorIds: Set<String> = emptySet()

    /** Called after a port is installed for the first time (not an update), on the caller's thread. */
    @Volatile var onFirstInstall: ((String) -> Unit)? = null

    internal fun onInstalled(portId: String) {
        confirmations.remove(portId)
        val record = synchronized(pending) { pending.remove(portId) }
        val first = record != null && records.get(portId, record.repo) == null
        record?.let { records.put(portId, it) }
        if (first) runCatching { onFirstInstall?.invoke(portId) }
        val apk = apkFile(dirOf(portId), portId)
        if (portId in emulatorIds && apk.exists() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val tag = record?.tag?.ifBlank { null } ?: "latest"
            // Off the main thread: an emulator APK can weigh 150 MB.
            kotlin.concurrent.thread(name = "keep-apk-$portId") {
                runCatching {
                    io.github.kalasyan.recompa.data.PublicDownloads.save(
                        context, "emuladores/$portId", "$portId-${tag.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk", apk,
                        "application/vnd.android.package-archive", onlyThis = true,
                    )
                }.onFailure { Log.w(TAG, "Could not keep the APK of $portId in Download", it) }
                apk.delete()
            }
        } else {
            apk.delete()
        }
        pendingReinstalls.remove(portId)?.apkPath?.let { File(it).delete() }
        lastRequests.remove(portId)
        DownloadService.cancelConfirm(context, portId)
        setPhase(portId, InstallPhase.Idle)
        refresh()
    }

    internal fun onFailed(portId: String, status: Int, message: String?) {
        confirmations.remove(portId)
        Log.w(TAG, "Install of $portId failed: status $status, $message")
        synchronized(pending) { pending.remove(portId) }
        apkFile(dirOf(portId), portId).delete()
        pendingReinstalls.remove(portId)?.apkPath?.let { File(it).delete() }
        DownloadService.cancelConfirm(context, portId)
        val error = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallError.Aborted(message)
            PackageInstaller.STATUS_FAILURE_BLOCKED -> InstallError.Blocked(message)
            PackageInstaller.STATUS_FAILURE_CONFLICT -> InstallError.Conflict(message)
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> InstallError.Incompatible(message)
            PackageInstaller.STATUS_FAILURE_INVALID -> InstallError.InvalidApk
            PackageInstaller.STATUS_FAILURE_STORAGE -> InstallError.Storage
            else -> InstallError.Other(message)
        }
        // A port the user cancelled just goes back to idle. Recompa's own update says so instead,
        // since some phones report an update the user accepted as cancelled, and the banner then
        // offers the website download.
        val idle = error is InstallError.Aborted && portId != SELF_ID
        setPhase(portId, if (idle) InstallPhase.Idle else InstallPhase.Failed(error))
        refresh()
    }

    /** Installs an APK prepared by [prepareReplacement], checking it once more against its line. */
    private fun installPrepared(port: Port, fork: Fork, release: Release, apk: File, trusted: Boolean) {
        if (!canInstall()) {
            setPhase(port.id, InstallPhase.NeedsPermission)
            return
        }
        setPhase(port.id, InstallPhase.Installing)
        labels[port.id] = port.name
        val asset = AbiChoice.assetFor(release, AndroidDevice.profile(context).supportedAbis)
        val held = release.tag != fork.release?.tag
        scope.launch {
            try {
                val (sha, entrySha, info) = withContext(Dispatchers.IO) {
                    val sha = apk.inputStream().use { Sha256.hex(it) }
                    val entrySha = if (asset.entry != null) sha else null
                    val info = context.packageManager.archiveInfo(apk.absolutePath)
                    Triple(sha, entrySha, info)
                }
                if (info == null) {
                    fail(port.id, InstallError.InvalidApk, apk)
                    return@launch
                }
                val installedInfo = context.packageManager.packageInfoOrNull(info.packageName)
                val installed = installedInfo?.toInstalledPackage()
                // A ZIP's outer hash was checked when it was prepared; the inner one is this APK.
                val actualSha = if (asset.entry != null) asset.sha256 ?: sha else sha
                val check = ApkCheck.check(asset, actualSha, fork, info.packageName, info.signerSha256(), installed,
                    entrySha, trusted, release)
                if (check != ApkCheckResult.Ok) {
                    fail(port.id, InstallError.Check(check), apk)
                    return@launch
                }
                if (installedInfo != null && info.versionCodeCompat < installedInfo.versionCodeCompat) {
                    fail(port.id, InstallError.Downgrade, apk)
                    return@launch
                }
                synchronized(pending) {
                    pending[port.id] = InstallRecord(info.packageName, release.tag, fork.repo, held)
                }
                withContext(Dispatchers.IO) { commitSession(port.id, info.packageName, apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setPhase(port.id, InstallPhase.Failed(InstallError.Other(e.message)))
            }
        }
    }

    /**
     * Downloads [asset], from its own URL first and then from its [ReleaseAsset.mirrors]
     * (the app update names the same file on Recompa's other servers).
     */
    private suspend fun download(portId: String, asset: ReleaseAsset, target: File): File = withContext(Dispatchers.IO) {
        try {
            download(portId, asset.url, target)
        } catch (e: IOException) {
            // A pause cancels the call and ends the download with an IOException too.
            if (phaseOf(portId) is InstallPhase.Paused) throw e
            for (url in asset.mirrors) {
                target.delete()
                sourceFile(target).delete()
                val done = try {
                    fetch(portId, url, target, 0)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    false
                }
                if (done) return@withContext target
            }
            throw e
        }
    }

    /**
     * Counts this update download (installed version, no identifier) in the feedback Worker.
     * It runs aside with a short timeout: it never delays the install and no failure is shown.
     */
    private fun countUpdateDownload() {
        val prefs = UserPrefs(context)
        if (!prefs.versionStats.value) return
        val urls = prefs.servers(Servers.FEEDBACK).map {
            "${it.trimEnd('/')}/download?from=app&v=${BuildConfig.VERSION_NAME}&count=1"
        }
        scope.launch {
            try {
                withTimeout(5_000) {
                    for (url in urls) {
                        val request = Request.Builder().url(url).build()
                        val call = client.newCall(request).apply { timeout().timeout(5, TimeUnit.SECONDS) }
                        val counted = call.execute().use { it.isSuccessful }
                        if (counted) return@withTimeout
                    }
                }
            } catch (e: TimeoutCancellationException) {
                // It was only a count.
            } catch (e: IOException) {
                // It was only a count.
            }
        }
    }

    /**
     * Downloads [url] into [target]. When [target] holds part of the same URL, from a pause or
     * a dropped connection, it asks only for the rest; the SHA-256 check covers the whole file.
     */
    private suspend fun download(portId: String, url: String, target: File): File = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val source = sourceFile(target)
        val savedUrl = if (source.exists()) source.readText() else null
        val offset = DownloadResume.offset(if (target.exists()) target.length() else 0, savedUrl, url)
        if (offset == 0L) source.writeText(url)
        // When the server does not take the range, start over.
        val done = fetch(portId, url, target, offset) || offset > 0 && fetch(portId, url, target, 0)
        if (!done) throw IOException("Unexpected answer to the download")
        source.delete()
        target
    }

    /**
     * Writes [url] into [target] from byte [offset]. Returns false when the server's answer
     * does not continue from there, so the caller can download from the start.
     */
    private suspend fun fetch(portId: String, url: String, target: File, offset: Long): Boolean {
        val request = Request.Builder().url(url)
            .apply { DownloadResume.rangeHeader(offset)?.let { header("Range", it) } }
            .apply { nightlyAuth(url) }
            .build()
        val call = client.newCall(request)
        // pause() cancels the call, so a blocked read stops at once.
        calls[portId] = call
        try {
            // A pause that came while the request was being set up.
            currentCoroutineContext().ensureActive()
            call.execute().use { response ->
                val start = DownloadResume.bodyStart(response.code, response.header("Content-Range"), offset)
                    ?: if (offset > 0) return false else throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty body")
                val total = body.contentLength().takeIf { it > 0 }?.plus(start)
                body.byteStream().use { input ->
                    FileOutputStream(target, start > 0).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = start
                        var lastReported = -1
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total != null) {
                                val percent = (copied * 100 / total).toInt()
                                if (percent != lastReported) {
                                    lastReported = percent
                                    reportProgress(portId, percent / 100f)
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            calls.remove(portId, call)
        }
        return true
    }

    /** A nightly's APK comes from Recompa's private nightly server, with the user's token. */
    private fun Request.Builder.nightlyAuth(url: String) {
        if (Servers.factory(Servers.FEEDBACK).none { url.startsWith("$it/nightly/") }) return
        val token = NightlyToken.get(context) ?: return
        header("Authorization", "Bearer $token")
        header("Accept", "application/octet-stream")
    }

    private fun startVerifying(portId: String): Boolean {
        var started = false
        _phases.update { phases ->
            started = phases[portId] is InstallPhase.Downloading
            if (started) phases + (portId to InstallPhase.Verifying) else phases
        }
        return started
    }

    /** Leaves a paused port alone: a last chunk read after the pause must not undo it. */
    private fun reportProgress(portId: String, progress: Float) = _phases.update {
        if (it[portId] is InstallPhase.Paused) it else it + (portId to InstallPhase.Downloading(progress))
    }

    /** Next to a partial download, the URL it came from. */
    private fun sourceFile(target: File) = File(target.path + ".src")

    private fun discard(file: File) {
        file.delete()
        sourceFile(file).delete()
    }

    private fun commitSession(portId: String, packageName: String, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Lets updates of ports Recompa installed skip the confirmation when the system allows it.
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java)
                .setPackage(context.packageName)
                .putExtra(InstallResultReceiver.EXTRA_PORT_ID, portId)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pendingIntent.intentSender)
        }
    }

    private fun fail(portId: String, error: InstallError, apk: File) {
        // These two are fixed by uninstalling: keep the checked APK to install after that.
        val keep = error == InstallError.Downgrade ||
            (error is InstallError.Check && error.result is ApkCheckResult.ConflictsWithInstalled)
        if (keep) {
            lastRequests[portId]?.let { request ->
                pendingReinstalls.put(PendingReinstall(portId, request.fork.repo, request.release.tag,
                    apk.absolutePath, request.trusted, System.currentTimeMillis()))
            }
        } else {
            discard(apk)
        }
        setPhase(portId, InstallPhase.Failed(error))
    }

    private fun isInstalled(pkg: String) = context.packageManager.packageInfoOrNull(pkg) != null

    /**
     * The error to show when there is not room for [release]: the rest of the download and the
     * APK taken out of a ZIP go in [dir], and Android copies the APK to internal memory while
     * installing. When [dir] is on the SD card each storage is checked on its own. Null when it
     * fits or the catalog has no size.
     */
    private fun noSpace(asset: ReleaseAsset, dir: File, portId: String): InstallError.NoSpace? {
        val download = asset.size ?: return null
        val apk = asset.entry?.size ?: download
        val target = if (asset.entry != null) zipFile(dir, portId) else apkFile(dir, portId)
        val done = target.length().coerceAtMost(download)
        val extracted = if (asset.entry != null) apk else 0L
        val inDir = download - done + extracted
        val internal = storage.freeInternalBytes()
        if (!storage.isOnSd(dir)) {
            return if (internal != null && internal < inDir + apk) InstallError.NoSpace(inDir + apk, internal) else null
        }
        val onSd = storage.freeBytes(dir)
        if (onSd != null && onSd < inDir) return InstallError.NoSpace(inDir, onSd, onSdCard = true)
        if (internal != null && internal < apk) return InstallError.NoSpace(apk, internal)
        return null
    }

    /** The folder [portId] downloads into now: on the SD card when chosen and present. */
    private fun downloadDir(portId: String) = File(storage.baseDir(storageFor(portId)), "apks")

    /** Where the current or last download of [portId] went. */
    private fun dirOf(portId: String) = requests[portId]?.dir ?: lastRequests[portId]?.dir ?: downloadDir(portId)

    private fun apkFile(dir: File, portId: String) = File(dir, "$portId.apk")

    private fun zipFile(dir: File, portId: String) = File(dir, "$portId.zip")

    private fun phaseOf(portId: String) = _phases.value[portId] ?: InstallPhase.Idle

    private fun setPhase(portId: String, phase: InstallPhase) = _phases.update { it + (portId to phase) }

    private data class Confirmation(val sessionId: Int, val intent: Intent)

    private data class InstallRequest(
        val port: Port,
        val fork: Fork,
        val release: Release,
        val trusted: Boolean = false,
        /** The folder the download goes to, kept so a paused one resumes in the same place. */
        val dir: File,
        /** The APK chosen for this device: a paused download only resumes for the same file. */
        val asset: ReleaseAsset = release.asset,
        /** Only download and verify: the install waits for the current build to be uninstalled. */
        val prepareOnly: Boolean = false,
    )

    private companion object {
        val IDLE_PHASES = setOf(InstallPhase.Idle, InstallPhase.NeedsPermission)
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val HOUR_MS = 60 * 60 * 1000L

        /** Recompa's own update goes through this manager too (see AppUpdater.UPDATE_ID). */
        const val SELF_ID = "recompa"
        private const val RECOVERY_PREFS = "record_recovery"
        const val TAG = "Recompa"
    }
}
