package com.photodrivesync.app.sync

import android.Manifest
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
import com.photodrivesync.app.MainActivity

object SyncNotifier {
    private const val CHANNEL_ID = "photo_drive_sync_alerts"
    private const val AUTH_NOTIFICATION_ID = 1001

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Alertes de synchronisation",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifie uniquement si la synchronisation nécessite votre attention."
        }
        manager.createNotificationChannel(channel)
    }

    fun notifyReauthRequired(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannel(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Reconnexion Google requise")
            .setContentText("Ouvre PhotoDriveSync pour renouveler l'accès à Google Drive.")
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(AUTH_NOTIFICATION_ID, notification)
        }
    }

    fun clearAuthNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(AUTH_NOTIFICATION_ID)
        }
    }
}
