package com.captiveguard.vpn.cloud

import com.captiveguard.vpn.data.CaptiveGuardSettings
import org.json.JSONArray
import org.json.JSONObject

data class CloudPolicyPayload(
    val schemaVersion: Int = 1,
    val accountEmail: String? = null,
    val vpnHost: String? = null,
    val wgGatewayIp: String? = null,
    val allowManualStop: Boolean? = null,
    val captiveTimeoutSeconds: Int? = null,
    val trustedSsids: List<String>? = null,
    val adultAppGuardEnabled: Boolean? = null,
    val playStoreCountry: String? = null,
    val playStoreLanguage: String? = null,
    val blockMature17Plus: Boolean? = null,
    val allowlistedPackages: List<String>? = null,
    val disallowSafeBoot: Boolean? = null,
    val disallowModifyAccounts: Boolean? = null,
    val syncIntervalSeconds: Int? = null,
    val uiReadOnly: Boolean = true,
    val allowSelfDeprovision: Boolean = false,
    val wireGuardConfigRaw: String? = null
) {
    fun applyTo(current: CaptiveGuardSettings): CaptiveGuardSettings {
        val nextTimeout = captiveTimeoutSeconds?.coerceIn(
            CaptiveGuardSettings.MIN_CAPTIVE_TIMEOUT_SECONDS,
            CaptiveGuardSettings.MAX_CAPTIVE_TIMEOUT_SECONDS
        ) ?: current.captiveTimeoutSeconds

        val nextSyncInterval = syncIntervalSeconds?.coerceIn(
            MIN_SYNC_INTERVAL_SECONDS,
            MAX_SYNC_INTERVAL_SECONDS
        ) ?: current.syncIntervalSeconds

        return current.copy(
            wireGuardConfigRaw = wireGuardConfigRaw?.takeIf { it.isNotBlank() } ?: current.wireGuardConfigRaw,
            vpnHost = vpnHost?.trim() ?: current.vpnHost,
            wgGatewayIp = wgGatewayIp?.trim() ?: current.wgGatewayIp,
            allowManualStop = allowManualStop ?: current.allowManualStop,
            captiveTimeoutSeconds = nextTimeout,
            trustedSsidsRaw = trustedSsids?.joinToString("\n") ?: current.trustedSsidsRaw,
            adultAppGuardEnabled = adultAppGuardEnabled ?: current.adultAppGuardEnabled,
            playStoreCountry = playStoreCountry?.trim()?.takeIf { it.isNotEmpty() } ?: current.playStoreCountry,
            playStoreLanguage = playStoreLanguage?.trim()?.takeIf { it.isNotEmpty() } ?: current.playStoreLanguage,
            blockMature17Plus = blockMature17Plus ?: current.blockMature17Plus,
            allowlistedPackagesRaw = allowlistedPackages?.joinToString("\n") ?: current.allowlistedPackagesRaw,
            disallowSafeBoot = disallowSafeBoot ?: current.disallowSafeBoot,
            disallowModifyAccounts = disallowModifyAccounts ?: current.disallowModifyAccounts,
            syncIntervalSeconds = nextSyncInterval,
            uiReadOnly = uiReadOnly,
            allowSelfDeprovision = allowSelfDeprovision
        )
    }

    companion object {
        const val MIN_SYNC_INTERVAL_SECONDS = 60
        const val MAX_SYNC_INTERVAL_SECONDS = 86_400
    }
}

/**
 * Pure-Kotlin parser for per-account JSON configs served by the OpenWrt CaptiveGuard API.
 */
object CloudConfigParser {

    private val LINUX_ONLY_DIRECTIVE_REGEX = Regex(
        """^\s*(PostUp|PreUp|PostDown|PreDown|SaveConfig|Table)\s*=""",
        RegexOption.IGNORE_CASE
    )

    fun parse(jsonText: String): Result<CloudPolicyPayload> = runCatching {
        val obj = JSONObject(jsonText)
        val wgRaw = parseWireGuardBlock(obj)

        CloudPolicyPayload(
            schemaVersion = obj.optInt("schema_version", 1),
            accountEmail = optNonBlankString(obj, "account_email"),
            vpnHost = if (obj.has("vpn_host")) obj.optString("vpn_host", "") else null,
            wgGatewayIp = if (obj.has("wg_gw")) obj.optString("wg_gw", "") else null,
            allowManualStop = optBooleanOrNull(obj, "allow_manual_stop"),
            captiveTimeoutSeconds = optIntOrNull(obj, "captive_timeout_seconds"),
            trustedSsids = optStringListOrNull(obj, "trusted_ssids"),
            adultAppGuardEnabled = optBooleanOrNull(obj, "adult_app_guard_enabled"),
            playStoreCountry = optNonBlankString(obj, "play_store_country"),
            playStoreLanguage = optNonBlankString(obj, "play_store_language"),
            blockMature17Plus = optBooleanOrNull(obj, "block_mature_17_plus"),
            allowlistedPackages = optStringListOrNull(obj, "allowlisted_packages"),
            disallowSafeBoot = optBooleanOrNull(obj, "disallow_safe_boot"),
            disallowModifyAccounts = optBooleanOrNull(obj, "disallow_modify_accounts"),
            syncIntervalSeconds = optIntOrNull(obj, "sync_interval_seconds")
                ?.coerceIn(
                    CloudPolicyPayload.MIN_SYNC_INTERVAL_SECONDS,
                    CloudPolicyPayload.MAX_SYNC_INTERVAL_SECONDS
                ),
            uiReadOnly = if (obj.has("ui_read_only")) obj.optBoolean("ui_read_only", true) else true,
            allowSelfDeprovision = obj.opt("allow_self_deprovision") == true,
            wireGuardConfigRaw = wgRaw
        )
    }

    private fun parseWireGuardBlock(root: JSONObject): String? {
        if (!root.has("wireguard") || root.isNull("wireguard")) return null
        val wgObj = root.optJSONObject("wireguard") ?: return null

        val raw = wgObj.optString("config_raw", "").trim()
        if (raw.isNotEmpty()) {
            return stripLinuxOnlyDirectives(raw)
        }

        val privateKey = wgObj.optString("private_key", "").trim()
        val address = wgObj.optString("address", "").trim()
        val peerPublicKey = wgObj.optString("peer_public_key", "").trim()
        val endpoint = wgObj.optString("endpoint", "").trim()
        if (privateKey.isEmpty() || address.isEmpty() || peerPublicKey.isEmpty() || endpoint.isEmpty()) {
            return null
        }

        val dns = wgObj.optString("dns", "").trim()
        val mtu = wgObj.optInt("mtu", 0)
        val presharedKey = wgObj.optString("preshared_key", "").trim()
        val allowedIps = wgObj.optString("allowed_ips", "0.0.0.0/0, ::/0").trim()
            .ifEmpty { "0.0.0.0/0, ::/0" }
        val keepalive = wgObj.optInt("persistent_keepalive", 25)

        val sb = StringBuilder()
        sb.appendLine("[Interface]")
        sb.appendLine("PrivateKey = $privateKey")
        sb.appendLine("Address = $address")
        if (dns.isNotEmpty()) sb.appendLine("DNS = $dns")
        if (mtu > 0) sb.appendLine("MTU = $mtu")
        sb.appendLine()
        sb.appendLine("[Peer]")
        sb.appendLine("PublicKey = $peerPublicKey")
        if (presharedKey.isNotEmpty()) sb.appendLine("PresharedKey = $presharedKey")
        sb.appendLine("Endpoint = $endpoint")
        sb.appendLine("AllowedIPs = $allowedIps")
        if (keepalive > 0) sb.appendLine("PersistentKeepalive = $keepalive")
        return sb.toString().trim()
    }

    private fun stripLinuxOnlyDirectives(raw: String): String {
        return raw.replace("\r", "")
            .lineSequence()
            .filterNot { LINUX_ONLY_DIRECTIVE_REGEX.containsMatchIn(it) }
            .joinToString("\n")
            .trim()
    }

    private fun optNonBlankString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.optString(key, "").trim()
        return value.ifEmpty { null }
    }

    private fun optBooleanOrNull(obj: JSONObject, key: String): Boolean? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optBoolean(key)
    }

    private fun optIntOrNull(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return runCatching { obj.getInt(key) }.getOrNull()
    }

    private fun optStringListOrNull(obj: JSONObject, key: String): List<String>? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key)
        return when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    val item = raw.optString(i, "").trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
            is String -> raw.replace("\r", "")
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toList()
            else -> null
        }
    }
}
