package com.android.liteime.ime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.android.liteime.R

class StreamingNotificationHelper(
    context: Context,
) {
    private val notificationManager = context.getSystemService(NotificationManager::class.java)

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.streaming_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.streaming_channel_description)
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    fun start(service: Service, title: String, subtitle: String): Notification =
        buildNotification(service, title, subtitle).also { notification ->
            // LiteImeService is a system-bound IME service, not a service this app starts via
            // startService()/startForegroundService(). Publishing a normal ongoing notification
            // keeps the user informed without invoking foreground-service lifecycle rules that
            // can terminate the IME on recent Android releases.
            notificationManager?.runCatching {
                notify(NOTIFICATION_ID, notification)
            }
        }

    fun update(service: Service, title: String, subtitle: String) {
        notificationManager?.runCatching {
            notify(NOTIFICATION_ID, buildNotification(service, title, subtitle))
        }
    }

    fun stop() {
        notificationManager?.runCatching {
            cancel(NOTIFICATION_ID)
        }
    }

    private fun buildNotification(service: Service, title: String, subtitle: String): Notification =
        NotificationCompat.Builder(service, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_liteime_status)
            .setContentTitle(title)
            .setContentText(subtitle.ifBlank { title })
            .setStyle(NotificationCompat.BigTextStyle().bigText(subtitle.ifBlank { title }))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(ContextCompat.getColor(service, R.color.liteime_amber))
            .setColorized(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

    companion object {
        private const val CHANNEL_ID = "liteime_streaming"
        private const val NOTIFICATION_ID = 1001
    }
}
