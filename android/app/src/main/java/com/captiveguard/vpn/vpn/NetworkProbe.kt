package com.captiveguard.vpn.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.captiveguard.vpn.data.NetworkSnapshot
import com.captiveguard.vpn.data.TransportType
import com.captiveguard.vpn.data.TrustedSsidParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class CorporateCheckResult(
    val isCorporate: Boolean,
    val resolvedVpnIp: String?,
    val publicIp: String?,
    val probeReady: Boolean
)

data class NetworkState(
    val snapshot: NetworkSnapshot = NetworkSnapshot(),
    val physicalNetwork: Network? = null
)

internal data class PhysicalNetworkCandidate<T>(
    val handle: T,
    val transport: TransportType,
    val isValidated: Boolean,
    val hasCaptivePortal: Boolean
)

internal object PhysicalNetworkSelector {
    fun <T> selectBest(candidates: List<PhysicalNetworkCandidate<T>>): PhysicalNetworkCandidate<T>? {
        return candidates.minByOrNull { rank(it) }
    }

    private fun <T> rank(candidate: PhysicalNetworkCandidate<T>): Int {
        val validationBucket = if (candidate.isValidated) 0 else 10
        val transportRank = when (candidate.transport) {
            TransportType.WIFI -> 0
            TransportType.ETHERNET -> 1
            TransportType.CELLULAR -> 2
            TransportType.OTHER -> 3
            TransportType.NONE -> 4
        }
        return validationBucket + transportRank
    }
}

internal fun hasMaterialNetworkChange(previous: NetworkSnapshot, current: NetworkSnapshot): Boolean {
    return previous != current
}

class NetworkProbe(private val context: Context) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val stateRef = AtomicReference(NetworkState())
    private val _networkChanges = MutableSharedFlow<NetworkState>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val networkChanges: SharedFlow<NetworkState> = _networkChanges.asSharedFlow()
    private var registered = false

    private val networkCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onAvailable(network: Network) = refreshNetworkState(notifyOnChange = true)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshNetworkState(notifyOnChange = true)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refreshNetworkState(notifyOnChange = true)
            override fun onLost(network: Network) = refreshNetworkState(notifyOnChange = true)
        }
    } else {
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshNetworkState(notifyOnChange = true)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshNetworkState(notifyOnChange = true)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refreshNetworkState(notifyOnChange = true)
            override fun onLost(network: Network) = refreshNetworkState(notifyOnChange = true)
        }
    }

    fun start() {
        if (registered) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            connectivityManager.registerNetworkCallback(request, networkCallback)
            registered = true
        } catch (_: Exception) {
            registered = false
        }
        refreshNetworkState(notifyOnChange = false)
    }

    fun stop() {
        if (!registered) return
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
            // Ignore unregister errors during teardown.
        }
        registered = false
    }

    fun getState(): NetworkState {
        refreshNetworkState(notifyOnChange = false)
        return stateRef.get()
    }

    fun getCurrentPhysicalNetwork(): Network? {
        return getState().physicalNetwork
    }

    fun getSnapshot(): NetworkSnapshot {
        return getState().snapshot
    }

    @Suppress("DEPRECATION")
    private fun refreshNetworkState(notifyOnChange: Boolean = false) {
        val allNetworks = try {
            connectivityManager.allNetworks.toList()
        } catch (_: Exception) {
            emptyList()
        }

        val candidates = mutableListOf<PhysicalNetworkCandidate<Pair<Network, NetworkCapabilities>>>()

        for (network in allNetworks) {
            val caps = connectivityManager.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val transport = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> TransportType.WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> TransportType.ETHERNET
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> TransportType.CELLULAR
                else -> TransportType.OTHER
            }
            candidates.add(
                PhysicalNetworkCandidate(
                    handle = network to caps,
                    transport = transport,
                    isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    hasCaptivePortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                )
            )
        }

        val selected = PhysicalNetworkSelector.selectBest(candidates)
        if (selected == null) {
            val emptyState = NetworkState()
            val previous = stateRef.getAndSet(emptyState)
            if (notifyOnChange && (hasMaterialNetworkChange(previous.snapshot, emptyState.snapshot) ||
                    previous.physicalNetwork != emptyState.physicalNetwork)
            ) {
                _networkChanges.tryEmit(emptyState)
            }
            return
        }

        val (chosen, chosenCaps) = selected.handle
        val transport = selected.transport
        val linkProps = connectivityManager.getLinkProperties(chosen)

        val ssid = if (transport == TransportType.WIFI) {
            extractSsid(chosenCaps)
        } else {
            ""
        }

        val localIpv4 = linkProps?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
            ?.address
            ?.hostAddress
            ?: ""

        val defaultGatewayIpv4 = linkProps?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway
            ?.hostAddress
            ?: ""

        val dnsServers = linkProps?.dnsServers
            ?.mapNotNull { it.hostAddress }
            ?: emptyList()

        val snapshot = NetworkSnapshot(
            networkId = chosen.networkHandle.toString(),
            ssid = ssid,
            transport = transport,
            localIpv4 = localIpv4,
            defaultGatewayIpv4 = defaultGatewayIpv4,
            dnsServers = dnsServers,
            hasCaptivePortal = selected.hasCaptivePortal,
            isValidated = selected.isValidated
        )
        val nextState = NetworkState(snapshot = snapshot, physicalNetwork = chosen)
        val previous = stateRef.getAndSet(nextState)
        if (notifyOnChange && (hasMaterialNetworkChange(previous.snapshot, nextState.snapshot) ||
                previous.physicalNetwork != nextState.physicalNetwork)
        ) {
            _networkChanges.tryEmit(nextState)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSsid(caps: NetworkCapabilities): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = caps.transportInfo as? WifiInfo
            val normalized = TrustedSsidParser.normalizeSsid(info?.ssid)
            if (normalized.isNotEmpty()) return normalized
        }
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            TrustedSsidParser.normalizeSsid(wifiManager?.connectionInfo?.ssid)
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Checks whether the device is physically inside the corporate network (`VPN_HOST` match).
     * Explicitly binds DNS and HTTP probes to the underlying physical [Network] so results are
     * accurate even while the WireGuard tunnel is up.
     */
    suspend fun checkCorporateNetwork(
        vpnHost: String,
        snapshot: NetworkSnapshot,
        physicalNetwork: Network?
    ): CorporateCheckResult = withContext(Dispatchers.IO) {
        if (!snapshot.isValidated) {
            return@withContext CorporateCheckResult(
                isCorporate = false,
                resolvedVpnIp = null,
                publicIp = null,
                probeReady = false
            )
        }

        val host = vpnHost.trim()
        if (host.isEmpty()) {
            return@withContext CorporateCheckResult(
                isCorporate = false,
                resolvedVpnIp = null,
                publicIp = null,
                probeReady = true
            )
        }

        val resolvedIp = resolveIpv4(host, physicalNetwork)
        if (resolvedIp != null && snapshot.defaultGatewayIpv4 == resolvedIp) {
            return@withContext CorporateCheckResult(
                isCorporate = true,
                resolvedVpnIp = resolvedIp,
                publicIp = null,
                probeReady = true
            )
        }

        val publicIp = fetchPublicIpv4(physicalNetwork)
        if (resolvedIp == null || publicIp == null) {
            return@withContext CorporateCheckResult(
                isCorporate = false,
                resolvedVpnIp = resolvedIp,
                publicIp = publicIp,
                probeReady = false
            )
        }

        CorporateCheckResult(
            isCorporate = resolvedIp == publicIp,
            resolvedVpnIp = resolvedIp,
            publicIp = publicIp,
            probeReady = true
        )
    }

    fun resolveIpv4(host: String, physicalNetwork: Network?): String? {
        if (IPV4_REGEX.matches(host)) return host
        val candidates = linkedSetOf<Network>()
        if (physicalNetwork != null) {
            candidates.add(physicalNetwork)
        }
        candidates.addAll(getValidatedPhysicalNetworks())
        if (candidates.isEmpty()) {
            return try {
                InetAddress.getAllByName(host).firstOrNull { it is Inet4Address }?.hostAddress
            } catch (_: Exception) {
                null
            }
        }
        for (network in candidates) {
            try {
                val resolved = network.getAllByName(host).firstOrNull { it is Inet4Address }?.hostAddress
                if (resolved != null) return resolved
            } catch (_: Exception) {
                // Try next validated physical network.
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun getValidatedPhysicalNetworks(): List<Network> {
        val allNetworks = try {
            connectivityManager.allNetworks.toList()
        } catch (_: Exception) {
            emptyList()
        }
        return allNetworks.filter { network ->
            val caps = connectivityManager.getNetworkCapabilities(network) ?: return@filter false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }

    private fun fetchPublicIpv4(physicalNetwork: Network?): String? {
        val builder = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
        if (physicalNetwork != null) {
            builder.socketFactory(physicalNetwork.socketFactory)
            builder.dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return physicalNetwork.getAllByName(hostname).toList()
                }
            })
        }
        val client = builder.build()

        for (url in PUBLIC_IP_URLS) {
            try {
                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string()?.trim().orEmpty()
                        if (IPV4_REGEX.matches(body)) {
                            return body
                        }
                    }
                }
            } catch (_: Exception) {
                // Try fallback URL.
            }
        }
        return null
    }

    companion object {
        private val IPV4_REGEX = Regex("""^(?:\d{1,3}\.){3}\d{1,3}$""")
        private val PUBLIC_IP_URLS = listOf(
            "https://api.ipify.org",
            "https://ifconfig.me/ip"
        )
    }
}
