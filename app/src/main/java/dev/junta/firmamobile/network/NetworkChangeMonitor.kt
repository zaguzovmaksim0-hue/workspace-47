package dev.junta.firmamobile.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class NetworkSnapshot(
    val hasInternet: Boolean = false,
    val isVpnActive: Boolean = false,
    val networkGeneration: Long = 0L,
)

internal class NetworkChangeMonitor(
    context: Context?,
    private val evictPool: () -> Unit = {
        BoundedPublicDns.SHARED_EPHEMERAL_CONNECTION_POOL.evictAll()
    },
) {
    private val appContext = context?.applicationContext
    private val connectivityManager: ConnectivityManager?
        get() = appContext?.getSystemService(ConnectivityManager::class.java)

    private val registered = AtomicBoolean(false)
    private val mutableSnapshot = MutableStateFlow(NetworkSnapshot())
    val snapshot: StateFlow<NetworkSnapshot> = mutableSnapshot.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val caps = runCatching { connectivityManager?.getNetworkCapabilities(network) }.getOrNull()
            val hasNet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: true
            val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ?: mutableSnapshot.value.isVpnActive
            recordNetworkChange(hasNet, isVpn, forceEvict = true)
        }

        override fun onLost(network: Network) {
            recordNetworkChange(hasInternet = false, isVpn = false, forceEvict = true)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            recordNetworkChange(
                hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                forceEvict = false,
            )
        }
    }

    fun start() {
        if (!registered.compareAndSet(false, true)) return
        val ok = runCatching {
            val manager = connectivityManager ?: return@runCatching false
            manager.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        if (!ok) registered.set(false)
    }

    fun stop() {
        if (!registered.compareAndSet(true, false)) return
        runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
    }

    internal fun recordNetworkChange(hasInternet: Boolean, isVpn: Boolean, forceEvict: Boolean) {
        val shouldEvict = synchronized(this) {
            val current = mutableSnapshot.value
            val evict = forceEvict || current.isVpnActive != isVpn
            mutableSnapshot.value = NetworkSnapshot(
                hasInternet = hasInternet,
                isVpnActive = isVpn,
                networkGeneration = if (evict) current.networkGeneration + 1L else current.networkGeneration,
            )
            evict
        }
        if (shouldEvict) runCatching { evictPool() }
    }
}
