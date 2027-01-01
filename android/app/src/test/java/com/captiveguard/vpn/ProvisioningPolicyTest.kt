package com.captiveguard.vpn

import com.captiveguard.vpn.admin.ProvisioningConstants
import com.captiveguard.vpn.admin.ProvisioningExtrasParser
import com.captiveguard.vpn.admin.ProvisioningPolicyResolver
import com.captiveguard.vpn.data.CaptiveGuardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProvisioningPolicyTest {

    @Test
    fun selectsFullyManagedWhenAllowedModesNullEmptyOrContainsIt() {
        val nullDecision = ProvisioningPolicyResolver.resolveProvisioningMode(
            action = ProvisioningConstants.ACTION_GET_PROVISIONING_MODE,
            allowedModes = null
        )
        assertTrue(nullDecision.allowed)
        assertEquals(ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE, nullDecision.mode)

        val emptyDecision = ProvisioningPolicyResolver.resolveProvisioningMode(
            action = ProvisioningConstants.ACTION_GET_PROVISIONING_MODE,
            allowedModes = emptyList()
        )
        assertTrue(emptyDecision.allowed)
        assertEquals(ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE, emptyDecision.mode)

        val listDecision = ProvisioningPolicyResolver.resolveProvisioningMode(
            action = ProvisioningConstants.ACTION_GET_PROVISIONING_MODE,
            allowedModes = listOf(
                ProvisioningConstants.PROVISIONING_MODE_MANAGED_PROFILE,
                ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE
            )
        )
        assertTrue(listDecision.allowed)
        assertEquals(ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE, listDecision.mode)
    }

    @Test
    fun rejectsWorkProfileOnlyOrUnexpectedAction() {
        val profileOnly = ProvisioningPolicyResolver.resolveProvisioningMode(
            action = ProvisioningConstants.ACTION_GET_PROVISIONING_MODE,
            allowedModes = listOf(ProvisioningConstants.PROVISIONING_MODE_MANAGED_PROFILE)
        )
        assertFalse(profileOnly.allowed)

        val wrongAction = ProvisioningPolicyResolver.resolveProvisioningMode(
            action = "android.app.action.OTHER",
            allowedModes = listOf(ProvisioningConstants.PROVISIONING_MODE_FULLY_MANAGED_DEVICE)
        )
        assertFalse(wrongAction.allowed)
    }

    @Test
    fun parsesNonSecretAllowlistedExtrasAndClampsTimeout() {
        val parsed = ProvisioningExtrasParser.parse(
            mapOf(
                "vpn_host" to "vpn.example.com",
                "wg_gw" to "10.10.10.1",
                "trusted_ssids" to "\"Office Wi-Fi\", Home, <unknown ssid>, Office Wi-Fi",
                "captive_timeout_seconds" to 10,
                "allow_manual_stop" to "true",
                "adult_app_guard_enabled" to true,
                "play_store_country" to "US",
                "play_store_language" to "en_US",
                "block_mature_17_plus" to true,
                "disallow_safe_boot" to false,
                "disallow_modify_accounts" to true,
                "ui_read_only" to true
            )
        )

        assertTrue(parsed.hasAnySetting)
        assertTrue(parsed.ignoredSecretKeys.isEmpty())

        val updated = parsed.applyTo(CaptiveGuardSettings())
        assertEquals("vpn.example.com", updated.vpnHost)
        assertEquals("10.10.10.1", updated.wgGatewayIp)
        assertEquals("Office Wi-Fi\nHome", updated.trustedSsidsRaw)
        assertEquals(CaptiveGuardSettings.MIN_CAPTIVE_TIMEOUT_SECONDS, updated.captiveTimeoutSeconds)
        assertTrue(updated.allowManualStop)
        assertTrue(updated.adultAppGuardEnabled)
        assertEquals("US", updated.playStoreCountry)
        assertEquals("en_US", updated.playStoreLanguage)
        assertTrue(updated.blockMature17Plus)
        assertFalse(updated.disallowSafeBoot)
        assertTrue(updated.disallowModifyAccounts)
        assertTrue(updated.uiReadOnly)
    }

    @Test
    fun rejectsForbiddenSecretKeysWithoutMutatingWireGuardConfig() {
        val base = CaptiveGuardSettings(wireGuardConfigRaw = "")
        val parsed = ProvisioningExtrasParser.parse(
            mapOf(
                "vpn_host" to "vpn.example.com",
                "wg_config" to "[Interface]\nPrivateKey=SECRET",
                "private_key" to "SECRET",
                "cloud_api_token" to "SECRET",
                "api_token" to "SECRET",
                "admin_pin" to "1234",
                "wifi_password" to "hunter2",
                "custom_secret_flag" to "nope"
            )
        )

        assertEquals(
            listOf(
                "admin_pin",
                "api_token",
                "cloud_api_token",
                "custom_secret_flag",
                "private_key",
                "wg_config",
                "wifi_password"
            ),
            parsed.ignoredSecretKeys
        )
        val updated = parsed.applyTo(base)
        assertEquals("", updated.wireGuardConfigRaw)
        assertEquals("vpn.example.com", updated.vpnHost)
    }

    @Test
    fun guardsKillSwitchAndBootstrapCloudSyncRetry() {
        assertFalse(ProvisioningPolicyResolver.shouldEnforceKillSwitch(hasWireGuardConfig = false, policyWantsKillSwitch = true))
        assertFalse(ProvisioningPolicyResolver.shouldEnforceKillSwitch(hasWireGuardConfig = true, policyWantsKillSwitch = false))
        assertTrue(ProvisioningPolicyResolver.shouldEnforceKillSwitch(hasWireGuardConfig = true, policyWantsKillSwitch = true))

        assertEquals(
            ProvisioningConstants.BOOTSTRAP_CLOUD_SYNC_RETRY_MS,
            ProvisioningPolicyResolver.resolveCloudSyncDelayMs(hasSyncedCloudConfig = false, configuredIntervalSeconds = 900)
        )
        assertEquals(
            900_000L,
            ProvisioningPolicyResolver.resolveCloudSyncDelayMs(hasSyncedCloudConfig = true, configuredIntervalSeconds = 900)
        )
    }
}
