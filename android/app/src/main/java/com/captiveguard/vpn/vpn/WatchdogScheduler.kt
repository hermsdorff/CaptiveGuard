package com.captiveguard.vpn.vpn

/**
 * Event sources that wake the watchdog loop before its next scheduled deadline.
 */
enum class WatchdogTrigger {
    INITIAL,
    NETWORK_CHANGED,
    CONFIG_UPDATED,
    MANUAL_ACTION,
    SCREEN_ON,
    TIMEOUT
}

/**
 * Evaluates WireGuard tunnel health using the backend's latest handshake timestamp
 * instead of spawning `/system/bin/ping` subprocesses.
 */
object WireGuardHealthEvaluator {
    /** Matches WireGuard `REJECT_AFTER_TIME` (180 seconds). */
    const val MAX_HANDSHAKE_AGE_MS = 180_000L

    fun isHandshakeHealthy(
        isTunnelUp: Boolean,
        lastHandshakeEpochMs: Long,
        nowEpochMs: Long,
        maxHandshakeAgeMs: Long = MAX_HANDSHAKE_AGE_MS
    ): Boolean {
        if (!isTunnelUp || lastHandshakeEpochMs <= 0L) return false
        return (nowEpochMs - lastHandshakeEpochMs) <= maxHandshakeAgeMs
    }
}

/**
 * Computes adaptive sleep deadlines for the event-driven watchdog loop.
 */
object WatchdogDeadlineCalculator {
    const val IDLE_CONNECTED_DELAY_MS = 60_000L
    const val IDLE_PASSIVE_DELAY_MS = 60_000L
    const val ACTIVE_HANDSHAKE_DELAY_MS = 2_000L
    const val FAILING_RECOVERY_DELAY_MS = 3_000L
    const val CAPTIVE_PORTAL_MAX_STEP_MS = 15_000L
    const val CORPORATE_RECHECK_DELAY_MS = 15_000L
    const val MIN_DEADLINE_MS = 1_000L

    fun computeNextDelayMs(
        decision: VpnPolicyDecision,
        hasWireGuardConfig: Boolean,
        tunnelActionTaken: Boolean,
        corporateRecheckFastRetry: Boolean = false
    ): Long {
        if (tunnelActionTaken && hasWireGuardConfig) {
            return ACTIVE_HANDSHAKE_DELAY_MS
        }

        return when (decision.state) {
            VpnPolicyState.CONNECTED -> {
                if (corporateRecheckFastRetry && decision.needCorporateRecheck) {
                    CORPORATE_RECHECK_DELAY_MS
                } else {
                    IDLE_CONNECTED_DELAY_MS
                }
            }
            VpnPolicyState.ON_CORPORATE_NETWORK,
            VpnPolicyState.TRUSTED_FALLBACK,
            VpnPolicyState.MANUAL_STOP,
            VpnPolicyState.NO_NETWORK -> IDLE_PASSIVE_DELAY_MS
            VpnPolicyState.KILLSWITCH_ENFORCED -> {
                if (hasWireGuardConfig) FAILING_RECOVERY_DELAY_MS else IDLE_PASSIVE_DELAY_MS
            }
            VpnPolicyState.CAPTIVE_GRACE -> {
                val graceMs = decision.graceRemainingSeconds?.let { (it * 1_000L).coerceAtLeast(MIN_DEADLINE_MS) }
                if (decision.shouldTunnelBeUp) {
                    if (!hasWireGuardConfig) {
                        IDLE_PASSIVE_DELAY_MS
                    } else if (graceMs != null) {
                        minOf(ACTIVE_HANDSHAKE_DELAY_MS, graceMs)
                    } else {
                        ACTIVE_HANDSHAKE_DELAY_MS
                    }
                } else {
                    if (graceMs != null) {
                        minOf(CAPTIVE_PORTAL_MAX_STEP_MS, graceMs)
                    } else {
                        CAPTIVE_PORTAL_MAX_STEP_MS
                    }
                }
            }
        }
    }
}

/**
 * Determines whether the UsageStats foreground-app polling fallback should run.
 */
object ForegroundPollPolicy {
    const val FALLBACK_POLL_INTERVAL_MS = 2_000L

    fun shouldRunUsageStatsFallback(
        adultAppGuardEnabled: Boolean,
        isScreenInteractive: Boolean,
        isAccessibilityActive: Boolean
    ): Boolean = adultAppGuardEnabled && isScreenInteractive && !isAccessibilityActive
}
