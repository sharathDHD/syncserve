package io.syncserve.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.syncserve.app.MainActivity
import io.syncserve.app.R
import io.syncserve.app.core.ServiceState

/**
 * Builds the engine's notifications and owns the notification channels.
 * Counterpart of Syncthing-Fork's NotificationHandler.
 */
class NotificationHandler(private val context: Context) {

    private val contentIntent: PendingIntent by lazy {
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Persistent status notification shown while the service runs. */
    fun buildPersistentNotification(state: ServiceState): Notification {
        val text = when (state) {
            ServiceState.ACTIVE -> context.getString(R.string.state_active)
            ServiceState.STARTING -> context.getString(R.string.state_starting)
            ServiceState.ERROR -> context.getString(R.string.state_error)
            ServiceState.DISABLED, ServiceState.INIT ->
                context.getString(R.string.state_disabled)
        }
        return NotificationCompat.Builder(context, CHANNEL_PERSISTENT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(contentIntent)
            .build()
    }

    /** Starts the given service in the foreground with the correct type. */
    fun startForeground(service: android.app.Service, state: ServiceState) {
        ServiceCompat.startForeground(
            service,
            NOTIFICATION_ID_PERSISTENT,
            buildPersistentNotification(state),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Must match android:foregroundServiceType="specialUse" in the
                // manifest (Android 15 throttles dataSync to ~6h/day).
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
        )
    }

    companion object {
        const val CHANNEL_PERSISTENT = "syncserve_engine"
        const val CHANNEL_EVENTS = "syncserve_events"
        const val CHANNEL_GIT = "syncserve_git"
        const val NOTIFICATION_ID_PERSISTENT = 1
        const val GIT_NOTIFICATION_ID = 2

        /** Creates the channels; safe to call on every app start. */
        fun ensureChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PERSISTENT,
                    context.getString(R.string.notification_channel_persistent),
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description =
                        context.getString(R.string.notification_channel_persistent_desc)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_EVENTS,
                    context.getString(R.string.notification_channel_events),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description =
                        context.getString(R.string.notification_channel_events_desc)
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_GIT,
                    context.getString(R.string.notification_channel_git),
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description =
                        context.getString(R.string.notification_channel_git_desc)
                }
            )
        }
    }
}
