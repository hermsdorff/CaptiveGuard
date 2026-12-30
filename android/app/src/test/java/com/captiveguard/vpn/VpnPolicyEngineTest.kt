package com.captiveguard.vpn

import com.captiveguard.vpn.vpn.PolicyNetworkInput
import com.captiveguard.vpn.vpn.VpnPolicyEngine
import com.captiveguard.vpn.vpn.VpnPolicyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnPolicyEngineTest {

    private fun wifiNet(
        id: String = "net1",
        gw: String = "192.168.1.1",
        ssid: String = "PublicCafe",
        captive: Boolean = false
    ) = PolicyNetworkInput(
        hasNetwork = true,
        signature = "$id|$gw|$ssid",
        ssid = ssid,
        hasCaptivePortal = captive
    )

    @Test
    fun noNetworkDisablesTunnelAndKillSwitch() {
        val engine = VpnPolicyEngine()
        val decision = engine.evaluateTick(
            network = PolicyNetworkInput(false, "", "", false),
            nowSeconds = 100L,
            allowManualStop = false,
            captiveTimeoutSeconds = 300,
            trustedSsids = emptySet(),
            wgHealthy = false,
            corporateProbeResult = null
        )
        assertEquals(VpnPolicyState.NO_NETWORK, decision.state)
        assertFalse(decision.shouldTunnelBeUp)
        assertFalse(decision.shouldKillSwitchBeActive)
    }

    @Test
    fun corporateNetworkKeepsVpnAndKillSwitchOff() {
        val engine = VpnPolicyEngine()
        val decision = engine.evaluateTick(
            network = wifiNet(ssid = "CorpOffice"),
            nowSeconds = 100L,
            allowManualStop = false,
            captiveTimeoutSeconds = 300,
            trustedSsids = emptySet(),
            wgHealthy = false,
            corporateProbeResult = true
        )
        assertEquals(VpnPolicyState.ON_CORPORATE_NETWORK, decision.state)
        assertTrue(decision.isCorporateNetwork)
        assertFalse(decision.shouldTunnelBeUp)
        assertFalse(decision.shouldKillSwitchBeActive)
    }

    @Test
    fun untrustedNetworkEntersCaptiveGraceThenConnectsWithKillSwitch() {
        val engine = VpnPolicyEngine()
        val net = wifiNet(ssid = "AirportWifi")

        val grace = engine.evaluateTick(
            network = net,
            nowSeconds = 10L,
            allowManualStop = false,
            captiveTimeoutSeconds = 300,
            trustedSsids = setOf("HomeWifi"),
            wgHealthy = false,
            corporateProbeResult = false
        )
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, grace.state)
        assertTrue(grace.shouldTunnelBeUp)
        assertFalse(grace.shouldKillSwitchBeActive)

        val connected = engine.evaluateTick(
            network = net,
            nowSeconds = 15L,
            allowManualStop = false,
            captiveTimeoutSeconds = 300,
            trustedSsids = setOf("HomeWifi"),
            wgHealthy = true,
            corporateProbeResult = false
        )
        assertEquals(VpnPolicyState.CONNECTED, connected.state)
        assertTrue(connected.shouldTunnelBeUp)
        assertTrue(connected.shouldKillSwitchBeActive)
    }

    @Test
    fun untrustedNetworkEnforcesKillSwitchAndRefreshesEndpointAfterTimeout() {
        val engine = VpnPolicyEngine()
        val net = wifiNet(ssid = "HotelWifi")

        // Initial unhealthy tick at t=0
        engine.evaluateTick(net, 0L, false, 120, emptySet(), false, false)
        // Ticks 2..4 after timeout to reach failure count 5
        var lastDecision = engine.evaluateTick(net, 121L, false, 120, emptySet(), false, false)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, lastDecision.state)
        assertTrue(lastDecision.shouldTunnelBeUp)
        assertTrue(lastDecision.shouldKillSwitchBeActive)
        assertFalse(lastDecision.shouldRefreshEndpoint)

        engine.evaluateTick(net, 124L, false, 120, emptySet(), false, false)
        engine.evaluateTick(net, 127L, false, 120, emptySet(), false, false)
        lastDecision = engine.evaluateTick(net, 130L, false, 120, emptySet(), false, false)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, lastDecision.state)
        assertTrue(lastDecision.shouldRefreshEndpoint)
    }

    @Test
    fun trustedSsidFallsBackAfter20SecondsInitialFailure() {
        val engine = VpnPolicyEngine()
        val net = wifiNet(ssid = "HomeWifi")
        val trusted = setOf("HomeWifi")

        val t0 = engine.evaluateTick(net, 100L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, t0.state)
        assertFalse(t0.shouldKillSwitchBeActive)

        val t19 = engine.evaluateTick(net, 119L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, t19.state)

        val t20 = engine.evaluateTick(net, 120L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.TRUSTED_FALLBACK, t20.state)
        assertFalse(t20.shouldTunnelBeUp)
        assertFalse(t20.shouldKillSwitchBeActive)
    }

    @Test
    fun trustedSsidFallsBackAfterThreeConsecutiveDrops() {
        val engine = VpnPolicyEngine()
        val net = wifiNet(ssid = "HomeWifi")
        val trusted = setOf("HomeWifi")

        val up = engine.evaluateTick(net, 100L, false, 300, trusted, true, false)
        assertEquals(VpnPolicyState.CONNECTED, up.state)

        assertEquals(VpnPolicyState.CAPTIVE_GRACE, engine.evaluateTick(net, 103L, false, 300, trusted, false, false).state)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, engine.evaluateTick(net, 106L, false, 300, trusted, false, false).state)
        val drop3 = engine.evaluateTick(net, 109L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.TRUSTED_FALLBACK, drop3.state)
        assertFalse(drop3.shouldTunnelBeUp)
        assertFalse(drop3.shouldKillSwitchBeActive)
    }

    @Test
    fun leavingTrustedSsidClearsFallbackAndReconnects() {
        val engine = VpnPolicyEngine()
        val trusted = setOf("HomeWifi")
        val homeNet = wifiNet(id = "net1", ssid = "HomeWifi")

        engine.evaluateTick(homeNet, 0L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.TRUSTED_FALLBACK, engine.evaluateTick(homeNet, 25L, false, 300, trusted, false, false).state)

        val cafeNet = wifiNet(id = "net2", gw = "10.0.0.1", ssid = "PublicCafe")
        val afterMove = engine.evaluateTick(cafeNet, 30L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, afterMove.state)
        assertTrue(afterMove.shouldTunnelBeUp)
        assertFalse(engine.isTrustedFallbackActive)
    }

    @Test
    fun allowManualStopFalseRejectsStopAndTrueAllowsUntilNetworkChange() {
        val engine = VpnPolicyEngine()
        val net1 = wifiNet(id = "net1", ssid = "HomeWifi")

        // Connect on net1 first so subsequent manual stop acts on the active network
        engine.evaluateTick(net1, 5L, false, 300, emptySet(), true, false)

        assertFalse(engine.requestManualStop(allowManualStop = false))
        assertFalse(engine.isManualStopActive)

        assertTrue(engine.requestManualStop(allowManualStop = true))
        val stopped = engine.evaluateTick(net1, 10L, true, 300, emptySet(), false, false)
        assertEquals(VpnPolicyState.MANUAL_STOP, stopped.state)
        assertFalse(stopped.shouldTunnelBeUp)
        assertFalse(stopped.shouldKillSwitchBeActive)

        // Switching networks clears MANUAL_STOP automatically
        val net2 = wifiNet(id = "net2", gw = "172.16.0.1", ssid = "OtherWifi")
        val changed = engine.evaluateTick(net2, 20L, true, 300, emptySet(), false, false)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, changed.state)
        assertTrue(changed.shouldTunnelBeUp)
        assertFalse(engine.isManualStopActive)
    }

    @Test
    fun captivePortalRespectsGraceThenFallsBackOrEnforcesKillSwitch() {
        val engine = VpnPolicyEngine()
        val portalUntrusted = wifiNet(id = "p1", ssid = "AirportPortal", captive = true)

        val duringGrace = engine.evaluateTick(portalUntrusted, 0L, false, 120, emptySet(), false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, duringGrace.state)
        assertFalse(duringGrace.shouldTunnelBeUp)
        assertFalse(duringGrace.shouldKillSwitchBeActive)

        val afterTimeout = engine.evaluateTick(portalUntrusted, 125L, false, 120, emptySet(), false, null)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, afterTimeout.state)
        assertTrue(afterTimeout.shouldTunnelBeUp)
        assertTrue(afterTimeout.shouldKillSwitchBeActive)

        // Trusted SSID captive portal falls back instead of enforcing kill switch
        val portalTrusted = wifiNet(id = "p2", ssid = "PartnerHotel", captive = true)
        engine.evaluateTick(portalTrusted, 200L, false, 120, setOf("PartnerHotel"), false, null)
        val trustedTimeout = engine.evaluateTick(portalTrusted, 325L, false, 120, setOf("PartnerHotel"), false, null)
        assertEquals(VpnPolicyState.TRUSTED_FALLBACK, trustedTimeout.state)
        assertFalse(trustedTimeout.shouldKillSwitchBeActive)
    }
}
