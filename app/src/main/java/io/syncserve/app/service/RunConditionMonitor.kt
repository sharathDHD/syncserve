package io.syncserve.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.util.Log
import io.syncserve.app.data.AppConfig

/**
 * Watches power and network conditions and pauses or resumes the engine
 * accordingly. A compact Kotlin take on Syncthing-Fork's
 * RunConditionMonitor - its signature feature ("run only while charging",
 * "Wi-Fi only", ...).
 *
 * Currently supported conditions:
 *  - power: charging required (optional)
 *  - network: unmetered (non-mobile / non-metered Wi-Fi) required (optional)
 *
 * The full fork feature set (battery level threshold, SSID allowlist,
 * power-saving mode) is tracked on the roadmap.
 */
class RunConditionMonitor(
    private val context: Context,
    private val appConfig: AppConfig,
    private val onConditionsChanged: (conditionsMet: Boolean) -> Unit,
) {

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED -> evaluate()
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = evaluate()

        override fun onLost(network: Network) = evaluate()

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            evaluate()
    }

    private var registered = false

    fun start() {
        if (registered) return
        context.registerReceiver(
            powerReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
        )
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity?.registerNetworkCallback(
            NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build(),
            networkCallback
        )
        registered = true
        evaluate()
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(powerReceiver) }
        runCatching {
            context.getSystemService(ConnectivityManager::class.java)
                ?.unregisterNetworkCallback(networkCallback)
        }
        registered = false
    }

    /** Re-evaluates all run conditions and reports the verdict to the service. */
    fun evaluate() {
        val met = isConditionsMet()
        Log.d(TAG, "Run conditions met=$met")
        onConditionsChanged(met)
    }

    /**
     * Whether the engine should run right now under the configured
     * conditions. Also called directly on engine start so a START_STICKY
     * restart with unmet conditions never launches the binary at all.
     */
    fun isConditionsMet(): Boolean {
        val conditions = appConfig.runConditions.value
        val chargingMet = !conditions.chargingOnly || isCharging()
        val networkMet = !conditions.unmeteredOnly || isUnmetered()
        return chargingMet && networkMet
    }

    private fun isCharging(): Boolean {
        val battery = context.getSystemService(BatteryManager::class.java) ?: return false
        val status = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun isUnmetered(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
            ?: return false
        val network = connectivity.activeNetwork ?: return false
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        private const val TAG = "RunConditionMonitor"
    }
}
