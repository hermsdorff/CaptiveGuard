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

class NetworkProbe(private val context: Context) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val physicalNetworkRef = AtomicReference<Network?>(null)
    private val snapshotRef = AtomicReference(NetworkSnapshot())
    private var registered = false

    private val networkCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onAvailable(network: Network) = refreshNetworkState()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshNetworkState()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refreshNetworkState()
            override fun onLost(network: Network) = refreshNetworkState()
        }
    } else {
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refreshNetworkState()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshNetworkState()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refreshNetworkState()
            override fun onLost(network: Network) = refreshNetworkState()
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
        refreshNetworkState()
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

    fun getCurrentPhysicalNetwork(): Network? {
        refreshNetworkState()
        return physicalNetworkRef.get()
    }

    fun getSnapshot(): NetworkSnapshot {
        refreshNetworkState()
        return snapshotRef.get()
    }

    @Suppress("DEPRECATION")
    private fun refreshNetworkState() {
        val candidates = try {
            connectivityManager.allNetworks.toList()
        } catch (_: Exception) {
            emptyList()
        }

        // Pick the best active non-VPN physical network (prefer Wi-Fi > Ethernet > Cellular).
        var chosen: Network? = null
        var chosenCaps: NetworkCapabilities? = null
        var chosenPriority = Int.MAX_VALUE

        for (network in candidates) {
            val caps = connectivityManager.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            val priority = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 0
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 1
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 2
                else -> 3
            }
            if (priority < chosenPriority) {
                chosenPriority = priority
                chosen = network
                chosenCaps = caps
            }
        }

        if (chosen == null || chosenCaps == null) {
            physicalNetworkRef.set(null)
            snapshotRef.set(NetworkSnapshot())
            return
        }

        val linkProps = connectivityManager.getLinkProperties(chosen)
        val transport = when {
            chosenCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> TransportType.WIFI
            chosenCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> TransportType.ETHERNET
            chosenCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> TransportType.CELLULAR
            else -> TransportType.OTHER
        }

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

        val hasCaptivePortal = chosenCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        val isValidated = chosenCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        physicalNetworkRef.set(chosen)
        snapshotRef.set(
            NetworkSnapshot(
                networkId = chosen.networkHandle.toString(),
                ssid = ssid,
                transport = transport,
                localIpv4 = localIpv4,
                defaultGatewayIpv4 = defaultGatewayIpv4,
                dnsServers = dnsServers,
                hasCaptivePortal = hasCaptivePortal,
                isValidated = isValidated
            )
        )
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
        return try {
            val addresses = physicalNetwork?.getAllByName(host) ?: InetAddress.getAllByName(host)
            addresses.firstOrNull { it is Inet4Address }?.hostAddress
        } catch (_: Exception) {
            null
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

    /**
     * Checks whether the optional `WG_GW` gateway IP responds to ICMP ping inside the tunnel.
     */
    suspend fun checkWgGatewayReachable(wgGatewayIp: String): Boolean = withContext(Dispatchers.IO) {
        val target = wgGatewayIp.trim()
        if (target.isEmpty()) return@withContext false
        if (!SAFE_HOST_REGEX.matches(target)) return@withContext false
        val pingOk = try {
            val proc = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "2", target)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false
            } else {
                proc.exitValue() == 0
            }
        } catch (_: Exception) {
            false
        }
        if (pingOk) return@withContext true

        return@withContext try {
            InetAddress.getByName(target).isReachable(2000)
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private val IPV4_REGEX = Regex("""^(?:\d{1,3}\.){3}\d{1,3}$""")
        private val SAFE_HOST_REGEX = Regex("""^[a-zA-Z0-9._:-]+$""")
        private val PUBLIC_IP_URLS = listOf(
            "https://api.ipify.org",
            "https://ifconfig.me/ip"
        )
    }
}
