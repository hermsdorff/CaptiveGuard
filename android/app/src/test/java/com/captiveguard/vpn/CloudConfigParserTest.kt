package com.captiveguard.vpn

import com.captiveguard.vpn.cloud.CloudConfigParser
import com.captiveguard.vpn.cloud.CloudConfigSyncClient
import com.captiveguard.vpn.data.CaptiveGuardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudConfigParserTest {

    @Test
    fun parsesConfigRawAndStripsLinuxOnlyDirectives() {
        val json = """
            {
              "schema_version": 1,
              "account_email": "user@gmail.com",
              "vpn_host": "vpn.codicesistemas.com.br",
              "wg_gw": "10.10.10.1",
              "allow_manual_stop": false,
              "captive_timeout_seconds": 180,
              "trusted_ssids": ["Sede CSC Oficial", "Coworking Day"],
              "adult_app_guard_enabled": true,
              "play_store_country": "BR",
              "play_store_language": "pt_BR",
              "block_mature_17_plus": true,
              "allowlisted_packages": ["com.corp.app"],
              "disallow_safe_boot": true,
              "disallow_modify_accounts": true,
              "sync_interval_seconds": 600,
              "wireguard": {
                "config_raw": "[Interface]\nPrivateKey = abc=\nAddress = 10.10.10.5/32\nPostUp = iptables -A OUTPUT -j DROP\n[Peer]\nPublicKey = xyz=\nEndpoint = vpn.codicesistemas.com.br:51820\nAllowedIPs = 0.0.0.0/0, ::/0"
              }
            }
        """.trimIndent()

        val payload = CloudConfigParser.parse(json).getOrThrow()
        assertEquals("user@gmail.com", payload.accountEmail)
        assertTrue(payload.uiReadOnly)
        assertEquals(600, payload.syncIntervalSeconds)
        assertFalse(payload.wireGuardConfigRaw!!.contains("PostUp"))
        assertTrue(payload.wireGuardConfigRaw!!.contains("PrivateKey = abc="))

        val merged = payload.applyTo(CaptiveGuardSettings())
        assertEquals("vpn.codicesistemas.com.br", merged.vpnHost)
        assertEquals("10.10.10.1", merged.wgGatewayIp)
        assertFalse(merged.allowManualStop)
        assertEquals(180, merged.captiveTimeoutSeconds)
        assertEquals(setOf("Sede CSC Oficial", "Coworking Day"), merged.trustedSsids)
        assertTrue(merged.blockMature17Plus)
        assertEquals(setOf("com.corp.app"), merged.allowlistedPackages)
        assertTrue(merged.disallowModifyAccounts)
        assertTrue(merged.uiReadOnly)
    }

    @Test
    fun parsesStructuredWireGuardObject() {
        val json = """
            {
              "account_email": "alice@gmail.com",
              "ui_read_only": true,
              "wireguard": {
                "private_key": "priv=",
                "address": "10.10.10.7/32",
                "dns": "10.10.10.1",
                "mtu": 1420,
                "peer_public_key": "pub=",
                "preshared_key": "psk=",
                "endpoint": "vpn.example.com:51820",
                "allowed_ips": "0.0.0.0/0, ::/0",
                "persistent_keepalive": 25
              }
            }
        """.trimIndent()

        val payload = CloudConfigParser.parse(json).getOrThrow()
        val wg = payload.wireGuardConfigRaw!!
        assertTrue(wg.contains("[Interface]"))
        assertTrue(wg.contains("PrivateKey = priv="))
        assertTrue(wg.contains("Address = 10.10.10.7/32"))
        assertTrue(wg.contains("DNS = 10.10.10.1"))
        assertTrue(wg.contains("MTU = 1420"))
        assertTrue(wg.contains("[Peer]"))
        assertTrue(wg.contains("PublicKey = pub="))
        assertTrue(wg.contains("PresharedKey = psk="))
        assertTrue(wg.contains("Endpoint = vpn.example.com:51820"))
        assertTrue(wg.contains("AllowedIPs = 0.0.0.0/0, ::/0"))
        assertTrue(wg.contains("PersistentKeepalive = 25"))
    }

    @Test
    fun applyToPreservesExistingValuesForOmittedKeys() {
        val existing = CaptiveGuardSettings(
            wireGuardConfigRaw = "[Interface]\nPrivateKey = keep=",
            vpnHost = "existing.example.com",
            wgGatewayIp = "10.0.0.1",
            captiveTimeoutSeconds = 240,
            trustedSsidsRaw = "Office"
        )
        val payload = CloudConfigParser.parse("""{"allow_manual_stop": false}""").getOrThrow()
        val merged = payload.applyTo(existing)
        assertEquals("[Interface]\nPrivateKey = keep=", merged.wireGuardConfigRaw)
        assertEquals("existing.example.com", merged.vpnHost)
        assertEquals("10.0.0.1", merged.wgGatewayIp)
        assertEquals(240, merged.captiveTimeoutSeconds)
        assertEquals("Office", merged.trustedSsidsRaw)
        assertTrue(merged.uiReadOnly)
    }

    @Test
    fun buildRequestUrlSupportsTemplateAndQueryParam() {
        assertEquals(
            "https://vpn.example.com:8443/profiles/user%2B1%40gmail.com.json",
            CloudConfigSyncClient.buildRequestUrl(
                "https://vpn.example.com:8443/profiles/{email}.json",
                "User+1@gmail.com"
            )
        )
        assertEquals(
            "https://vpn.example.com:8443/cgi-bin/captiveguard-config?email=user%40gmail.com",
            CloudConfigSyncClient.buildRequestUrl(
                "https://vpn.example.com:8443/cgi-bin/captiveguard-config",
                "user@gmail.com"
            )
        )
        assertEquals(
            "https://vpn.example.com:8443/api?v=1&email=user%40gmail.com",
            CloudConfigSyncClient.buildRequestUrl(
                "https://vpn.example.com:8443/api?v=1",
                "user@gmail.com"
            )
        )
    }

    @Test
    fun normalizesCertificateFingerprint() {
        assertEquals(
            "aabbccdd",
            CloudConfigSyncClient.normalizeFingerprint("AA:BB:CC DD")
        )
    }

    @Test
    fun allowSelfDeprovisionRequiresStrictBooleanTrueAndIsNotSticky() {
        // Omitted -> false
        val omitted = CloudConfigParser.parse("""{"allow_manual_stop": false}""").getOrThrow()
        assertFalse(omitted.allowSelfDeprovision)
        assertFalse(omitted.applyTo(CaptiveGuardSettings()).allowSelfDeprovision)

        // Strict boolean true -> true
        val enabled = CloudConfigParser.parse("""{"allow_self_deprovision": true}""").getOrThrow()
        assertTrue(enabled.allowSelfDeprovision)
        val mergedEnabled = enabled.applyTo(CaptiveGuardSettings())
        assertTrue(mergedEnabled.allowSelfDeprovision)

        // Omitting on subsequent sync resets back to false (not sticky)
        val mergedResetOmitted = omitted.applyTo(mergedEnabled)
        assertFalse(mergedResetOmitted.allowSelfDeprovision)

        // Explicit false resets back to false
        val disabled = CloudConfigParser.parse("""{"allow_self_deprovision": false}""").getOrThrow()
        assertFalse(disabled.applyTo(mergedEnabled).allowSelfDeprovision)

        // Non-boolean values evaluate to false
        val stringTrue = CloudConfigParser.parse("""{"allow_self_deprovision": "true"}""").getOrThrow()
        assertFalse(stringTrue.allowSelfDeprovision)
        val numericOne = CloudConfigParser.parse("""{"allow_self_deprovision": 1}""").getOrThrow()
        assertFalse(numericOne.allowSelfDeprovision)
    }
}
