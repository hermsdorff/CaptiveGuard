package com.captiveguard.vpn

import com.captiveguard.vpn.vpn.WireGuardTunnelController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WireGuardSanitizerTest {

    @Test
    fun stripsLinuxOnlyWgQuickDirectivesAndPreservesTunnelFields() {
        val raw = """
            [Interface]
            PrivateKey = dummykey=
            Address = 10.10.10.2/32
            DNS = 10.10.10.1
            PreUp = echo pre
            PostUp = iptables -A OUTPUT -j DROP
            PreDown = echo down
            PostDown = iptables -D OUTPUT -j DROP
            SaveConfig = true
            Table = off
            MTU = 1420

            [Peer]
            PublicKey = dummypeer=
            Endpoint = vpn.example.com:51820
            AllowedIPs = 0.0.0.0/0, ::/0
            PersistentKeepalive = 25
        """.trimIndent()

        val cleaned = WireGuardTunnelController.sanitizeConfig(raw)
        assertFalse(cleaned.contains("PostUp"))
        assertFalse(cleaned.contains("PreUp"))
        assertFalse(cleaned.contains("PostDown"))
        assertFalse(cleaned.contains("PreDown"))
        assertFalse(cleaned.contains("SaveConfig"))
        assertFalse(cleaned.contains("Table"))
        assertTrue(cleaned.contains("PrivateKey = dummykey="))
        assertTrue(cleaned.contains("Address = 10.10.10.2/32"))
        assertTrue(cleaned.contains("DNS = 10.10.10.1"))
        assertTrue(cleaned.contains("MTU = 1420"))
        assertTrue(cleaned.contains("Endpoint = vpn.example.com:51820"))
        assertTrue(cleaned.contains("AllowedIPs = 0.0.0.0/0, ::/0"))
        assertTrue(cleaned.contains("PersistentKeepalive = 25"))
    }

    @Test
    fun blankConfigSanitizesToEmpty() {
        assertEquals("", WireGuardTunnelController.sanitizeConfig("   \r\n  "))
    }

    @Test
    fun extractsOnlyDomainEndpointHostnames() {
        assertEquals(
            "vpn.codicesistemas.com.br",
            WireGuardTunnelController.extractEndpointHost(
                "[Peer]\nEndpoint = vpn.codicesistemas.com.br:51820\nAllowedIPs = 0.0.0.0/0"
            )
        )
        assertEquals(
            null,
            WireGuardTunnelController.extractEndpointHost("[Peer]\nEndpoint = 203.0.113.10:51820")
        )
        assertEquals(
            null,
            WireGuardTunnelController.extractEndpointHost("[Peer]\nEndpoint = [2001:db8::1]:51820")
        )
    }

    @Test
    fun rewritesEndpointHostPreservingPortAndOtherLines() {
        val raw = """
            [Interface]
            PrivateKey = dummykey=
            DNS = 10.10.10.1

            [Peer]
            PublicKey = dummypeer=
            Endpoint = vpn.codicesistemas.com.br:51820
            AllowedIPs = 0.0.0.0/0, ::/0
        """.trimIndent()

        val rewritten = WireGuardTunnelController.rewriteEndpointHost(raw, "198.51.100.42")
        assertTrue(rewritten.contains("Endpoint = 198.51.100.42:51820"))
        assertFalse(rewritten.contains("vpn.codicesistemas.com.br"))
        assertTrue(rewritten.contains("DNS = 10.10.10.1"))
        assertTrue(rewritten.contains("AllowedIPs = 0.0.0.0/0, ::/0"))
    }
}
