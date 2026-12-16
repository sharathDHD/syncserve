package io.syncserve.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import io.syncserve.app.R
import io.syncserve.app.core.EngineStateBus
import io.syncserve.app.core.EngineStats
import io.syncserve.app.core.ServiceState
import io.syncserve.app.data.AppConfig
import io.syncserve.app.model.Event
import io.syncserve.app.util.ConfigXml
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Foreground service owning the embedded Syncthing engine.
 *
 * State machine (mirrors Syncthing-Fork):
 * `INIT -> STARTING -> ACTIVE -> DISABLED`, with `ERROR` on failures.
 *
 * `DISABLED` means "the engine is not running": either the user stopped it
 * ([userRequestedStop] - no automatic restarts until the next explicit
 * Start) or the configured run conditions are not met (the
 * [RunConditionMonitor] restarts the engine as soon as they are).
 *
 * After an unexpected exit the engine is restarted automatically, guarded
 * by a crash loop limit (see [onEngineCrashed]).
 *
 * The engine itself is the Go binary `libsyncthingnative.so` executed as a
 * child process ([EngineProcess]); it is controlled exclusively through its
 * local REST API ([RestApi]) and its event stream ([EventProcessor]).
 */
class SyncthingService : Service() {

    private lateinit var appConfig: AppConfig
    private lateinit var engine: EngineProcess
    private lateinit var api: RestApi
    private lateinit var notifications: NotificationHandler
    private lateinit var eventProcessor: EventProcessor

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var runConditionMonitor: RunConditionMonitor? = null
    private var statsJob: Job? = null

    /** Held while the engine runs so local-discovery beacons survive Wi-Fi
     * multicast filtering (CHANGE_WIFI_MULTICAST_STATE). */
    private var multicastLock: WifiManager.MulticastLock? = null

    /** True after an explicit user stop; blocks every automatic restart
     * (run conditions, crash guard) until the next explicit Start. */
    @Volatile
    private var userRequestedStop = false

    /** Guards against overlapping engine startup attempts. */
    @Volatile
    private var startupInProgress = false

    /** When the engine last became ACTIVE (elapsedRealtime); 0 while down. */
    @Volatile
    private var engineActiveSince = 0L

    /** Crash timestamps (elapsedRealtime) inside the crash window. */
    private val crashTimes = mutableListOf<Long>()

    override fun onCreate() {
        super.onCreate()
        instance = this
        appConfig = AppConfig(this)
        engine = EngineProcess(this)
        api = RestApi(appConfig)
        notifications = NotificationHandler(this)
        eventProcessor = EventProcessor(api, appConfig)
        EngineStateBus.publish(ServiceState.INIT)
        notifications.startForeground(this, ServiceState.INIT)

        // One monitor for the service's whole lifetime; it pauses the engine
        // when conditions turn bad and restarts it when they return.
        runConditionMonitor = RunConditionMonitor(this, appConfig) { met ->
            serviceScope.launch {
                if (!met) {
                    pauseEngineForConditions()
                } else if (EngineStateBus.state.value == ServiceState.DISABLED &&
                    !userRequestedStop
                ) {
                    startEngine()
                }
            }
        }.also { it.start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                userRequestedStop = true
                serviceScope.launch {
                    shutdownEngine()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                userRequestedStop = false
                serviceScope.launch {
                    shutdownEngine()
                    delay(RESTART_DELAY_MS)
                    startEngine()
                }
            }
            else -> {
                userRequestedStop = false
                serviceScope.launch { startEngine() }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        instance = null
        runConditionMonitor?.stop()
        eventProcessor.stop()
        statsJob?.cancel()
        engine.stop()
        releaseMulticastLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // Engine lifecycle
    // ---------------------------------------------------------------------

    private suspend fun startEngine() {
        if (startupInProgress) return
        if (EngineStateBus.state.value == ServiceState.ACTIVE) return
        if (userRequestedStop) return
        if (runConditionMonitor?.isConditionsMet() == false) {
            // Run conditions (charging / unmetered network) are not met;
            // stay down - the monitor restarts us as soon as they are.
            EngineStateBus.publish(ServiceState.DISABLED)
            updateNotification()
            return
        }
        startupInProgress = true
        try {
            launchEngine()
        } finally {
            startupInProgress = false
        }
    }

    private suspend fun launchEngine() {
        EngineStateBus.publish(ServiceState.STARTING)
        updateNotification()

        val homeDir = File(filesDir, ENGINE_HOME_DIR).apply { mkdirs() }
        val configFile = File(homeDir, CONFIG_FILE)

        // First start: ask the engine to generate a default config, which
        // also creates a GUI API key we then parse out of config.xml.
        if (!configFile.exists() && !engine.generateConfig(homeDir)) {
            EngineStateBus.publishError(
                "Could not generate the engine config. Is libsyncthingnative.so bundled? " +
                    "See the README section 'Bundling the engine'."
            )
            updateNotification()
            return
        }
        if (appConfig.apiKey == null) {
            appConfig.apiKey = ConfigXml.readApiKey(configFile)
        }
        if (appConfig.apiKey == null) {
            EngineStateBus.publishError("No API key found in ${configFile.absolutePath}")
            updateNotification()
            return
        }

        if (!engine.isRunning) {
            try {
                engine.start(homeDir) { exitCode -> onEngineExit(exitCode) }
                acquireMulticastLock()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start engine", e)
                EngineStateBus.publishError(e.message ?: "Failed to start engine")
                updateNotification()
                return
            }
        }

        waitForApi()
    }

    private suspend fun waitForApi() {
        val deadline = System.currentTimeMillis() + STARTUP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!engine.isRunning) return // exit callback already handled it
            if (api.health()) {
                onApiReady()
                return
            }
            delay(API_POLL_INTERVAL_MS)
        }
        // Publish the error before stopping the process: the exit watcher
        // then sees ERROR and does not report a (less precise) crash.
        EngineStateBus.publishError(
            "Engine REST API did not come up in time. " +
                "Is libsyncthingnative.so bundled and functional?"
        )
        updateNotification()
        engine.stop()
    }

    private suspend fun onApiReady() {
        Log.i(TAG, "Engine is up and the REST API is reachable")
        EngineStateBus.publish(ServiceState.ACTIVE)
        updateNotification()
        engineActiveSince = SystemClock.elapsedRealtime()
        refreshStats()

        eventProcessor.start(serviceScope, ::onEvent)
        statsJob?.cancel()
        statsJob = serviceScope.launch {
            while (isActive && EngineStateBus.state.value == ServiceState.ACTIVE) {
                delay(STATS_INTERVAL_MS)
                refreshStats()
            }
        }
    }

    private suspend fun pauseEngineForConditions() {
        if (EngineStateBus.state.value == ServiceState.DISABLED) return
        Log.i(TAG, "Run conditions no longer met - pausing engine")
        // Publish DISABLED before touching the engine so the exit watcher
        // treats the shutdown as expected instead of as a crash.
        EngineStateBus.publish(ServiceState.DISABLED)
        updateNotification()
        shutdownEngineInternals()
    }

    private suspend fun shutdownEngine() {
        EngineStateBus.publish(ServiceState.DISABLED)
        updateNotification()
        shutdownEngineInternals()
    }

    private suspend fun shutdownEngineInternals() {
        statsJob?.cancel()
        eventProcessor.stop()
        // Ask the engine to terminate gracefully, then make sure it is gone.
        runCatching { api.shutdown() }
        delay(GRACEFUL_SHUTDOWN_MS)
        engine.stop()
        releaseMulticastLock()
    }

    private fun onEngineExit(exitCode: Int) {
        Log.w(TAG, "Engine exited with code $exitCode")
        eventProcessor.stop()
        statsJob?.cancel()
        releaseMulticastLock()
        val wasStable = engineActiveSince != 0L &&
            SystemClock.elapsedRealtime() - engineActiveSince >= STABLE_RUNTIME_MS
        engineActiveSince = 0L
        when (EngineStateBus.state.value) {
            ServiceState.DISABLED -> Unit // expected termination (stop / pause)
            ServiceState.ERROR -> Unit     // failure already reported
            else -> onEngineCrashed(exitCode, wasStable)
        }
    }

    /**
     * Crash guard, borrowed from Syncthing-Fork: after an unexpected exit
     * the engine is restarted automatically, but never more than
     * [MAX_CRASHES] times inside [CRASH_WINDOW_MS] - a broken engine must
     * not spin forever. A crash after the engine had been running stably
     * for [STABLE_RUNTIME_MS] resets the counter first, so a long-lived
     * engine with a one-off crash is not punished.
     */
    private fun onEngineCrashed(exitCode: Int, wasStable: Boolean) {
        serviceScope.launch {
            val now = SystemClock.elapsedRealtime()
            val crashCount = synchronized(crashTimes) {
                if (wasStable) crashTimes.clear()
                crashTimes.removeAll { now - it > CRASH_WINDOW_MS }
                crashTimes.add(now)
                crashTimes.size
            }
            if (crashCount >= MAX_CRASHES) {
                EngineStateBus.publishError(
                    getString(R.string.engine_crash_loop, exitCode, MAX_CRASHES)
                )
                updateNotification()
                return@launch
            }
            Log.w(TAG, "Auto-restarting engine after crash ($crashCount/$MAX_CRASHES)")
            EngineStateBus.publish(ServiceState.STARTING)
            updateNotification()
            delay(CRASH_RESTART_DELAY_MS)
            if (EngineStateBus.state.value != ServiceState.DISABLED && !userRequestedStop) {
                startEngine()
            }
        }
    }

    // ---------------------------------------------------------------------
    // Local discovery
    // ---------------------------------------------------------------------

    /**
     * The engine's local discovery sends IPv4 multicast/broadcast beacons;
     * Android silently drops them unless a MulticastLock is held. Taken and
     * released together with the engine process, like Syncthing-Fork does.
     */
    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        runCatching {
            val wifi = applicationContext.getSystemService(WifiManager::class.java)
                ?: return
            multicastLock = wifi.createMulticastLock(MULTICAST_LOCK_TAG).apply {
                setReferenceCounted(false)
                acquire()
            }
            Log.i(TAG, "MulticastLock acquired (local discovery beacons)")
        }.onFailure { Log.w(TAG, "Could not acquire MulticastLock: ${it.message}") }
    }

    private fun releaseMulticastLock() {
        val lock = multicastLock ?: return
        runCatching { if (lock.isHeld) lock.release() }
        multicastLock = null
    }

    // ---------------------------------------------------------------------
    // Data + events
    // ---------------------------------------------------------------------

    private suspend fun refreshStats() {
        val status = api.systemStatus()
        val version = api.systemVersion()
        val connections = api.connections()
        val config = api.config()
        val previous = EngineStats.snapshot.value
        EngineStats.publish(
            previous.copy(
                myId = status?.myID ?: previous.myId,
                version = version?.version ?: previous.version,
                uptime = status?.uptime ?: 0,
                config = config ?: previous.config,
                connections = connections ?: previous.connections,
                lastUpdated = System.currentTimeMillis()
            )
        )
    }

    private fun onEvent(event: Event) {
        when (event.type) {
            "ConfigSaved" -> serviceScope.launch { refreshStats() }
            "Itemfinished" -> Log.d(TAG, "Item finished: ${event.data}")
            "DeviceConnected" -> Log.d(TAG, "Device connected: ${event.data}")
        }
    }

    // ---------------------------------------------------------------------
    // UI actions
    // ---------------------------------------------------------------------

    /** Toggles a folder's pause state; called from the UI layer. */
    fun setFolderPaused(folderId: String, paused: Boolean) {
        serviceScope.launch {
            api.setFolderPaused(folderId, paused)
            refreshStats()
        }
    }

    /** Toggles a device's pause state; called from the UI layer. */
    fun setDevicePaused(deviceId: String, paused: Boolean) {
        serviceScope.launch {
            api.setDevicePaused(deviceId, paused)
            refreshStats()
        }
    }

    /** Re-checks run conditions after the user changed them. */
    fun reevaluateRunConditions() {
        runConditionMonitor?.evaluate()
    }

    private fun updateNotification() {
        notifications.startForeground(this, EngineStateBus.state.value)
    }

    companion object {
        private const val TAG = "SyncthingService"
        private const val ENGINE_HOME_DIR = "syncthing-home"
        private const val CONFIG_FILE = "config.xml"
        private const val STARTUP_TIMEOUT_MS = 90_000L
        private const val API_POLL_INTERVAL_MS = 500L
        private const val STATS_INTERVAL_MS = 5_000L
        private const val GRACEFUL_SHUTDOWN_MS = 1_500L
        private const val MULTICAST_LOCK_TAG = "syncserve-local-discovery"

        /** Pause between shutdown and relaunch on Restart. */
        private const val RESTART_DELAY_MS = 1_000L

        /** Crash guard (see [onEngineCrashed]). */
        private const val CRASH_RESTART_DELAY_MS = 3_000L
        private const val CRASH_WINDOW_MS = 10 * 60_000L
        private const val MAX_CRASHES = 3
        private const val STABLE_RUNTIME_MS = 2 * 60_000L

        private const val ACTION_START = "io.syncserve.app.action.START"
        private const val ACTION_STOP = "io.syncserve.app.action.STOP"
        private const val ACTION_RESTART = "io.syncserve.app.action.RESTART"

        /** Reference to the running service, for UI -> service calls. */
        var instance: SyncthingService? = null
            private set

        fun start(context: Context) = send(context, ACTION_START)
        fun stop(context: Context) = send(context, ACTION_STOP)
        fun restart(context: Context) = send(context, ACTION_RESTART)

        private fun send(context: Context, action: String) {
            val intent = Intent(context, SyncthingService::class.java).setAction(action)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
