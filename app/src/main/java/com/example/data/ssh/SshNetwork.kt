package com.example.data.ssh

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// A new route can make a pending retry useful. Never tear down a healthy socket just
// because Android switched its default network (the SSH route may be through a VPN).
internal class SshNetwork {
    private val route = MutableStateFlow<Route?>(null)
    val state = route.asStateFlow()
    class Route(val online: Boolean, val handle: Long? = null)

    fun available(handle: Long? = null) { route.value = Route(true, handle) }
    fun lost(handle: Long? = null) {
        // A delayed loss for Wi-Fi must not mark its replacement (cellular/VPN) offline.
        val seen = route.value
        if (handle == null || handle == seen?.handle) route.compareAndSet(seen, Route(false))
    }
    fun reset() { route.value = null }

    suspend fun awaitRetry(waitMillis: Long) {
        val initial = route.value
        if (initial == null) kotlinx.coroutines.delay(waitMillis)
        else if (initial.online) {
            withTimeoutOrNull(waitMillis) { route.first { it !== initial } }
        }
        // Unknown means monitoring is unavailable. Retain ordinary bounded backoff.
        route.first { it?.online != false }
    }

    fun monitor(manager: ConnectivityManager): () -> Unit {
        val callback = object : ConnectivityManager.NetworkCallback() {
            @Volatile var active = true
            override fun onAvailable(network: Network) { synchronized(this) { if (active) available(network.networkHandle) } }
            override fun onLost(network: Network) { synchronized(this) { if (active) lost(network.networkHandle) } }
        }
        try {
            // Seed before registration. Callback delivery supplies subsequent changes,
            // including unvalidated LANs and VPNs. No external connectivity probe.
            val initial = manager.activeNetwork
            if (initial == null) lost() else available(initial.networkHandle)
            manager.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            reset()
            return {}
        }
        return {
            synchronized(callback) { callback.active = false; reset() }
            runCatching { manager.unregisterNetworkCallback(callback) }
            Unit
        }
    }
}
