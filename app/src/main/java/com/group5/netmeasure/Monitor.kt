package com.group5.netmeasure

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.SignalStrength
import android.telephony.TelephonyManager

/** Latest signal readings. Null = not available on this device / connection. */
class Signal(
    val wifiRssi: Int?,
    val wifiFreq: Int?,
    val wifiLink: Int?,
    val rssiSource: String,
    val cellLevel: Int?,
    val cellTech: String
)

/** Snapshot of the active network. type is WIFI, MOBILE, ETHERNET, BLUETOOTH, VPN, OTHER or NONE. */
class ConnInfo(val type: String, val handle: Long, val validated: Boolean, val vpn: Boolean)

/**
 * Wi-Fi:   Android 12+ (Xiaomi Pad 6) -> WifiInfo taken from NetworkCapabilities.transportInfo
 *          older (Huawei GR5, Android 7) -> WifiManager.getConnectionInfo()
 *          both read WifiInfo.getRssi() (dBm).
 * Mobile:  TelephonyManager + PhoneStateListener.onSignalStrengthsChanged() -> SignalStrength.getLevel() (0-4).
 * Changes: ConnectivityManager default-network callback (API 24+) counts and logs lost/restored/changed connections.
 */
class Monitor(context: Context, private val onEvent: (String) -> Unit) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    val hasTelephony: Boolean = tm != null && app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    /** Incremented on every lost / restored / transport-changed event. A session compares it before and after. */
    @Volatile
    var changes: Int = 0
        private set

    @Volatile
    private var lastTransport: String = ""

    @Volatile
    private var latestWifi: WifiInfo? = null

    @Volatile
    private var cellLevel: Int? = null

    private val defaultCb = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            changes++
            onEvent("DEFAULT_NETWORK_AVAILABLE")
        }

        override fun onLost(network: Network) {
            changes++
            lastTransport = ""
            onEvent("DEFAULT_NETWORK_LOST")
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val t = transportName(caps) + (if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) "+VPN" else "")
            if (t != lastTransport) {
                lastTransport = t
                changes++
                onEvent("DEFAULT_TRANSPORT=" + t)
            }
        }
    }

    private val wifiCb = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            latestWifi = caps.transportInfo as? WifiInfo
        }

        override fun onLost(network: Network) {
            latestWifi = null
        }
    }

    @Suppress("DEPRECATION")
    private val phoneListener = object : PhoneStateListener() {
        override fun onSignalStrengthsChanged(signalStrength: SignalStrength?) {
            cellLevel = signalStrength?.level
        }
    }

    @Suppress("DEPRECATION")
    fun start() {
        try {
            cm.registerDefaultNetworkCallback(defaultCb)
        } catch (e: Exception) {
            onEvent("CALLBACK_ERROR " + e.javaClass.simpleName)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                cm.registerNetworkCallback(req, wifiCb)
            } catch (e: Exception) {
                onEvent("WIFI_CALLBACK_ERROR " + e.javaClass.simpleName)
            }
        }
        if (hasTelephony) {
            try {
                tm?.listen(phoneListener, PhoneStateListener.LISTEN_SIGNAL_STRENGTHS)
            } catch (e: Exception) {
                onEvent("PHONE_LISTENER_ERROR " + e.javaClass.simpleName)
            }
        }
    }

    @Suppress("DEPRECATION")
    fun stop() {
        try { cm.unregisterNetworkCallback(defaultCb) } catch (e: Exception) { }
        if (Build.VERSION.SDK_INT >= 31) {
            try { cm.unregisterNetworkCallback(wifiCb) } catch (e: Exception) { }
        }
        if (hasTelephony) {
            try { tm?.listen(phoneListener, PhoneStateListener.LISTEN_NONE) } catch (e: Exception) { }
        }
    }

    fun activeConn(): ConnInfo {
        return try {
            val n = cm.activeNetwork ?: return ConnInfo("NONE", 0L, false, false)
            val caps = cm.getNetworkCapabilities(n) ?: return ConnInfo("NONE", n.networkHandle, false, false)
            ConnInfo(
                transportName(caps),
                n.networkHandle,
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            )
        } catch (e: Exception) {
            ConnInfo("NONE", 0L, false, false)
        }
    }

    fun signal(): Signal {
        var rssi: Int? = null
        var freq: Int? = null
        var link: Int? = null
        var src = ""
        try {
            val cached: WifiInfo? = if (Build.VERSION.SDK_INT >= 31) latestWifi else null
            if (cached != null && cached.rssi > -127) {
                rssi = cached.rssi
                freq = cached.frequency
                link = cached.linkSpeed
                src = "NETWORK_CAPABILITIES"
            } else {
                @Suppress("DEPRECATION")
                val w = wm?.connectionInfo
                if (w != null && w.rssi > -127) {
                    rssi = w.rssi
                    freq = w.frequency
                    link = w.linkSpeed
                    src = "WIFI_MANAGER"
                }
            }
        } catch (e: Exception) {
            src = "ERROR_" + e.javaClass.simpleName
        }
        return Signal(rssi, freq, link, src, if (hasTelephony) cellLevel else null, cellTech())
    }

    private fun cellTech(): String {
        if (!hasTelephony) return "NONE"
        return try {
            techName(tm?.dataNetworkType ?: 0)
        } catch (e: SecurityException) {
            "NO_PERMISSION"
        } catch (e: Exception) {
            "UNKNOWN"
        }
    }

    private fun techName(t: Int): String = when (t) {
        0 -> "UNKNOWN"
        1 -> "GPRS"
        2 -> "EDGE"
        3 -> "UMTS"
        8 -> "HSDPA"
        9 -> "HSUPA"
        10 -> "HSPA"
        13 -> "LTE"
        15 -> "HSPA+"
        19 -> "LTE_CA"
        20 -> "NR"
        else -> "TYPE_" + t
    }

    companion object {
        fun transportName(c: NetworkCapabilities): String = when {
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "MOBILE"
            c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            c.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "BLUETOOTH"
            c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "OTHER"
        }
    }
}
