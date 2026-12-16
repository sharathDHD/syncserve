package io.syncserve.app.util

import java.util.Locale

/** Small formatting helpers shared by the UI. */
object Util {

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        var value = bytes.toDouble()
        var exponent = 0
        val units = arrayOf("KiB", "MiB", "GiB", "TiB")
        while (value >= 1024 && exponent < units.size - 1) {
            value /= 1024
            exponent++
        }
        return String.format(Locale.US, "%.1f %s", value, units[exponent])
    }

    fun formatDuration(totalSeconds: Long): String {
        val days = totalSeconds / 86_400
        val hours = (totalSeconds % 86_400) / 3_600
        val minutes = (totalSeconds % 3_600) / 60
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            else -> "${minutes}m"
        }
    }

    /** Short, human-friendly form of a Syncthing device id (7 characters). */
    fun shortDeviceId(deviceId: String): String = deviceId.take(7)

    /**
     * The phone's IPv4 address on the current Wi-Fi/LAN, or null when there
     * is none. Used to render clone URLs and the pairing QR code; the
     * address follows the network the phone is on (no fixed IPs anywhere).
     */
    fun localIpv4Address(): String? {
        return try {
            java.net.NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<java.net.Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }
}
