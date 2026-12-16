package io.syncserve.app.git

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log

/**
 * Advertises the Git server on the local network via mDNS/DNS-SD
 * (`_syncserve._tcp.`) so a laptop companion can find the phone without
 * any fixed IP configuration. The advertisement follows the phone's
 * current address: when the DHCP lease changes, the new address is
 * advertised automatically.
 *
 * TXT records deliberately carry NO secret: the pairing token is only
 * shared out-of-band (QR code on the phone screen).
 *
 * This is the phone-as-server side of LAN discovery; the counterpart is
 * companion/syncserve-discover.py.
 */
class NsdAdvertiser(private val context: Context) {

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    /**
     * Registers the service. Safe to call repeatedly; an existing
     * registration is released first.
     */
    fun register(port: Int, instanceName: String) {
        if (nsdManager == null) {
            Log.w(TAG, "NsdManager unavailable - not advertising")
            return
        }
        unregister()
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = instanceName
            serviceType = SERVICE_TYPE
            setPort(port)
            // TXT: what a companion may discover about us without pairing.
            setAttribute("v", "1")
            setAttribute("proto", "git-http")
            setAttribute("path", "/")
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "Advertised as \"${serviceInfo.serviceName}\" $SERVICE_TYPE port $port")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "mDNS registration failed: code $errorCode")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "mDNS unregistration failed: code $errorCode")
            }
        }
        listener = registration
        runCatching {
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registration)
        }.onFailure { Log.w(TAG, "registerService threw", it) }
    }

    fun unregister() {
        val current = listener ?: return
        listener = null
        runCatching { nsdManager?.unregisterService(current) }
            .onFailure { Log.d(TAG, "unregisterService: ${it.message}") }
    }

    companion object {
        private const val TAG = "NsdAdvertiser"

        /** The DNS-SD service type SyncServe advertises; documented in
         * the README as the companion contract. */
        const val SERVICE_TYPE = "_syncserve._tcp."

        /** Human-friendly mDNS instance name for this phone. */
        fun defaultInstanceName(context: Context): String {
            val model = Build.MODEL ?: "Android"
            return "SyncServe Git on $model"
        }
    }
}
