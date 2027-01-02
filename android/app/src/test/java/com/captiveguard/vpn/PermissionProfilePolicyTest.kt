package com.captiveguard.vpn

import com.captiveguard.vpn.data.PermissionProfilePolicy
import com.captiveguard.vpn.data.SensitivePermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionProfilePolicyTest {

    @Test
    fun defaultsAndMonitorsFollowFlavor() {
        assertFalse(PermissionProfilePolicy.defaultAdultAppGuardEnabled(isDeviceOwnerFlavor = false))
        assertTrue(PermissionProfilePolicy.defaultAdultAppGuardEnabled(isDeviceOwnerFlavor = true))

        assertFalse(PermissionProfilePolicy.shouldRunAppGuardMonitors(isDeviceOwnerFlavor = false, adultAppGuardEnabled = false))
        assertFalse(PermissionProfilePolicy.shouldRunAppGuardMonitors(isDeviceOwnerFlavor = false, adultAppGuardEnabled = true))
        assertFalse(PermissionProfilePolicy.shouldRunAppGuardMonitors(isDeviceOwnerFlavor = true, adultAppGuardEnabled = false))
        assertTrue(PermissionProfilePolicy.shouldRunAppGuardMonitors(isDeviceOwnerFlavor = true, adultAppGuardEnabled = true))
    }

    @Test
    fun standardFlavorNeverExposesAppGuardSensitivePermissions() {
        assertEquals(
            listOf(SensitivePermission.NOTIFICATIONS),
            PermissionProfilePolicy.visiblePermissions(
                isDeviceOwnerFlavor = false,
                hasTrustedSsids = false,
                adultAppGuardEnabled = true
            )
        )
        assertEquals(
            listOf(SensitivePermission.LOCATION_FOR_SSID, SensitivePermission.NOTIFICATIONS),
            PermissionProfilePolicy.visiblePermissions(
                isDeviceOwnerFlavor = false,
                hasTrustedSsids = true,
                adultAppGuardEnabled = true
            )
        )
    }

    @Test
    fun deviceOwnerFlavorGatesPermissionsByActiveFeatures() {
        // Neither Trusted SSIDs nor App Guard active -> only optional Notifications
        assertEquals(
            listOf(SensitivePermission.NOTIFICATIONS),
            PermissionProfilePolicy.visiblePermissions(
                isDeviceOwnerFlavor = true,
                hasTrustedSsids = false,
                adultAppGuardEnabled = false
            )
        )

        // Trusted SSIDs only -> Location + Notifications
        assertEquals(
            listOf(SensitivePermission.LOCATION_FOR_SSID, SensitivePermission.NOTIFICATIONS),
            PermissionProfilePolicy.visiblePermissions(
                isDeviceOwnerFlavor = true,
                hasTrustedSsids = true,
                adultAppGuardEnabled = false
            )
        )

        // App Guard only -> Notifications + App Guard permissions (no Location)
        assertEquals(
            listOf(
                SensitivePermission.NOTIFICATIONS,
                SensitivePermission.USAGE_STATS,
                SensitivePermission.ACCESSIBILITY,
                SensitivePermission.BATTERY_OPTIMIZATION
            ),
            PermissionProfilePolicy.visiblePermissions(
                isDeviceOwnerFlavor = true,
                hasTrustedSsids = false,
                adultAppGuardEnabled = true
            )
        )

        // Both active -> all permissions visible
        assertEquals(
            SensitivePermission.entries,
            PermissionProfilePolicy.visiblePermissions(
                isDeviceOwnerFlavor = true,
                hasTrustedSsids = true,
                adultAppGuardEnabled = true
            )
        )
    }
}
