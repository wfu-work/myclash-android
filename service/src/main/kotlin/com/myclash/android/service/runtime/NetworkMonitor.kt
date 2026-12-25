package com.myclash.android.service.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PowerManager
import android.os.Handler
import android.os.Looper

internal class NetworkMonitor(
    private val context: Context,
    private val onPhysicalNetworkChanged: (PhysicalNetwork) -> Unit,
    private val onScreenInteractiveChanged: (Boolean) -> Unit,
) {
    private val cm: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)
    private val pm: PowerManager? = context.getSystemService(PowerManager::class.java)
    @Volatile private var registration: PhysicalNetworks? = null

    private val handler = Handler(Looper.getMainLooper())

    // All map mutations and the default-network callback share the same looper.
    private inner class PhysicalNetworks : ConnectivityManager.NetworkCallback() {
        private val links = mutableMapOf<Network, PhysicalLink>()
        private var last: PhysicalNetwork? = null
        private var pending = false
        private val publish = Runnable {
            pending = false
            if (registration !== this) return@Runnable
            val defaultHandle = runCatching { cm?.activeNetwork?.networkHandle }.getOrNull()
            val next = selectPhysicalNetwork(links.values, defaultHandle, last?.handle)
            if (next != last) {
                last = next
                onPhysicalNetworkChanged(next)
            }
        }

        val defaultCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = schedule()
            override fun onLost(network: Network) = schedule()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = schedule()
        }

        fun schedule() {
            // Bound the wait even under a continuous stream of capability updates.
            if (registration === this && !pending) pending = handler.postDelayed(publish, 300L)
        }

        fun cancel() = handler.removeCallbacks(publish)

        override fun onAvailable(network: Network) {
            if (registration !== this) return
            links[network] = PhysicalLink(network.networkHandle)
            schedule()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            val link = links[network] ?: return
            val servers = linkProperties.dnsServers.mapNotNull { it.hostAddress?.takeIf(String::isNotBlank) }
            if (link.dns == servers) return
            links[network] = link.copy(dns = servers)
            schedule()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val link = links[network] ?: return
            val next = link.copy(
                wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                captive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            )
            if (link == next) return
            links[network] = next
            schedule()
        }

        override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
            val link = links[network] ?: return
            links[network] = link.copy(blocked = blocked)
            schedule()
        }

        override fun onLost(network: Network) {
            if (links.remove(network) != null) schedule()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (registration == null) return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenInteractiveChanged(false)
                Intent.ACTION_SCREEN_ON -> onScreenInteractiveChanged(true)
            }
        }
    }

    @Synchronized
    fun start() {
        if (registration != null) return
        val networkCallback = PhysicalNetworks()
        registration = networkCallback
        onScreenInteractiveChanged(pm?.isInteractive ?: true)

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching { cm?.registerNetworkCallback(request, networkCallback, handler) }
        runCatching { cm?.registerDefaultNetworkCallback(networkCallback.defaultCallback, handler) }
        handler.post { networkCallback.schedule() }

        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(screenReceiver, screenFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(screenReceiver, screenFilter)
            }
        }
    }

    @Synchronized
    fun stop() {
        val networkCallback = registration ?: return
        registration = null
        networkCallback.cancel()
        runCatching { cm?.unregisterNetworkCallback(networkCallback) }
        runCatching { cm?.unregisterNetworkCallback(networkCallback.defaultCallback) }
        runCatching { context.unregisterReceiver(screenReceiver) }
    }
}
