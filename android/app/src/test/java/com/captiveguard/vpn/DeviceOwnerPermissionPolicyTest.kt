package com.captiveguard.vpn

import android.Manifest
import android.os.Build
import android.os.UserManager
import com.captiveguard.vpn.admin.DeviceOwnerController
import com.captiveguard.vpn.admin.PermissionGrantAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceOwnerPermissionPolicyTest {

    @Test
    fun api35GrantsForegroundLocationAndDeniesBackgroundLocation() {
        val policy = DeviceOwnerController.baselinePermissionPolicy(35).associate { it.permission to it.action }

        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_FINE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_COARSE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.GET_ACCOUNTS])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.POST_NOTIFICATIONS])
        assertEquals(PermissionGrantAction.DENY, policy[Manifest.permission.ACCESS_BACKGROUND_LOCATION])
    }

    @Test
    fun api33GrantsNotificationsAndDeniesBackgroundLocation() {
        val policy = DeviceOwnerController.baselinePermissionPolicy(Build.VERSION_CODES.TIRAMISU)
            .associate { it.permission to it.action }

        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_FINE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_COARSE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.GET_ACCOUNTS])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.POST_NOTIFICATIONS])
        assertEquals(PermissionGrantAction.DENY, policy[Manifest.permission.ACCESS_BACKGROUND_LOCATION])
    }

    @Test
    fun api29DeniesBackgroundLocationWithoutPostNotifications() {
        val policy = DeviceOwnerController.baselinePermissionPolicy(Build.VERSION_CODES.Q)
            .associate { it.permission to it.action }

        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_FINE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_COARSE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.GET_ACCOUNTS])
        assertEquals(PermissionGrantAction.DENY, policy[Manifest.permission.ACCESS_BACKGROUND_LOCATION])
        assertNull(policy[Manifest.permission.POST_NOTIFICATIONS])
    }

    @Test
    fun api28OmitsBackgroundLocationAndPostNotifications() {
        val policy = DeviceOwnerController.baselinePermissionPolicy(Build.VERSION_CODES.P)
            .associate { it.permission to it.action }

        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_FINE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.ACCESS_COARSE_LOCATION])
        assertEquals(PermissionGrantAction.GRANT, policy[Manifest.permission.GET_ACCOUNTS])
        assertNull(policy[Manifest.permission.ACCESS_BACKGROUND_LOCATION])
        assertNull(policy[Manifest.permission.POST_NOTIFICATIONS])
    }

    @Test
    fun canSelfDeprovisionRequiresProfileFlagSyncedConfigAndDeviceOwner() {
        assertTrue(DeviceOwnerController.canSelfDeprovision(true, true, true))
        assertFalse(DeviceOwnerController.canSelfDeprovision(false, true, true))
        assertFalse(DeviceOwnerController.canSelfDeprovision(true, false, true))
        assertFalse(DeviceOwnerController.canSelfDeprovision(true, true, false))
        assertFalse(DeviceOwnerController.canSelfDeprovision(false, false, false))
    }

    @Test
    fun deprovisionRestrictionsToClearMatchesSdkLevel() {
        val api26 = DeviceOwnerController.deprovisionRestrictionsToClear(Build.VERSION_CODES.O).toSet()
        assertEquals(
            setOf(
                UserManager.DISALLOW_CONFIG_VPN,
                UserManager.DISALLOW_SAFE_BOOT,
                UserManager.DISALLOW_MODIFY_ACCOUNTS
            ),
            api26
        )

        val api28 = DeviceOwnerController.deprovisionRestrictionsToClear(Build.VERSION_CODES.P).toSet()
        assertTrue(api28.contains(UserManager.DISALLOW_CONFIG_LOCATION))
        assertFalse(api28.contains(UserManager.DISALLOW_CONFIG_PRIVATE_DNS))

        val api29 = DeviceOwnerController.deprovisionRestrictionsToClear(Build.VERSION_CODES.Q).toSet()
        assertTrue(api29.contains(UserManager.DISALLOW_CONFIG_LOCATION))
        assertTrue(api29.contains(UserManager.DISALLOW_CONFIG_PRIVATE_DNS))

        val api35 = DeviceOwnerController.deprovisionRestrictionsToClear(35).toSet()
        assertEquals(api29, api35)
    }
}
