package io.github.kalasyan.recompa.install

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.MainActivity
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.data.AppLanguage
import io.github.kalasyan.recompa.data.AppUpdater
import io.github.kalasyan.recompa.core.net.Servers
import io.github.kalasyan.recompa.core.net.VersionPing
import io.github.kalasyan.recompa.data.CatalogRepository
import io.github.kalasyan.recompa.data.CatalogSource
import io.github.kalasyan.recompa.data.Http
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * Twice a day, notifies when Recompa itself has a new version and downloads the catalog
 * to notify when installed ports have updates (and, through [NewPortsNotifier], when it gained ports). It only tells; installing still happens in
 * the app, with the update banner and "update all".
 */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    @SuppressLint("MissingPermission") // canNotify() checks it; lint can't see through the helper.
    override suspend fun doWork(): Result {
        val app = applicationContext as RecompaApplication
        val result = checkUpdates(app)
        // Never delays the checks and never shows anything: a failed ping is just skipped.
        VersionPing.silently { sendVersionPing(app) }
        return result
    }

    private suspend fun checkUpdates(app: RecompaApplication): Result {
        val updates = app.prefs.updateNotifications.value
        if (!updates && !app.prefs.newPortsNotifications.value) return Result.success()
        if (updates) notifyAppUpdate(app)
        val catalog = try {
            CatalogRepository(
                app.prefs.servers(Servers.CATALOG),
                File(app.filesDir, "catalog/index.json"),
            ).load()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.retry()
        }
        if (catalog.source == CatalogSource.NETWORK) app.prefs.saveServers(catalog.index.servers, catalog.index.feedbackUrl)
        val index = catalog.index
        NewPortsNotifier.check(app, index.ports)
        if (!updates) return Result.success()
        app.installManager.recoverRecords(index.ports)
        val pending = app.installManager.pendingUpdates(index.ports)
        val notifications = NotificationManagerCompat.from(app)
        notifySignatureBreaks(app, index.ports, notifications)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (pending.isEmpty()) {
            notifications.cancel(NOTIFICATION_ID)
            prefs.edit().remove(LAST_NOTIFIED).apply()
            return Result.success()
        }
        // Don't repeat the same notification every check: only when the set of updates changes.
        val signature = pending.joinToString("|") { "${it.port.id}@${it.fork.repo}@${it.fork.release?.tag}" }
        if (signature == prefs.getString(LAST_NOTIFIED, null) || !canNotify(app)) return Result.success()

        val texts = AppLanguage.wrap(app)
        createChannel(texts)
        val names = pending.map { it.port.name }.distinct().joinToString(", ")
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(texts.resources.getQuantityString(R.plurals.updates_notification_title, pending.size, pending.size))
            .setContentText(names)
            .setStyle(NotificationCompat.BigTextStyle().bigText(names))
            .setContentIntent(openApp(app))
            .setAutoCancel(true)
            .build()
        try {
            notifications.notify(NOTIFICATION_ID, notification)
            prefs.edit().putString(LAST_NOTIFIED, signature).apply()
        } catch (e: SecurityException) {
            // The permission was revoked between the check and the call.
        }
        return Result.success()
    }

    /**
     * Tells once per port and release about an installed version whose author changed signing
     * keys: the update needs an uninstall, so the player should see what to do first.
     */
    @SuppressLint("MissingPermission") // canNotify() checks it.
    private fun notifySignatureBreaks(app: RecompaApplication, ports: List<io.github.kalasyan.recompa.core.catalog.Port>,
                                      notifications: NotificationManagerCompat) {
        val breaks = app.installManager.signatureBreaks(ports)
        if (breaks.isEmpty()) return
        val seen = app.prefs.signatureNotificationKeys().toMutableSet()
        val texts = AppLanguage.wrap(app)
        var channelReady = false
        for ((port, fork) in breaks) {
            val tag = fork.release?.tag ?: continue
            val key = "${port.id}@${fork.repo}@$tag"
            if (key in seen) continue
            if (!canNotify(app)) return
            if (!channelReady) {
                createChannel(app)
                channelReady = true
            }
            val notification = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(texts.getString(R.string.sig_notif_title, port.name))
                .setContentText(texts.getString(R.string.sig_notif_text, tag))
                .setStyle(NotificationCompat.BigTextStyle().bigText(texts.getString(R.string.sig_notif_text, tag)))
                .setContentIntent(openPort(app, port.id))
                .setAutoCancel(true)
                .build()
            try {
                notifications.notify(SIGNATURE_NOTIFICATION_ID + abs(port.id.hashCode()), notification)
                seen += key
            } catch (e: SecurityException) {
                return
            }
        }
        app.prefs.setSignatureNotificationKeys(seen)
    }

    /**
     * One anonymous data point (version, channel, country) at most every few days. It stores
     * no identifier, and every failure (no network, timeout, 4xx, 5xx) is ignored.
     */
    private suspend fun sendVersionPing(app: RecompaApplication) {
        val prefs = app.prefs
        if (!prefs.versionStats.value) return
        val today = LocalDate.now(ZoneOffset.UTC)
        if (!VersionPing.due(prefs.lastVersionPingSuccess(), prefs.lastVersionPingAttempt(), today, Math.random())) return
        val body = JSONObject()
            .put("v", BuildConfig.VERSION_NAME)
            .put("ch", if (BuildConfig.DEBUG) "nightly" else "stable")
            .toString()
        val sent = try {
            withTimeout(5_000) {
                for (base in prefs.servers(Servers.FEEDBACK)) {
                    val request = Request.Builder()
                        .url("${base.trimEnd('/')}/ping")
                        .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val call = Http.client.newCall(request).apply { timeout().timeout(5, TimeUnit.SECONDS) }
                    val code = call.execute().use { it.code }
                    if (code in 200..299) return@withTimeout true
                }
                false
            }
        } catch (e: TimeoutCancellationException) {
            false
        } catch (e: IOException) {
            false
        }
        prefs.recordVersionPing(today, sent)
    }

    /** Tells once about each new version of Recompa; the banner in the app installs it. */
    @SuppressLint("MissingPermission") // canNotify() checks it.
    private suspend fun notifyAppUpdate(context: Context) {
        val release = AppUpdater(context.applicationContext).check() ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (release.tag == prefs.getString(LAST_APP_NOTIFIED, null) || !canNotify(context)) return
        val texts = AppLanguage.wrap(context)
        createChannel(texts)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(texts.getString(R.string.update_available, release.version))
            .setContentText(texts.getString(R.string.update_notification_text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(APP_NOTIFICATION_ID, notification)
            prefs.edit().putString(LAST_APP_NOTIFIED, release.tag).apply()
        } catch (e: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openPort(context: Context, portId: String): PendingIntent = PendingIntent.getActivity(
        context,
        portId.hashCode(),
        Intent(Intent.ACTION_VIEW, Uri.parse("recompa://port/$portId"), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun createChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.updates_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val WORK_NAME = "port-updates"
        private const val CHANNEL_ID = "port-updates"
        private const val NOTIFICATION_ID = 1
        private const val APP_NOTIFICATION_ID = 2
        private const val SIGNATURE_NOTIFICATION_ID = 1000
        private const val PREFS = "update_check"
        private const val LAST_NOTIFIED = "last_notified"
        private const val LAST_APP_NOTIFIED = "last_app_notified"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(1, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
