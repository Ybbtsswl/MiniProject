package com.example.miniproject.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object NetworkMonitor {
    private const val TAG = "NetworkMonitor"

    private val _online = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _online.asStateFlow()

    @Volatile private var manager: ConnectivityManager? = null
    private var hasNet = true
    private var failed = false
    private var backOnline: (() -> Unit)? = null

    @Synchronized
    fun start(context: Context, onBackOnline: () -> Unit) {
        if (manager != null) return
        backOnline = onBackOnline
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            manager = cm
            hasNet = hasInternet(cm)
            publish()
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    hasNet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) failed = false
                    publish()
                }

                override fun onLost(network: Network) {
                    hasNet = false
                    publish()
                }
            })
        } catch (e: SecurityException) {
            Log.w(TAG, "Add ACCESS_NETWORK_STATE to AndroidManifest.xml", e)
            manager = null
            hasNet = true
            publish()
        }
    }

    fun isOnlineNow(): Boolean {
        val cm = manager ?: return true
        return try {
            hasInternet(cm)
        } catch (e: Exception) {
            true
        }
    }

    fun reportReachable(ok: Boolean) {
        synchronized(this) { failed = !ok }
        publish()
    }

    private fun hasInternet(cm: ConnectivityManager): Boolean {
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    @Synchronized
    private fun publish() {
        val value = hasNet && !failed
        val was = _online.value
        _online.value = value
        if (!was && value) backOnline?.invoke()
    }
}
