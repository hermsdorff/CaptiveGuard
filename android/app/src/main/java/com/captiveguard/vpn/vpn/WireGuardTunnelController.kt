package com.captiveguard.vpn.vpn

import android.content.Context
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.BufferedReader
import java.io.StringReader

data class TunnelHealth(
    val isUp: Boolean = false,
    val lastHandshakeEpochMs: Long = 0L,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L
)

data class TunnelSummary(
    val isUp: Boolean = false,
    val address: String = "",
    val dns: String = "",
    val lastHandshakeEpochMs: Long = 0L,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L
)

class WireGuardTunnelController(context: Context) {

    val backend: GoBackend = GoBackend(context.applicationContext)

    private val tunnel = object : Tunnel {
        @Volatile
        private var currentState: Tunnel.State = Tunnel.State.DOWN

        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            currentState = newState
        }

        fun cachedState(): Tunnel.State = currentState
    }

    private var lastConfigRaw: String = ""
    private val metadataLock = Any()
    private var cachedMetadataSanitizedConfig: String = ""
    private var cachedAddress: String = ""
    private var cachedDns: String = ""

    fun validateConfig(configRaw: String): Result<Config> {
        val sanitized = sanitizeConfig(configRaw)
        if (sanitized.isBlank()) {
            return Result.failure(IllegalArgumentException("WireGuard configuration is empty"))
        }
        return runCatching {
            Config.parse(BufferedReader(StringReader(sanitized)))
        }
    }

    fun isTunnelUp(): Boolean {
        return try {
            backend.getState(tunnel) == Tunnel.State.UP
        } catch (_: Exception) {
            false
        }
    }

    fun bringUp(configRaw: String, resolvedEndpointIp: String? = null): Result<Unit> {
        return runCatching {
            val sanitized = prepareConfigForBackend(configRaw, resolvedEndpointIp)
            val config = Config.parse(BufferedReader(StringReader(sanitized)))
            lastConfigRaw = sanitizeConfig(configRaw)
            if (backend.getState(tunnel) != Tunnel.State.UP) {
                backend.setState(tunnel, Tunnel.State.UP, config)
            }
            Unit
        }
    }

    fun bringDown(): Result<Unit> {
        return runCatching {
            if (backend.getState(tunnel) != Tunnel.State.DOWN) {
                backend.setState(tunnel, Tunnel.State.DOWN, null)
            }
            Unit
        }
    }

    /**
     * Re-applies the WireGuard config to force DNS re-resolution of the peer endpoint
     * (mirrors `refresh_wg_endpoint` in `vpn-watchdog.sh`).
     */
    fun refreshEndpoint(configRaw: String, resolvedEndpointIp: String? = null): Result<Unit> {
        val baseRaw = configRaw.ifBlank { lastConfigRaw }
        val sanitizedBase = sanitizeConfig(baseRaw)
        if (sanitizedBase.isBlank()) {
            return Result.failure(IllegalStateException("No WireGuard config available to refresh"))
        }
        return runCatching {
            val effective = prepareConfigForBackend(sanitizedBase, resolvedEndpointIp)
            val config = Config.parse(BufferedReader(StringReader(effective)))
            lastConfigRaw = sanitizedBase
            backend.setState(tunnel, Tunnel.State.UP, config)
            Unit
        }
    }

    fun getTunnelHealth(): TunnelHealth {
        val up = isTunnelUp()
        if (!up) {
            return TunnelHealth(isUp = false)
        }
        var latestHandshake = 0L
        var rx = 0L
        var tx = 0L
        runCatching {
            val stats = backend.getStatistics(tunnel)
            for (peerKey in stats.peers()) {
                val peer = stats.peer(peerKey) ?: continue
                if (peer.latestHandshakeEpochMillis > latestHandshake) {
                    latestHandshake = peer.latestHandshakeEpochMillis
                }
                rx += peer.rxBytes
                tx += peer.txBytes
            }
        }
        return TunnelHealth(
            isUp = true,
            lastHandshakeEpochMs = latestHandshake,
            rxBytes = rx,
            txBytes = tx
        )
    }

    private fun getCachedConfigMetadata(configRaw: String): Pair<String, String> {
        val sanitized = sanitizeConfig(configRaw)
        synchronized(metadataLock) {
            if (sanitized == cachedMetadataSanitizedConfig) {
                return cachedAddress to cachedDns
            }
            var address = ""
            var dns = ""
            if (sanitized.isNotBlank()) {
                runCatching {
                    val cfg = Config.parse(BufferedReader(StringReader(sanitized)))
                    address = cfg.`interface`.addresses.joinToString(", ") { it.toString() }
                    dns = cfg.`interface`.dnsServers.joinToString(", ") { it.hostAddress ?: "" }
                }
            }
            cachedMetadataSanitizedConfig = sanitized
            cachedAddress = address
            cachedDns = dns
            return address to dns
        }
    }

    fun getTunnelSummary(
        configRaw: String,
        health: TunnelHealth = getTunnelHealth()
    ): TunnelSummary {
        val (address, dns) = getCachedConfigMetadata(configRaw)
        return TunnelSummary(
            isUp = health.isUp,
            address = address,
            dns = dns,
            lastHandshakeEpochMs = health.lastHandshakeEpochMs,
            rxBytes = health.rxBytes,
            txBytes = health.txBytes
        )
    }

    companion object {
        const val TUNNEL_NAME = "wg0"

        private val LINUX_ONLY_DIRECTIVE_REGEX = Regex(
            """^\s*(PostUp|PreUp|PostDown|PreDown|SaveConfig|Table)\s*=""",
            RegexOption.IGNORE_CASE
        )

        private val ENDPOINT_LINE_REGEX = Regex(
            """^(\s*Endpoint\s*=\s*)(\[[^\]]+\]|[^:\s]+)(:\d+\s*)$""",
            RegexOption.IGNORE_CASE
        )

        private val IPV4_LITERAL_REGEX = Regex("""^(?:\d{1,3}\.){3}\d{1,3}$""")

        /**
         * Strips Linux-only `wg-quick` directives rejected by WireGuard's Android parser.
         */
        fun sanitizeConfig(raw: String): String {
            if (raw.isBlank()) return ""
            return raw.replace("\r", "")
                .lineSequence()
                .filterNot { LINUX_ONLY_DIRECTIVE_REGEX.containsMatchIn(it) }
                .joinToString("\n")
                .trim()
        }

        /**
         * Returns the peer `Endpoint` hostname when it is a domain name (not an IPv4/IPv6 literal),
         * so the monitor service can resolve dynamic DNS updates over the physical network even
         * while Device Owner Lockdown blocks traffic through a stale tunnel.
         */
        fun extractEndpointHost(configRaw: String): String? {
            for (line in configRaw.replace("\r", "").lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("#")) continue
                val match = ENDPOINT_LINE_REGEX.matchEntire(line) ?: continue
                val host = match.groupValues[2].trim()
                if (host.startsWith("[") || IPV4_LITERAL_REGEX.matches(host)) {
                    return null
                }
                return host.ifEmpty { null }
            }
            return null
        }

        /**
         * Replaces the `Endpoint` host in memory with a freshly resolved IPv4 address while
         * keeping the port and all other lines untouched.
         */
        fun rewriteEndpointHost(configRaw: String, resolvedIp: String): String {
            val cleanIp = resolvedIp.trim()
            if (!IPV4_LITERAL_REGEX.matches(cleanIp)) return configRaw
            return configRaw.replace("\r", "")
                .lineSequence()
                .joinToString("\n") { line ->
                    val match = ENDPOINT_LINE_REGEX.matchEntire(line)
                    if (match != null && !line.trim().startsWith("#")) {
                        "${match.groupValues[1]}${cleanIp}${match.groupValues[3]}"
                    } else {
                        line
                    }
                }
        }

        private fun prepareConfigForBackend(configRaw: String, resolvedEndpointIp: String?): String {
            val sanitized = sanitizeConfig(configRaw)
            return if (!resolvedEndpointIp.isNullOrBlank()) {
                rewriteEndpointHost(sanitized, resolvedEndpointIp)
            } else {
                sanitized
            }
        }
    }
}
