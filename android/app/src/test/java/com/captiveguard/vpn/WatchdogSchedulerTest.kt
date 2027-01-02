package com.captiveguard.vpn

import com.captiveguard.vpn.vpn.ForegroundPollPolicy
import com.captiveguard.vpn.vpn.VpnPolicyDecision
import com.captiveguard.vpn.vpn.VpnPolicyState
import com.captiveguard.vpn.vpn.WatchdogDeadlineCalculator
import com.captiveguard.vpn.vpn.WireGuardHealthEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchdogSchedulerTest {

    @Test
    fun handshakeHealthChecksTunnelUpAndMaxAge() {
        val now = 1_000_000L
        val maxAge = WireGuardHealthEvaluator.MAX_HANDSHAKE_AGE_MS

        assertFalse(WireGuardHealthEvaluator.isHandshakeHealthy(isTunnelUp = false, lastHandshakeEpochMs = now, nowEpochMs = now))
        assertFalse(WireGuardHealthEvaluator.isHandshakeHealthy(isTunnelUp = true, lastHandshakeEpochMs = 0L, nowEpochMs = now))
        assertTrue(WireGuardHealthEvaluator.isHandshakeHealthy(isTunnelUp = true, lastHandshakeEpochMs = now - 5_000L, nowEpochMs = now))
        assertTrue(WireGuardHealthEvaluator.isHandshakeHealthy(isTunnelUp = true, lastHandshakeEpochMs = now - maxAge, nowEpochMs = now))
        assertFalse(WireGuardHealthEvaluator.isHandshakeHealthy(isTunnelUp = true, lastHandshakeEpochMs = now - maxAge - 1L, nowEpochMs = now))
        // Small backward clock skew keeps healthy tunnel up
        assertTrue(WireGuardHealthEvaluator.isHandshakeHealthy(isTunnelUp = true, lastHandshakeEpochMs = now + 2_000L, nowEpochMs = now))
    }

    @Test
    fun deadlineCalculatorReturnsAdaptiveIntervalsForAllStates() {
        val connected = VpnPolicyDecision(VpnPolicyState.CONNECTED, shouldTunnelBeUp = true, shouldKillSwitchBeActive = true)
        assertEquals(
            WatchdogDeadlineCalculator.IDLE_CONNECTED_DELAY_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(connected, hasWireGuardConfig = true, tunnelActionTaken = false)
        )
        assertEquals(
            WatchdogDeadlineCalculator.ACTIVE_HANDSHAKE_DELAY_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(connected, hasWireGuardConfig = true, tunnelActionTaken = true)
        )

        val connectedNeedsProbe = connected.copy(needCorporateRecheck = true)
        assertEquals(
            WatchdogDeadlineCalculator.CORPORATE_RECHECK_DELAY_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(
                connectedNeedsProbe,
                hasWireGuardConfig = true,
                tunnelActionTaken = false,
                corporateRecheckFastRetry = true
            )
        )
        assertEquals(
            WatchdogDeadlineCalculator.IDLE_CONNECTED_DELAY_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(
                connectedNeedsProbe,
                hasWireGuardConfig = true,
                tunnelActionTaken = false,
                corporateRecheckFastRetry = false
            )
        )

        for (passiveState in listOf(
            VpnPolicyState.ON_CORPORATE_NETWORK,
            VpnPolicyState.TRUSTED_FALLBACK,
            VpnPolicyState.MANUAL_STOP,
            VpnPolicyState.NO_NETWORK
        )) {
            val d = VpnPolicyDecision(passiveState, shouldTunnelBeUp = false, shouldKillSwitchBeActive = false)
            assertEquals(
                WatchdogDeadlineCalculator.IDLE_PASSIVE_DELAY_MS,
                WatchdogDeadlineCalculator.computeNextDelayMs(d, hasWireGuardConfig = true, tunnelActionTaken = false)
            )
        }

        val killSwitch = VpnPolicyDecision(VpnPolicyState.KILLSWITCH_ENFORCED, shouldTunnelBeUp = true, shouldKillSwitchBeActive = true)
        assertEquals(
            WatchdogDeadlineCalculator.FAILING_RECOVERY_DELAY_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(killSwitch, hasWireGuardConfig = true, tunnelActionTaken = false)
        )
        assertEquals(
            WatchdogDeadlineCalculator.IDLE_PASSIVE_DELAY_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(killSwitch, hasWireGuardConfig = false, tunnelActionTaken = false)
        )
    }

    @Test
    fun deadlineCalculatorHonorsGraceWindowDeadlines() {
        val captivePortalLong = VpnPolicyDecision(
            state = VpnPolicyState.CAPTIVE_GRACE,
            shouldTunnelBeUp = false,
            shouldKillSwitchBeActive = false,
            graceRemainingSeconds = 120L
        )
        assertEquals(
            WatchdogDeadlineCalculator.CAPTIVE_PORTAL_MAX_STEP_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(captivePortalLong, hasWireGuardConfig = true, tunnelActionTaken = false)
        )

        val unvalidatedTrustedGrace = captivePortalLong.copy(graceRemainingSeconds = 7L)
        assertEquals(
            7_000L,
            WatchdogDeadlineCalculator.computeNextDelayMs(unvalidatedTrustedGrace, hasWireGuardConfig = true, tunnelActionTaken = false)
        )

        val connectingWith1sLeft = VpnPolicyDecision(
            state = VpnPolicyState.CAPTIVE_GRACE,
            shouldTunnelBeUp = true,
            shouldKillSwitchBeActive = false,
            graceRemainingSeconds = 1L
        )
        assertEquals(
            1_000L,
            WatchdogDeadlineCalculator.computeNextDelayMs(connectingWith1sLeft, hasWireGuardConfig = true, tunnelActionTaken = false)
        )

        val connectingNoConfig = connectingWith1sLeft.copy(graceRemainingSeconds = 20L)
        assertEquals(
            WatchdogDeadlineCalculator.IDLE_PASSIVE_DELAY_MS,
            WatchdogDeadlineCalculator.computeNextDelayMs(connectingNoConfig, hasWireGuardConfig = false, tunnelActionTaken = false)
        )
    }

    @Test
    fun foregroundPollPolicyMatchesAllBooleanCombinations() {
        val expectedTrue = Triple(true, true, false)
        for (enabled in listOf(false, true)) {
            for (interactive in listOf(false, true)) {
                for (accessibility in listOf(false, true)) {
                    val result = ForegroundPollPolicy.shouldRunUsageStatsFallback(
                        adultAppGuardEnabled = enabled,
                        isScreenInteractive = interactive,
                        isAccessibilityActive = accessibility
                    )
                    assertEquals(Triple(enabled, interactive, accessibility) == expectedTrue, result)
                }
            }
        }
    }
}
