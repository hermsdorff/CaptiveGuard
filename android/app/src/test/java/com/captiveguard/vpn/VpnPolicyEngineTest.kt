package com.captiveguard.vpn

import com.captiveguard.vpn.data.TransportType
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
        captive: Boolean = false,
        validated: Boolean = true,
        transport: TransportType = TransportType.WIFI
    ) = PolicyNetworkInput(
        hasNetwork = true,
        signature = "$id|$gw|$ssid|${if (validated) "v1" else "v0"}",
        ssid = ssid,
        hasCaptivePortal = captive,
        isValidated = validated,
        transport = transport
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

    @Test
    fun unvalidatedTrustedSsidUsesShortGraceThenEnforcesKillSwitchNeverFallback() {
        val engine = VpnPolicyEngine()
        val trusted = setOf("CorpWifi")
        val unvalidated = wifiNet(id = "net1", ssid = "CorpWifi", validated = false)

        val t0 = engine.evaluateTick(unvalidated, 100L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, t0.state)
        assertFalse(t0.shouldTunnelBeUp)
        assertFalse(t0.shouldKillSwitchBeActive)
        assertTrue(t0.reason.contains("isValidated=false"))

        val t9 = engine.evaluateTick(unvalidated, 109L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, t9.state)
        assertFalse(t9.shouldTunnelBeUp)
        assertFalse(t9.shouldKillSwitchBeActive)

        val t10 = engine.evaluateTick(unvalidated, 110L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, t10.state)
        assertTrue(t10.shouldTunnelBeUp)
        assertTrue(t10.shouldKillSwitchBeActive)
        assertFalse(engine.isTrustedFallbackActive)
        assertTrue(t10.reason.contains("isValidated=false"))

        // Past the 20s trusted connect timeout it must still stay fail-closed.
        val t25 = engine.evaluateTick(unvalidated, 125L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, t25.state)
        assertTrue(t25.shouldTunnelBeUp)
        assertTrue(t25.shouldKillSwitchBeActive)
        assertFalse(engine.isTrustedFallbackActive)

        // Once WireGuard comes up, state moves to CONNECTED with kill switch active.
        val connected = engine.evaluateTick(unvalidated, 128L, false, 300, trusted, true, null)
        assertEquals(VpnPolicyState.CONNECTED, connected.state)
        assertTrue(connected.shouldTunnelBeUp)
        assertTrue(connected.shouldKillSwitchBeActive)
        assertTrue(connected.reason.contains("isValidated=false"))
    }

    @Test
    fun unvalidatedCorporateNetworkNeverDisablesTunnelOrKillSwitch() {
        val engine = VpnPolicyEngine()
        val trusted = setOf("CorpWifi")
        val unvalidated = wifiNet(id = "net1", ssid = "CorpWifi", validated = false)

        // Before handshake (even with corporateProbeResult = true)
        val t0 = engine.evaluateTick(unvalidated, 0L, false, 300, trusted, false, true)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, t0.state)
        assertFalse(t0.isCorporateNetwork)
        assertFalse(t0.needCorporateRecheck)

        val t10 = engine.evaluateTick(unvalidated, 10L, false, 300, trusted, false, true)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, t10.state)
        assertFalse(t10.isCorporateNetwork)
        assertTrue(t10.shouldTunnelBeUp)
        assertTrue(t10.shouldKillSwitchBeActive)
        assertFalse(engine.isAtHome)

        // After handshake (wgHealthy = true) corporateProbeResult = true still must NOT release tunnel
        val connected = engine.evaluateTick(unvalidated, 15L, false, 300, trusted, true, true)
        assertEquals(VpnPolicyState.CONNECTED, connected.state)
        assertFalse(connected.isCorporateNetwork)
        assertTrue(connected.shouldTunnelBeUp)
        assertTrue(connected.shouldKillSwitchBeActive)
        assertFalse(engine.isAtHome)
        assertTrue(connected.reason.contains("isValidated=false"))
    }

    @Test
    fun validatedToUnvalidatedTransitionOnCorporateAndTrustedClearsStateAndEnforcesKillSwitch() {
        // Path 1: corporate network loses validation (even when caller passes raw signature without |v1/|v0)
        val corpEngine = VpnPolicyEngine()
        val rawSig = "net1|192.168.1.1|CorpWifi"
        val corpValidated = PolicyNetworkInput(
            hasNetwork = true,
            signature = rawSig,
            ssid = "CorpWifi",
            hasCaptivePortal = false,
            isValidated = true,
            transport = TransportType.WIFI
        )
        val corpUnvalidated = corpValidated.copy(isValidated = false)

        val onCorp = corpEngine.evaluateTick(corpValidated, 100L, false, 300, setOf("CorpWifi"), false, true)
        assertEquals(VpnPolicyState.ON_CORPORATE_NETWORK, onCorp.state)
        assertTrue(corpEngine.isAtHome)

        val lostValidationCorp = corpEngine.evaluateTick(corpUnvalidated, 105L, false, 300, setOf("CorpWifi"), false, true)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, lostValidationCorp.state)
        assertTrue(lostValidationCorp.networkChanged)
        assertTrue(lostValidationCorp.shouldTunnelBeUp)
        assertTrue(lostValidationCorp.shouldKillSwitchBeActive)
        assertFalse(corpEngine.isAtHome)
        assertTrue(lostValidationCorp.reason.contains("isValidated=false"))

        val corpRecoveredWg = corpEngine.evaluateTick(corpUnvalidated, 108L, false, 300, setOf("CorpWifi"), true, true)
        assertEquals(VpnPolicyState.CONNECTED, corpRecoveredWg.state)
        assertTrue(corpRecoveredWg.shouldTunnelBeUp)
        assertTrue(corpRecoveredWg.shouldKillSwitchBeActive)

        // Path 2: trusted fallback loses validation
        val fallbackEngine = VpnPolicyEngine()
        val trusted = setOf("CorpWifi")
        val trustedValidated = wifiNet(id = "net2", ssid = "CorpWifi", validated = true)
        val trustedUnvalidated = wifiNet(id = "net2", ssid = "CorpWifi", validated = false)

        fallbackEngine.evaluateTick(trustedValidated, 0L, false, 300, trusted, false, false)
        val fb = fallbackEngine.evaluateTick(trustedValidated, 20L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.TRUSTED_FALLBACK, fb.state)
        assertTrue(fallbackEngine.isTrustedFallbackActive)

        val lostValidationFb = fallbackEngine.evaluateTick(trustedUnvalidated, 25L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, lostValidationFb.state)
        assertTrue(lostValidationFb.networkChanged)
        assertTrue(lostValidationFb.shouldTunnelBeUp)
        assertTrue(lostValidationFb.shouldKillSwitchBeActive)
        assertFalse(fallbackEngine.isTrustedFallbackActive)
        assertTrue(lostValidationFb.reason.contains("isValidated=false"))
    }

    @Test
    fun unvalidatedToValidatedTransitionAllowsCorporateAndTrustedBehavior() {
        val engine = VpnPolicyEngine()
        val trusted = setOf("CorpWifi")
        val unvalidated = wifiNet(id = "net1", ssid = "CorpWifi", validated = false)
        val validated = wifiNet(id = "net1", ssid = "CorpWifi", validated = true)

        engine.evaluateTick(unvalidated, 0L, false, 300, trusted, false, null)
        val enforced = engine.evaluateTick(unvalidated, 12L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, enforced.state)

        val backToValidatedCorp = engine.evaluateTick(validated, 15L, false, 300, trusted, false, true)
        assertEquals(VpnPolicyState.ON_CORPORATE_NETWORK, backToValidatedCorp.state)
        assertTrue(backToValidatedCorp.networkChanged)
        assertFalse(backToValidatedCorp.shouldTunnelBeUp)
        assertFalse(backToValidatedCorp.shouldKillSwitchBeActive)
        assertTrue(backToValidatedCorp.reason.contains("isValidated=true"))

        // Also verify validated trusted non-corporate behavior works after transition.
        val engine2 = VpnPolicyEngine()
        engine2.evaluateTick(unvalidated, 0L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, engine2.evaluateTick(unvalidated, 12L, false, 300, trusted, false, null).state)
        val tValid = engine2.evaluateTick(validated, 15L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, tValid.state)
        assertTrue(tValid.isTrustedSsid)
        assertTrue(tValid.reason.contains("isValidated=true"))
        val tFallback = engine2.evaluateTick(validated, 35L, false, 300, trusted, false, false)
        assertEquals(VpnPolicyState.TRUSTED_FALLBACK, tFallback.state)
        assertTrue(tFallback.reason.contains("isValidated=true"))
    }

    @Test
    fun normalReconnectionOnTrustedCorporateNetworkDoesNotOscillate() {
        val engine = VpnPolicyEngine()
        val trusted = setOf("CorpWifi")

        val noNet = engine.evaluateTick(PolicyNetworkInput(false, "", "", false), 0L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.NO_NETWORK, noNet.state)
        assertFalse(noNet.shouldTunnelBeUp)
        assertFalse(noNet.shouldKillSwitchBeActive)

        val associating = engine.evaluateTick(wifiNet(id = "net1", ssid = "CorpWifi", validated = false), 1L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, associating.state)
        assertFalse(associating.shouldTunnelBeUp)
        assertFalse(associating.shouldKillSwitchBeActive)

        val stillValidating = engine.evaluateTick(wifiNet(id = "net1", ssid = "CorpWifi", validated = false), 4L, false, 300, trusted, false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, stillValidating.state)
        assertFalse(stillValidating.shouldTunnelBeUp)
        assertFalse(stillValidating.shouldKillSwitchBeActive)

        val validatedCorp = engine.evaluateTick(wifiNet(id = "net1", ssid = "CorpWifi", validated = true), 5L, false, 300, trusted, false, true)
        assertEquals(VpnPolicyState.ON_CORPORATE_NETWORK, validatedCorp.state)
        assertFalse(validatedCorp.shouldTunnelBeUp)
        assertFalse(validatedCorp.shouldKillSwitchBeActive)
    }

    @Test
    fun captivePortalOnUnvalidatedTrustedSsidEnforcesKillSwitchAfterTimeout() {
        val engine = VpnPolicyEngine()
        val trusted = setOf("PartnerHotel")
        val portalTrustedUnvalidated = wifiNet(id = "p3", ssid = "PartnerHotel", captive = true, validated = false)

        val duringGrace = engine.evaluateTick(portalTrustedUnvalidated, 0L, false, 120, trusted, false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, duringGrace.state)
        assertFalse(duringGrace.shouldTunnelBeUp)
        assertFalse(duringGrace.shouldKillSwitchBeActive)
        assertTrue(duringGrace.reason.contains("isValidated=false"))

        val afterTimeout = engine.evaluateTick(portalTrustedUnvalidated, 125L, false, 120, trusted, false, null)
        assertEquals(VpnPolicyState.KILLSWITCH_ENFORCED, afterTimeout.state)
        assertTrue(afterTimeout.shouldTunnelBeUp)
        assertTrue(afterTimeout.shouldKillSwitchBeActive)
        assertFalse(engine.isTrustedFallbackActive)
        assertTrue(afterTimeout.reason.contains("isValidated=false"))
    }

    @Test
    fun graceRemainingSecondsPopulatedAcrossAllCaptiveGracePaths() {
        // 1. Captive portal grace
        val e1 = VpnPolicyEngine()
        val portal = wifiNet(id = "g1", ssid = "Cafe", captive = true, validated = true)
        val portalDecision = e1.evaluateTick(portal, 100L, false, 120, emptySet(), false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, portalDecision.state)
        assertEquals(120L, portalDecision.graceRemainingSeconds)
        val portalLater = e1.evaluateTick(portal, 145L, false, 120, emptySet(), false, null)
        assertEquals(75L, portalLater.graceRemainingSeconds)

        // 2. Validated trusted SSID waiting for initial WireGuard connect
        val e2 = VpnPolicyEngine()
        val trustedNet = wifiNet(id = "g2", ssid = "CorpWifi", validated = true)
        val trustedWait = e2.evaluateTick(trustedNet, 10L, false, 300, setOf("CorpWifi"), false, false)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, trustedWait.state)
        assertEquals(VpnPolicyEngine.TRUSTED_CONNECT_TIMEOUT_SECONDS, trustedWait.graceRemainingSeconds)

        // 3. Unvalidated trusted SSID short validation grace
        val e3 = VpnPolicyEngine()
        val unvalTrusted = wifiNet(id = "g3", ssid = "CorpWifi", validated = false)
        val unvalGrace = e3.evaluateTick(unvalTrusted, 20L, false, 300, setOf("CorpWifi"), false, null)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, unvalGrace.state)
        assertEquals(VpnPolicyEngine.VALIDATION_GRACE_SECONDS, unvalGrace.graceRemainingSeconds)
        val unvalGraceLater = e3.evaluateTick(unvalTrusted, 24L, false, 300, setOf("CorpWifi"), false, null)
        assertEquals(6L, unvalGraceLater.graceRemainingSeconds)

        // 4. Untrusted network connecting / portal grace
        val e4 = VpnPolicyEngine()
        val untrusted = wifiNet(id = "g4", ssid = "Public", validated = true)
        val untrustedGrace = e4.evaluateTick(untrusted, 50L, false, 180, emptySet(), false, false)
        assertEquals(VpnPolicyState.CAPTIVE_GRACE, untrustedGrace.state)
        assertEquals(180L, untrustedGrace.graceRemainingSeconds)
    }
}
