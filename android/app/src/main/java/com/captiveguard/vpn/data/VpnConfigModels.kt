package com.captiveguard.vpn.data

import com.captiveguard.vpn.vpn.VpnPolicyState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class TransportType {
    WIFI,
    CELLULAR,
    ETHERNET,
    OTHER,
    NONE
}

data class CaptiveGuardSettings(
    val wireGuardConfigRaw: String = "",
    val vpnHost: String = "",
    val wgGatewayIp: String = "",
    val allowManualStop: Boolean = false,
    val captiveTimeoutSeconds: Int = DEFAULT_CAPTIVE_TIMEOUT_SECONDS,
    val trustedSsidsRaw: String = "",
    val adultAppGuardEnabled: Boolean = true,
    val playStoreCountry: String = "BR",
    val playStoreLanguage: String = "pt_BR",
    val blockMature17Plus: Boolean = false,
    val allowlistedPackagesRaw: String = "",
    val disallowSafeBoot: Boolean = true,
    val disallowModifyAccounts: Boolean = false,
    val syncIntervalSeconds: Int = DEFAULT_SYNC_INTERVAL_SECONDS,
    val uiReadOnly: Boolean = false,
    val allowSelfDeprovision: Boolean = false
) {
    val trustedSsids: Set<String>
        get() = TrustedSsidParser.parseList(trustedSsidsRaw)

    val allowlistedPackages: Set<String>
        get() = TrustedSsidParser.parseList(allowlistedPackagesRaw)

    val clampedCaptiveTimeoutSeconds: Int
        get() = captiveTimeoutSeconds.coerceIn(MIN_CAPTIVE_TIMEOUT_SECONDS, MAX_CAPTIVE_TIMEOUT_SECONDS)

    val clampedSyncIntervalSeconds: Int
        get() = syncIntervalSeconds.coerceIn(MIN_SYNC_INTERVAL_SECONDS, MAX_SYNC_INTERVAL_SECONDS)

    companion object {
        const val DEFAULT_CAPTIVE_TIMEOUT_SECONDS = 300
        const val MIN_CAPTIVE_TIMEOUT_SECONDS = 60
        const val MAX_CAPTIVE_TIMEOUT_SECONDS = 3600
        const val DEFAULT_SYNC_INTERVAL_SECONDS = 900
        const val MIN_SYNC_INTERVAL_SECONDS = 60
        const val MAX_SYNC_INTERVAL_SECONDS = 86_400
    }
}

object TrustedSsidParser {
    private const val UNKNOWN_SSID = "<unknown ssid>"

    /**
     * Parses a newline-separated config file (matching trusted-ssids.conf on desktop),
     * stripping CR characters, whitespace, blank lines, and `#` comments.
     */
    fun parseList(raw: String): Set<String> {
        val result = linkedSetOf<String>()
        raw.replace("\r", "").lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                result.add(trimmed)
            }
        }
        return result
    }

    /**
     * Normalizes an Android Wi-Fi SSID (strips surrounding quotes and converts
     * `<unknown ssid>` to an empty string).
     */
    fun normalizeSsid(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        val unquoted = if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        return if (unquoted.equals(UNKNOWN_SSID, ignoreCase = true)) "" else unquoted.trim()
    }
}

data class NetworkSnapshot(
    val networkId: String = "",
    val ssid: String = "",
    val transport: TransportType = TransportType.NONE,
    val localIpv4: String = "",
    val defaultGatewayIpv4: String = "",
    val dnsServers: List<String> = emptyList(),
    val hasCaptivePortal: Boolean = false,
    val isValidated: Boolean = false
) {
    val hasNetwork: Boolean
        get() = transport != TransportType.NONE && networkId.isNotEmpty()

    val baseSignature: String
        get() = "$networkId|$defaultGatewayIpv4|$ssid"

    val signature: String
        get() = "$baseSignature|${if (isValidated) "v1" else "v0"}"
}

data class DeviceOwnerStatus(
    val isDeviceOwner: Boolean = false,
    val isDeviceAdmin: Boolean = false,
    val alwaysOnPackage: String = "",
    val alwaysOnConfigured: Boolean = false,
    val lockdownEnabled: Boolean = false,
    val disallowConfigVpn: Boolean = false,
    val disallowConfigPrivateDns: Boolean = false,
    val privateDnsOff: Boolean = false,
    val disallowModifyAccounts: Boolean = false,
    val uninstallBlocked: Boolean = false,
    val userControlDisabled: Boolean = false,
    val disallowConfigLocation: Boolean = false,
    val disallowSafeBoot: Boolean = false
)

data class RuntimeStatus(
    val policyState: VpnPolicyState = VpnPolicyState.NO_NETWORK,
    val vpnConnected: Boolean = false,
    val vpnTunnelUp: Boolean = false,
    val killSwitchActive: Boolean = false,
    val captiveElapsedSeconds: Int = 0,
    val captiveTimeoutSeconds: Int = CaptiveGuardSettings.DEFAULT_CAPTIVE_TIMEOUT_SECONDS,
    val isOnCorporateNetwork: Boolean = false,
    val isTrustedSsid: Boolean = false,
    val networkSnapshot: NetworkSnapshot = NetworkSnapshot(),
    val publicIpv4: String = "",
    val wgAddress: String = "",
    val wgDns: String = "",
    val lastHandshakeEpochMs: Long = 0L,
    val deviceOwnerStatus: DeviceOwnerStatus = DeviceOwnerStatus(),
    val manualStopLocked: Boolean = true,
    val statusReason: String = "",
    val lastScanEpochMs: Long = 0L,
    val isScanningApps: Boolean = false,
    val cloudConfigured: Boolean = false,
    val detectedGoogleAccount: String = "",
    val lastCloudSyncEpochMs: Long = 0L,
    val lastCloudSyncStatus: String = "",
    val isSyncingCloud: Boolean = false,
    val isPolicyReadOnly: Boolean = false,
    val monitorServiceRunning: Boolean = false,
    val serviceHeartbeat: ServiceHeartbeat = ServiceHeartbeat(),
    val canSelfDeprovision: Boolean = false
)

enum class EventCategory {
    VPN,
    NETWORK,
    DEVICE_OWNER,
    APP_GUARD,
    CLOUD
}

data class EventLogEntry(
    val timestampMs: Long,
    val category: EventCategory,
    val message: String
) {
    fun formattedTime(): String {
        return FORMATTER.format(Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()))
    }

    companion object {
        private val FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}

class EventLogStore(private val maxEntries: Int = 500) {
    private val _entries = MutableStateFlow<List<EventLogEntry>>(emptyList())
    val entries: StateFlow<List<EventLogEntry>> = _entries.asStateFlow()

    fun add(category: EventCategory, message: String) {
        runCatching { android.util.Log.i("CaptiveGuard", "[${category.name}] $message") }
        val entry = EventLogEntry(
            timestampMs = System.currentTimeMillis(),
            category = category,
            message = message
        )
        _entries.update { current ->
            val updated = ArrayList<EventLogEntry>(minOf(current.size + 1, maxEntries))
            updated.add(entry)
            val copyCount = minOf(current.size, maxEntries - 1)
            for (i in 0 until copyCount) {
                updated.add(current[i])
            }
            updated
        }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}

class RuntimeStatusHolder {
    private val _status = MutableStateFlow(RuntimeStatus())
    val status: StateFlow<RuntimeStatus> = _status.asStateFlow()

    fun update(transform: (RuntimeStatus) -> RuntimeStatus) {
        _status.update(transform)
    }
}
