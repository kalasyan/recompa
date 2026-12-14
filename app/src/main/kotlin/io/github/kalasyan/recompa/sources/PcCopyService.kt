package io.github.kalasyan.recompa.sources

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.kalasyan.recompa.MainActivity
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.data.AppLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps Recompa running while it copies a PC game's files from GameNative, with the progress in a
 * notification and a button to cancel. It stops when no copy is running.
 */
class PcCopyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val copier = (application as RecompaApplication).pcCopier
        if (intent?.action == ACTION_CANCEL) {
            intent.getStringExtra(EXTRA_KEY)?.let(copier::cancel)
        }
        startInForeground(notification(copier.copies.value.values.filter { it.status == PcCopier.Status.Running }))
        if (!started) {
            started = true
            scope.launch {
                copier.copies.collect { all ->
                    val active = all.values.filter { it.status == PcCopier.Status.Running }
                    if (active.isEmpty()) {
                        ServiceCompat.stopForeground(this@PcCopyService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        notify(notification(active))
                        delay(UPDATE_INTERVAL_MS)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    @SuppressLint("MissingPermission") // canNotify() checks it.
    private fun notify(notification: Notification) {
        if (!canNotify()) return
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    private fun notification(active: List<PcCopier.Copy>): Notification {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.copy_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        val copy = active.firstOrNull() ?: return builder.setContentTitle(getString(R.string.copy_channel)).build()
        val p = copy.progress
        builder.setContentTitle(copy.label)
            .setContentText(
                getString(
                    R.string.copy_progress,
                    p.files, p.totalFiles,
                    Formatter.formatShortFileSize(this, p.bytes), Formatter.formatShortFileSize(this, p.totalBytes),
                ),
            )
            .setProgress(1000, (p.fraction * 1000).toInt(), false)
            .addAction(0, getString(R.string.cancel), cancelIntent(copy.key))
        if (active.size > 1) builder.setSubText(getString(R.string.downloads_more, active.size - 1))
        return builder.build()
    }

    private fun cancelIntent(key: String): PendingIntent = PendingIntent.getService(
        this,
        key.hashCode(),
        Intent(this, PcCopyService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_KEY, key),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val CHANNEL_ID = "copies"
        private const val NOTIFICATION_ID = 4
        private const val UPDATE_INTERVAL_MS = 500L
        private const val ACTION_CANCEL = "io.github.kalasyan.recompa.COPY_CANCEL"
        private const val EXTRA_KEY = "key"

        /** When a copy starts. If Android refuses (Recompa in the background), it still runs while the app lives. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, PcCopyService::class.java))
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException.
            }
        }
    }
}
