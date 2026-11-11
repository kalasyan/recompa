package io.github.kalasyan.recompa.install

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.MainActivity
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.data.AppLanguage

/**
 * Android closes Recompa when it installs a new version of it and does not open it again, so on
 * some phones (Samsung's) tapping "Update" looks like nothing happened. Once the new version is
 * in place this tells the user so, with a tap to open it.
 */
class AppUpdatedReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission") // canNotify is checked just above the call.
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val manager = NotificationManagerCompat.from(context)
        // The "new version available" notification is out of date now.
        manager.cancel(UPDATE_AVAILABLE_NOTIFICATION_ID)
        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!canNotify) return
        val texts = AppLanguage.wrap(context)
        val channel = NotificationChannel(CHANNEL_ID, texts.getString(R.string.updates_channel), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(texts.getString(R.string.update_done, BuildConfig.VERSION_NAME))
            .setContentText(texts.getString(R.string.update_done_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(UPDATED_NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    private companion object {
        // Same channel and ids as UpdateCheckWorker's app update notification.
        const val CHANNEL_ID = "port-updates"
        const val UPDATE_AVAILABLE_NOTIFICATION_ID = 2
        const val UPDATED_NOTIFICATION_ID = 3
    }
}
