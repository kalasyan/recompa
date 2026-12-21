package io.github.kalasyan.recompa.install

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.kalasyan.recompa.MainActivity
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.NewPortsNotice
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.device.Compatibility
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.data.AppLanguage

/**
 * Tells that the catalog gained ports ("5 new games in Recompa"), grouped and at most once a day,
 * only about ports that run on this device. Off with Settings > "Notify about new games", or by
 * silencing its own notification channel.
 */
object NewPortsNotifier {
    private const val CHANNEL_ID = "new-ports"
    private const val NOTIFICATION_ID = 3
    private const val MAX_NAMES = 6

    /** Called by the background check with a freshly loaded catalog. */
    @SuppressLint("MissingPermission") // canNotify() checks it.
    fun check(app: RecompaApplication, ports: List<Port>) {
        val prefs = app.prefs
        if (!prefs.newPortsNotifications.value) return
        val mark = prefs.newPortsMark
        if (mark == null) {
            // First look: remember where the catalog is and say nothing about the past.
            prefs.newPortsMark = NewPortsNotice.advance(null, ports)
            return
        }
        val now = System.currentTimeMillis()
        if (!NewPortsNotice.due(prefs.newPortsNotifiedAt, now)) return
        val device = AndroidDevice.profile(app)
        val fresh = NewPortsNotice.pending(ports, mark)
        // Only what can be installed here: pages without a version to download (forks) don't count.
        val runnable = fresh.filter { it.forks.isNotEmpty() && Compatibility.check(it, device).isEmpty() }
        if (runnable.isEmpty()) {
            // Only ports this device can't run (or none): move on without telling.
            prefs.newPortsMark = NewPortsNotice.advance(mark, ports)
            return
        }
        if (!canNotify(app)) {
            // Without the permission they'd pile up into one huge notification the day it's granted.
            prefs.newPortsMark = NewPortsNotice.advance(mark, ports)
            return
        }

        val texts = AppLanguage.wrap(app)
        val language = AppLanguage.current(app)
        createChannel(texts)
        val names = runnable.map { it.localized(language).name }.distinct()
        val first = names.take(MAX_NAMES).joinToString(", ")
        val shown = if (names.size > MAX_NAMES) {
            texts.getString(R.string.new_ports_notification_more, first, names.size - MAX_NAMES)
        } else {
            first
        }
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(texts.resources.getQuantityString(R.plurals.new_ports_notification_title, runnable.size, runnable.size))
            .setContentText(shown)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shown))
            .setContentIntent(openApp(app))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, notification)
            prefs.newPortsMark = NewPortsNotice.advance(mark, ports)
            prefs.newPortsNotifiedAt = now
        } catch (e: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    /**
     * The player opened the app and saw the catalog (new ports wear their badge there): those
     * ports are no longer news, so the next notification only counts later ones.
     */
    fun seen(app: RecompaApplication, ports: List<Port>) {
        val prefs = app.prefs
        val mark = prefs.newPortsMark ?: return
        val next = NewPortsNotice.advance(mark, ports)
        if (next != mark) {
            prefs.newPortsMark = next
            NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID)
        }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        NOTIFICATION_ID,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun createChannel(context: Context) {
        // Low importance: shows in the shade without a sound, it's news and not an alert.
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.new_ports_channel), NotificationManager.IMPORTANCE_LOW)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
