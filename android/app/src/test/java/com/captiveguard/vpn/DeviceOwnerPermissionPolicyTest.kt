package com.captiveguard.vpn

import android.Manifest
import android.os.Build
import com.captiveguard.vpn.admin.DeviceOwnerController
import com.captiveguard.vpn.admin.PermissionGrantAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
