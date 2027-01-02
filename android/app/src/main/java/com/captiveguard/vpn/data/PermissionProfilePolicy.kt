package com.captiveguard.vpn.data

enum class SensitivePermission {
    LOCATION_FOR_SSID,
    NOTIFICATIONS,
    USAGE_STATS,
    ACCESSIBILITY,
    BATTERY_OPTIMIZATION
}

/**
 * Pure policy defining which App Guard behaviors and sensitive permission prompts are
 * relevant for each distribution flavor (`deviceOwner` vs `standard`) and feature toggle.
 */
object PermissionProfilePolicy {
    fun defaultAdultAppGuardEnabled(isDeviceOwnerFlavor: Boolean): Boolean = isDeviceOwnerFlavor

    fun shouldRunAppGuardMonitors(
        isDeviceOwnerFlavor: Boolean,
        adultAppGuardEnabled: Boolean
    ): Boolean = isDeviceOwnerFlavor && adultAppGuardEnabled

    fun isPermissionRelevantForFeature(
        permission: SensitivePermission,
        isDeviceOwnerFlavor: Boolean,
        hasTrustedSsids: Boolean,
        adultAppGuardEnabled: Boolean
    ): Boolean = when (permission) {
        SensitivePermission.LOCATION_FOR_SSID -> hasTrustedSsids
        SensitivePermission.NOTIFICATIONS -> true
        SensitivePermission.USAGE_STATS,
        SensitivePermission.ACCESSIBILITY,
        SensitivePermission.BATTERY_OPTIMIZATION -> isDeviceOwnerFlavor && adultAppGuardEnabled
    }

    fun visiblePermissions(
        isDeviceOwnerFlavor: Boolean,
        hasTrustedSsids: Boolean,
        adultAppGuardEnabled: Boolean
    ): List<SensitivePermission> = SensitivePermission.entries.filter { permission ->
        isPermissionRelevantForFeature(
            permission = permission,
            isDeviceOwnerFlavor = isDeviceOwnerFlavor,
            hasTrustedSsids = hasTrustedSsids,
            adultAppGuardEnabled = adultAppGuardEnabled
        )
    }
}
