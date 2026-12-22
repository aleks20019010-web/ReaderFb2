package com.nightread.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log

/**
 * Проверка сетевого соединения.
 */
class SyncNetworkChecker(private val context: Context) {
    companion object {
        private const val TAG = "SYNC_NETWORK"
    }

    private fun getConnectivityManager(): ConnectivityManager? {
        return context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }

    @Suppress("DEPRECATION")
    private fun allNetworksSafe(cm: ConnectivityManager): Array<Network> = try {
        cm.allNetworks
    } catch (e: Exception) {
        Log.w(TAG, "Failed listing system networks", e)
        emptyArray()
    }

    fun isConnected(): Boolean {
        val cm = getConnectivityManager() ?: return false
        val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps != null && activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return true
        }
        val fallbackConnected = allNetworksSafe(cm).any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }
        if (!fallbackConnected) Log.w(TAG, "No internet connection detected")
        return fallbackConnected
    }

    fun isLocalOrInternetConnected(): Boolean {
        val cm = getConnectivityManager() ?: return false
        val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps != null && (
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                )
        ) {
            return true
        }
        val fallbackConnected = allNetworksSafe(cm).any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        if (!fallbackConnected) Log.w(TAG, "No local network or internet connection detected")
        return fallbackConnected
    }

    fun isVpnActive(): Boolean {
        val cm = getConnectivityManager() ?: return false
        val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
            return true
        }
        return allNetworksSafe(cm).any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }

    fun findLocalLanNetwork(): Network? {
        val cm = getConnectivityManager() ?: return null
        val networks = allNetworksSafe(cm)
        return networks.firstOrNull { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } ?: networks.firstOrNull { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
    }
}
