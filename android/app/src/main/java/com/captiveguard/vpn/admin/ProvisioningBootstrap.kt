package com.captiveguard.vpn.admin

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import com.captiveguard.vpn.CaptiveGuardApp
import com.captiveguard.vpn.data.EventCategory
import com.captiveguard.vpn.service.CaptiveGuardMonitorService

object ProvisioningBootstrap {

    fun extractAdminExtrasBundle(intent: Intent?): PersistableBundle? {
        if (intent == null) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(
                ProvisioningConstants.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE,
                PersistableBundle::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(ProvisioningConstants.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE)
        }
    }

    /**
     * Returns a copy of [bundle] containing only allowlisted non-secret operational keys.
     */
    fun sanitizeAdminExtrasBundle(bundle: PersistableBundle?): PersistableBundle? {
        if (bundle == null || bundle.isEmpty) return null
        val sanitized = PersistableBundle()
        for (key in bundle.keySet()) {
            if (ProvisioningExtrasParser.isForbiddenSecretKey(key)) continue
            if (key.trim().lowercase() !in ProvisioningExtrasParser.ALLOWLISTED_KEYS) continue
            @Suppress("DEPRECATION")
            when (val value = bundle.get(key)) {
                is String -> sanitized.putString(key, value)
                is Int -> sanitized.putInt(key, value)
                is Long -> sanitized.putLong(key, value)
                is Double -> sanitized.putDouble(key, value)
                is Boolean -> sanitized.putBoolean(key, value)
                is Array<*> -> {
                    if (value.isArrayOf<String>()) {
                        @Suppress("UNCHECKED_CAST")
                        sanitized.putStringArray(key, value as Array<String>)
                    }
                }
            }
        }
        return if (sanitized.isEmpty) null else sanitized
    }

    private fun bundleToMap(bundle: PersistableBundle?): Map<String, Any?> {
        if (bundle == null || bundle.isEmpty) return emptyMap()
        val map = LinkedHashMap<String, Any?>()
        for (key in bundle.keySet()) {
            @Suppress("DEPRECATION")
            map[key] = bundle.get(key)
        }
        return map
    }

    fun isDeviceProvisioned(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVICE_PROVISIONED, 0) != 0
    }.getOrDefault(false)

    /**
     * Shared idempotent provisioning bootstrap called from both `ADMIN_POLICY_COMPLIANCE`
     * (Android 10–17) and `onProfileProvisioningComplete` (legacy fallback).
     *
     * Never locks down internet before WireGuard configuration exists, never locks Google
     * account modifications before the first cloud sync completes, and leaves Accessibility
     * disabled by default for banking compatibility.
     */
    fun completeProvisioning(context: Context, intent: Intent?, source: String) {
        val app = context.applicationContext as? CaptiveGuardApp ?: return
        runCatching {
            val rawBundle = extractAdminExtrasBundle(intent)
            val parsed = ProvisioningExtrasParser.parse(bundleToMap(rawBundle))

            if (parsed.ignoredSecretKeys.isNotEmpty()) {
                app.eventLogStore.add(
                    EventCategory.DEVICE_OWNER,
                    "Ignored forbidden secret key(s) in QR provisioning extras: ${parsed.ignoredSecretKeys.joinToString(", ")}"
                )
            }

            val settings = if (parsed.hasAnySetting) {
                app.settingsRepository.updateSettings { current -> parsed.applyTo(current) }
            } else {
                app.settingsRepository.settings.value
            }

            val hasSyncedAccount = app.settingsRepository.hasSyncedCloudConfig()
            app.eventLogStore.add(
                EventCategory.DEVICE_OWNER,
                "Provisioning bootstrap executed via $source (hasSyncedAccount=$hasSyncedAccount)"
            )

            if (app.deviceOwnerController.isDeviceOwner()) {
                app.deviceOwnerController.applyBaselinePolicies(
                    settings = settings,
                    hasSyncedAccount = hasSyncedAccount
                )
                // Keep lockdown disabled until a valid WireGuard configuration is synced.
                val enforceInitialLockdown = ProvisioningPolicyResolver.shouldEnforceKillSwitch(
                    hasWireGuardConfig = settings.wireGuardConfigRaw.isNotBlank(),
                    policyWantsKillSwitch = false
                )
                app.deviceOwnerController.syncAlwaysOnVpn(lockdownEnabled = enforceInitialLockdown)
            }
        }

        if (isDeviceProvisioned(context)) {
            runCatching { CaptiveGuardMonitorService.start(context.applicationContext) }
        }
    }
}
