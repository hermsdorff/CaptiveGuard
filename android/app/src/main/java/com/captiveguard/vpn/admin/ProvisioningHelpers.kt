package com.captiveguard.vpn.admin

import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.data.TrustedSsidParser

/**
 * Result of resolving `android.app.action.GET_PROVISIONING_MODE`.
 */
data class ProvisioningModeDecision(
    val allowed: Boolean,
    val mode: Int = ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE,
    val reason: String = ""
)

/**
 * Compile-time AOSP provisioning constants used across API 26–35 without lint `InlinedApi` errors.
 */
object ProvisioningConstants {
    const val ACTION_GET_PROVISIONING_MODE = "android.app.action.GET_PROVISIONING_MODE"
    const val ACTION_ADMIN_POLICY_COMPLIANCE = "android.app.action.ADMIN_POLICY_COMPLIANCE"
    const val EXTRA_PROVISIONING_MODE = "android.app.extra.PROVISIONING_MODE"
    const val EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES =
        "android.app.extra.PROVISIONING_ALLOWED_PROVISIONING_MODES"
    const val EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE =
        "android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE"

    const val PROVISIONING_MODE_FULLY_MANAGED_DEVICE = 1
    const val PROVISIONING_MODE_MANAGED_PROFILE = 2

    const val BOOTSTRAP_CLOUD_SYNC_RETRY_MS = 30_000L
}

object ProvisioningPolicyResolver {

    /**
     * CaptiveGuard requires Fully Managed Device mode (`Device Owner`).
     * Work Profile / COPE modes are explicitly rejected because they cannot enforce
     * always-on VPN lockdown or App Guard across the personal profile.
     */
    fun resolveProvisioningMode(
        action: String?,
        allowedModes: Collection<Int>?
    ): ProvisioningModeDecision {
        if (action != ProvisioningConstants.ACTION_GET_PROVISIONING_MODE) {
            return ProvisioningModeDecision(
                allowed = false,
                reason = "Unexpected provisioning action: ${action.orEmpty()}"
            )
        }
        val acceptsFullyManaged = allowedModes.isNullOrEmpty() ||
            allowedModes.contains(ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE)

        return if (acceptsFullyManaged) {
            ProvisioningModeDecision(
                allowed = true,
                mode = ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE,
                reason = "Fully Managed Device mode selected"
            )
        } else {
            ProvisioningModeDecision(
                allowed = false,
                reason = "Fully Managed Device mode not permitted in allowedModes=$allowedModes"
            )
        }
    }

    /**
     * Avoids locking down device internet access right after QR provisioning when no
     * WireGuard configuration has been synced yet (allowing the user to add their
     * personal Google account and complete initial config sync).
     */
    fun shouldEnforceKillSwitch(
        hasWireGuardConfig: Boolean,
        policyWantsKillSwitch: Boolean
    ): Boolean = hasWireGuardConfig && policyWantsKillSwitch

    /**
     * Retries cloud sync every 30s until the first successful sync completes (e.g., right
     * after QR provisioning while waiting for the personal Google account), then uses the
     * configured periodic interval.
     */
    fun resolveCloudSyncDelayMs(
        hasSyncedCloudConfig: Boolean,
        configuredIntervalSeconds: Int
    ): Long {
        return if (hasSyncedCloudConfig) {
            configuredIntervalSeconds.coerceIn(
                CaptiveGuardSettings.MIN_SYNC_INTERVAL_SECONDS,
                CaptiveGuardSettings.MAX_SYNC_INTERVAL_SECONDS
            ) * 1_000L
        } else {
            ProvisioningConstants.BOOTSTRAP_CLOUD_SYNC_RETRY_MS
        }
    }
}

/**
 * Sanitized non-secret subset of `EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE`.
 */
data class ParsedProvisioningExtras(
    val vpnHost: String? = null,
    val wgGatewayIp: String? = null,
    val trustedSsidsRaw: String? = null,
    val captiveTimeoutSeconds: Int? = null,
    val allowManualStop: Boolean? = null,
    val adultAppGuardEnabled: Boolean? = null,
    val playStoreCountry: String? = null,
    val playStoreLanguage: String? = null,
    val blockMature17Plus: Boolean? = null,
    val disallowSafeBoot: Boolean? = null,
    val disallowModifyAccounts: Boolean? = null,
    val uiReadOnly: Boolean? = null,
    val ignoredSecretKeys: List<String> = emptyList()
) {
    val hasAnySetting: Boolean
        get() = vpnHost != null ||
            wgGatewayIp != null ||
            trustedSsidsRaw != null ||
            captiveTimeoutSeconds != null ||
            allowManualStop != null ||
            adultAppGuardEnabled != null ||
            playStoreCountry != null ||
            playStoreLanguage != null ||
            blockMature17Plus != null ||
            disallowSafeBoot != null ||
            disallowModifyAccounts != null ||
            uiReadOnly != null

    fun applyTo(current: CaptiveGuardSettings): CaptiveGuardSettings {
        return current.copy(
            vpnHost = vpnHost ?: current.vpnHost,
            wgGatewayIp = wgGatewayIp ?: current.wgGatewayIp,
            trustedSsidsRaw = trustedSsidsRaw ?: current.trustedSsidsRaw,
            captiveTimeoutSeconds = captiveTimeoutSeconds ?: current.captiveTimeoutSeconds,
            allowManualStop = allowManualStop ?: current.allowManualStop,
            adultAppGuardEnabled = adultAppGuardEnabled ?: current.adultAppGuardEnabled,
            playStoreCountry = playStoreCountry ?: current.playStoreCountry,
            playStoreLanguage = playStoreLanguage ?: current.playStoreLanguage,
            blockMature17Plus = blockMature17Plus ?: current.blockMature17Plus,
            disallowSafeBoot = disallowSafeBoot ?: current.disallowSafeBoot,
            disallowModifyAccounts = disallowModifyAccounts ?: current.disallowModifyAccounts,
            uiReadOnly = uiReadOnly ?: current.uiReadOnly
        )
    }
}

object ProvisioningExtrasParser {

    private val FORBIDDEN_EXACT_KEYS = setOf(
        "wg_config",
        "wireguard",
        "private_key",
        "preshared_key",
        "cloud_api_token",
        "api_token",
        "token",
        "admin_pin",
        "password",
        "wifi_password"
    )

    private val FORBIDDEN_SUBSTRINGS = listOf(
        "secret",
        "token",
        "password",
        "private_key",
        "preshared_key"
    )

    val ALLOWLISTED_KEYS: Set<String> = setOf(
        "vpn_host",
        "wg_gw",
        "trusted_ssids",
        "captive_timeout_seconds",
        "allow_manual_stop",
        "adult_app_guard_enabled",
        "play_store_country",
        "play_store_language",
        "block_mature_17_plus",
        "disallow_safe_boot",
        "disallow_modify_accounts",
        "ui_read_only"
    )

    fun isForbiddenSecretKey(key: String): Boolean {
        val normalized = key.trim().lowercase()
        if (normalized in FORBIDDEN_EXACT_KEYS) return true
        return FORBIDDEN_SUBSTRINGS.any { normalized.contains(it) }
    }

    fun parse(raw: Map<String, Any?>): ParsedProvisioningExtras {
        val ignoredSecrets = mutableListOf<String>()
        raw.keys.forEach { key ->
            if (isForbiddenSecretKey(key)) {
                ignoredSecrets.add(key)
            }
        }

        val normalizedMap = raw.entries
            .filterNot { isForbiddenSecretKey(it.key) }
            .associate { it.key.trim().lowercase() to it.value }

        val trustedSsids = parseTrustedSsids(normalizedMap["trusted_ssids"])

        return ParsedProvisioningExtras(
            vpnHost = optNonBlankString(normalizedMap["vpn_host"]),
            wgGatewayIp = optNonBlankString(normalizedMap["wg_gw"]),
            trustedSsidsRaw = trustedSsids,
            captiveTimeoutSeconds = optInt(normalizedMap["captive_timeout_seconds"])?.coerceIn(
                CaptiveGuardSettings.MIN_CAPTIVE_TIMEOUT_SECONDS,
                CaptiveGuardSettings.MAX_CAPTIVE_TIMEOUT_SECONDS
            ),
            allowManualStop = optBoolean(normalizedMap["allow_manual_stop"]),
            adultAppGuardEnabled = optBoolean(normalizedMap["adult_app_guard_enabled"]),
            playStoreCountry = optNonBlankString(normalizedMap["play_store_country"]),
            playStoreLanguage = optNonBlankString(normalizedMap["play_store_language"]),
            blockMature17Plus = optBoolean(normalizedMap["block_mature_17_plus"]),
            disallowSafeBoot = optBoolean(normalizedMap["disallow_safe_boot"]),
            disallowModifyAccounts = optBoolean(normalizedMap["disallow_modify_accounts"]),
            uiReadOnly = optBoolean(normalizedMap["ui_read_only"]),
            ignoredSecretKeys = ignoredSecrets.sorted()
        )
    }

    private fun optNonBlankString(value: Any?): String? {
        val s = value?.toString()?.trim().orEmpty()
        return s.ifEmpty { null }
    }

    private fun parseTrustedSsids(value: Any?): String? {
        val items = when (value) {
            null -> return null
            is String -> value.split('\n', ',')
            is Array<*> -> value.mapNotNull { it?.toString() }
            is Collection<*> -> value.mapNotNull { it?.toString() }
            else -> return null
        }
        val cleaned = items
            .map { TrustedSsidParser.normalizeSsid(it) }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .distinct()
        return if (cleaned.isEmpty()) null else cleaned.joinToString("\n")
    }

    private fun optInt(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> value.toInt()
        is Double -> value.toInt()
        is String -> value.trim().toIntOrNull()
        else -> null
    }

    private fun optBoolean(value: Any?): Boolean? = when (value) {
        is Boolean -> value
        is Int -> value != 0
        is Long -> value != 0L
        is String -> when (value.trim().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
        else -> null
    }
}
