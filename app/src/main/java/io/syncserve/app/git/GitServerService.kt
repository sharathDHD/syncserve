package io.syncserve.app.git

import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.core.app.ServiceCompat
import io.syncserve.app.MainActivity
import io.syncserve.app.R
import io.syncserve.app.data.AppConfig
import io.syncserve.app.service.NotificationHandler
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import androidx.core.app.NotificationCompat
import java.io.IOException

/**
 * Foreground service hosting the embedded Git server while the user
 * explicitly chose to share repositories. The design keeps everything
 * user-driven:
 *
 *  - the server NEVER starts on boot and never by itself;
 *  - every incoming request must present the pairing token;
 *  - Stop (from the notification or the app) drops all connections.
 *
 * The service owns [GitSmartHttpServer], an [NsdAdvertiser]
 * (LAN discovery) and a MulticastLock (same reasoning as the Syncthing
 * engine: Android filters multicast packets unless an app holds the
 * lock while using them).
 */
class GitServerService : Service() {

    private lateinit var appConfig: AppConfig
    private lateinit var store: RepositoryStore
    private var server: GitSmartHttpServer? = null
    private var nsd: NsdAdvertiser? = null

    /** Held while the server runs so mDNS traffic survives Wi-Fi
     * multicast filtering. */
    private var multicastLock: WifiManager.MulticastLock? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        appConfig = AppConfig(this)
        store = (application as io.syncserve.app.SyncServeApp).repositories
        GitServerController.publishState(GitServerController.RuntimeState())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // startForegroundService() requires startForeground() even
                // when the very first command is a stop.
                startForegroundCompat()
                stopServer()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForegroundCompat()
                if (server == null) startServer()
            }
        }
        // Not sticky: if the app process dies, sharing stays OFF until the
        // user explicitly starts it again - matching the "no automatic
        // start" rule of the connection model.
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        instance = null
        stopServer()
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // Server lifecycle
    // ------------------------------------------------------------------

    private fun startServer() {
        val port = appConfig.gitPort
        val token = appConfig.gitToken
        GitServerController.publishState(
            GitServerController.RuntimeState(GitServerController.State.STARTING, port)
        )
        val engine = GitSmartHttpServer(port, store, { token }, GitServerController::publishEvent)
        try {
            engine.startServer()
        } catch (e: IOException) {
            Log.e(TAG, "Git server failed to start", e)
            GitServerController.publishState(
                GitServerController.RuntimeState(
                    GitServerController.State.ERROR,
                    port,
                    getString(R.string.git_server_start_failed, e.message ?: ""),
                )
            )
            stopSelf()
            return
        }
        server = engine
        acquireMulticastLock()
        nsd = NsdAdvertiser(this).also {
            it.register(engine.listeningPort, NsdAdvertiser.defaultInstanceName(this))
        }
        GitServerController.publishState(
            GitServerController.RuntimeState(GitServerController.State.RUNNING, engine.listeningPort)
        )
        Log.i(TAG, "Git server running on port ${engine.listeningPort}")
    }

    private fun stopServer() {
        server?.let { runCatching { it.stopServer("stopped by user") } }
        server = null
        nsd?.unregister()
        nsd = null
        releaseMulticastLock()
        GitServerController.publishState(GitServerController.RuntimeState())
    }

    fun activeRequests(): List<GitActiveRequest> = server?.activeRequests().orEmpty()

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        runCatching {
            val wifi = applicationContext.getSystemService(WifiManager::class.java) ?: return
            multicastLock = wifi.createMulticastLock(MULTICAST_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
            Log.i(TAG, "MulticastLock acquired (mDNS advertisement)")
        }.onFailure { Log.w(TAG, "Could not acquire MulticastLock: ${it.message}") }
    }

    private fun releaseMulticastLock() {
        val lock = multicastLock ?: return
        runCatching { if (lock.isHeld) lock.release() }
        multicastLock = null
    }

    // ------------------------------------------------------------------
    // Notification
    // ------------------------------------------------------------------

    private fun startForegroundCompat() {
        ServiceCompat.startForeground(
            this,
            NotificationHandler.GIT_NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            },
        )
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, GitServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val port = appConfig.gitPort
        return NotificationCompat.Builder(this, NotificationHandler.CHANNEL_GIT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.git_notification_title))
            .setContentText(getString(R.string.git_notification_text, port))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(contentIntent)
            .addAction(0, getString(R.string.git_notification_stop), stopIntent)
            .build()
    }

    companion object {
        private const val TAG = "GitServerService"
        private const val MULTICAST_LOCK_TAG = "syncserve-git-server"

        const val ACTION_START = "io.syncserve.app.action.GIT_START"
        const val ACTION_STOP = "io.syncserve.app.action.GIT_STOP"

        /** Reference to the running service. */
        var instance: GitServerService? = null
            private set

        fun start(context: Context) = GitServerController.start(context)
        fun stop(context: Context) = GitServerController.stop(context)
    }
}
