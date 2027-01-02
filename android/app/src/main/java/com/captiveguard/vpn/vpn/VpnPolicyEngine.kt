package com.captiveguard.vpn.vpn

import com.captiveguard.vpn.data.TransportType

/**
 * Pure-Kotlin state machine mirroring the Linux desktop business rules in
 * `vpn-watchdog.sh`, `wg0-captive-wait.sh`, and `wg-control.sh`.
 */
enum class VpnPolicyState {
    NO_NETWORK,
    ON_CORPORATE_NETWORK,
    CAPTIVE_GRACE,
    CONNECTED,
    TRUSTED_FALLBACK,
    MANUAL_STOP,
    KILLSWITCH_ENFORCED
}

data class PolicyNetworkInput(
    val hasNetwork: Boolean,
    val signature: String,
    val ssid: String,
    val hasCaptivePortal: Boolean,
    val isValidated: Boolean = false,
    val transport: TransportType = TransportType.OTHER
)

data class VpnPolicyDecision(
    val state: VpnPolicyState,
    val shouldTunnelBeUp: Boolean,
    val shouldKillSwitchBeActive: Boolean,
    val shouldRefreshEndpoint: Boolean = false,
    val captiveElapsedSeconds: Int = 0,
    val isCorporateNetwork: Boolean = false,
    val isTrustedSsid: Boolean = false,
    val needCorporateRecheck: Boolean = false,
    val networkChanged: Boolean = false,
    val reason: String = "",
    val graceRemainingSeconds: Long? = null
)

class VpnPolicyEngine {

    private var lastNetSignature: String? = null
    private var lastBaseNetworkSignature: String? = null
    private var lastNetworkWasValidated: Boolean = false
    private var validationLostOnSameNetwork: Boolean = false
    private var graceStartSeconds: Long = 0L
    private var atHome: Boolean = false
    private var corporateCheckResolved: Boolean = false
    private var manualStopActive: Boolean = false
    private var trustedFallbackActive: Boolean = false
    private var wgEverUp: Boolean = false
    private var wgFailCount: Int = 0

    val isManualStopActive: Boolean
        get() = manualStopActive

    val isAtHome: Boolean
        get() = atHome

    val isTrustedFallbackActive: Boolean
        get() = trustedFallbackActive

    val consecutiveFailures: Int
        get() = wgFailCount

    /**
     * Requests a manual VPN stop. Mirrors `wg-control.sh stop`:
     * rejected when `allowManualStop == false`.
     */
    fun requestManualStop(allowManualStop: Boolean): Boolean {
        if (!allowManualStop) {
            return false
        }
        manualStopActive = true
        return true
    }

    /**
     * Requests a manual VPN start. Mirrors `wg-control.sh start`:
     * clears manual stop and trusted fallback flags.
     */
    fun requestManualStart(nowSeconds: Long) {
        manualStopActive = false
        trustedFallbackActive = false
        graceStartSeconds = nowSeconds
        wgEverUp = false
        wgFailCount = 0
    }

    /**
     * Evaluates one watchdog tick and returns the desired tunnel/kill-switch state.
     *
     * @param network Current physical network state.
     * @param nowSeconds Monotonic or epoch timestamp in seconds.
     * @param allowManualStop Policy flag from `ALLOW_MANUAL_STOP`.
     * @param captiveTimeoutSeconds Grace period before enforcing kill switch (default 300s).
     * @param trustedSsids Parsed set of trusted SSIDs from `trusted-ssids.conf`.
     * @param wgHealthy True when WireGuard tunnel is up and passes health check (`WG_GW` ping or link up).
     * @param corporateProbeResult `true` = on corporate network, `false` = outside, `null` = DNS/HTTP not ready yet.
     */
    fun evaluateTick(
        network: PolicyNetworkInput,
        nowSeconds: Long,
        allowManualStop: Boolean,
        captiveTimeoutSeconds: Int,
        trustedSsids: Set<String>,
        wgHealthy: Boolean,
        corporateProbeResult: Boolean?
    ): VpnPolicyDecision {
        val timeout = captiveTimeoutSeconds.coerceIn(60, 3600)
        val isTrustedSsidMatch = network.ssid.isNotEmpty() && network.ssid in trustedSsids
        val isEffectiveTrusted = isTrustedSsidMatch && network.isValidated
        val validationTag = "isValidated=${network.isValidated}"

        if (!network.hasNetwork) {
            lastNetSignature = null
            lastBaseNetworkSignature = null
            lastNetworkWasValidated = false
            validationLostOnSameNetwork = false
            trustedFallbackActive = false
            atHome = false
            corporateCheckResolved = false
            wgEverUp = false
            wgFailCount = 0
            return VpnPolicyDecision(
                state = VpnPolicyState.NO_NETWORK,
                shouldTunnelBeUp = false,
                shouldKillSwitchBeActive = false,
                isCorporateNetwork = false,
                isTrustedSsid = false,
                reason = "No active physical network ($validationTag)"
            )
        }

        // 1. Detect network, SSID, or validation state change (resets flags just like vpn-watchdog.sh).
        val baseSignature = extractBaseSignature(network.signature)
        val effectiveSignature = "$baseSignature|v=${if (network.isValidated) 1 else 0}"
        var networkChanged = false
        if (effectiveSignature != lastNetSignature) {
            networkChanged = true
            validationLostOnSameNetwork =
                (baseSignature == lastBaseNetworkSignature) && lastNetworkWasValidated && !network.isValidated
            lastNetSignature = effectiveSignature
            lastBaseNetworkSignature = baseSignature
            lastNetworkWasValidated = network.isValidated
            manualStopActive = false
            trustedFallbackActive = false
            wgEverUp = false
            wgFailCount = 0
            graceStartSeconds = nowSeconds
            atHome = false
            corporateCheckResolved = false
        }

        // 2. Enforce ALLOW_MANUAL_STOP policy.
        if (!allowManualStop) {
            manualStopActive = false
        } else if (manualStopActive) {
            return VpnPolicyDecision(
                state = VpnPolicyState.MANUAL_STOP,
                shouldTunnelBeUp = false,
                shouldKillSwitchBeActive = false,
                isCorporateNetwork = false,
                isTrustedSsid = isEffectiveTrusted,
                networkChanged = networkChanged,
                reason = "Manual stop active (ALLOW_MANUAL_STOP=1, $validationTag)"
            )
        }

        // 3. Respect active trusted-SSID fallback only while still on a validated trusted SSID.
        if (trustedFallbackActive) {
            if (isEffectiveTrusted) {
                return VpnPolicyDecision(
                    state = VpnPolicyState.TRUSTED_FALLBACK,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    isCorporateNetwork = false,
                    isTrustedSsid = true,
                    networkChanged = networkChanged,
                    reason = "Trusted SSID fallback active (${network.ssid}, $validationTag)"
                )
            } else {
                // Left trusted SSID or lost validation: clear fallback and immediately re-evaluate.
                trustedFallbackActive = false
                graceStartSeconds = nowSeconds
                wgEverUp = false
                wgFailCount = 0
            }
        }

        // 4. Resolve corporate / on-premise detection (VPN_HOST) only when network is validated.
        if (network.isValidated && !corporateCheckResolved && corporateProbeResult != null) {
            corporateCheckResolved = true
            atHome = corporateProbeResult
        }

        if (atHome && network.isValidated) {
            return VpnPolicyDecision(
                state = VpnPolicyState.ON_CORPORATE_NETWORK,
                shouldTunnelBeUp = false,
                shouldKillSwitchBeActive = false,
                isCorporateNetwork = true,
                isTrustedSsid = isEffectiveTrusted,
                networkChanged = networkChanged,
                reason = "Connected to corporate network (VPN_HOST match, $validationTag)"
            )
        }

        val elapsed = (nowSeconds - graceStartSeconds).coerceAtLeast(0L)
        val elapsedInt = elapsed.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val needCorporateRecheck = network.isValidated && !corporateCheckResolved

        // 5. Captive portal active: keep network open during grace period.
        if (network.hasCaptivePortal) {
            return if (elapsed < timeout) {
                VpnPolicyDecision(
                    state = VpnPolicyState.CAPTIVE_GRACE,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = isEffectiveTrusted,
                    needCorporateRecheck = needCorporateRecheck,
                    networkChanged = networkChanged,
                    reason = "Captive portal detected; grace window ${elapsedInt}s/${timeout}s ($validationTag)",
                    graceRemainingSeconds = (timeout - elapsed).coerceAtLeast(1L)
                )
            } else if (isEffectiveTrusted) {
                trustedFallbackActive = true
                VpnPolicyDecision(
                    state = VpnPolicyState.TRUSTED_FALLBACK,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = true,
                    networkChanged = networkChanged,
                    reason = "Captive portal timeout on trusted SSID (${network.ssid}); fallback enabled ($validationTag)"
                )
            } else {
                val targetDesc = if (isTrustedSsidMatch) {
                    "unvalidated trusted SSID (${network.ssid})"
                } else {
                    "untrusted network"
                }
                VpnPolicyDecision(
                    state = VpnPolicyState.KILLSWITCH_ENFORCED,
                    shouldTunnelBeUp = true,
                    shouldKillSwitchBeActive = true,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = false,
                    needCorporateRecheck = needCorporateRecheck,
                    networkChanged = networkChanged,
                    reason = "Captive portal timeout on $targetDesc ($validationTag); kill switch enforced"
                )
            }
        }

        // 6. Normal network evaluation: keep tunnel UP and check health.
        if (wgHealthy) {
            // Re-verify corporate network after handshake if DNS wasn't ready initially
            // (matches wg0-captive-wait.sh line 189), only on a validated network.
            if (network.isValidated && !corporateCheckResolved && corporateProbeResult == true) {
                corporateCheckResolved = true
                atHome = true
                return VpnPolicyDecision(
                    state = VpnPolicyState.ON_CORPORATE_NETWORK,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    isCorporateNetwork = true,
                    isTrustedSsid = isEffectiveTrusted,
                    networkChanged = networkChanged,
                    reason = "Corporate network confirmed after handshake ($validationTag)"
                )
            }
            wgEverUp = true
            wgFailCount = 0
            return VpnPolicyDecision(
                state = VpnPolicyState.CONNECTED,
                shouldTunnelBeUp = true,
                shouldKillSwitchBeActive = true,
                captiveElapsedSeconds = elapsedInt,
                isCorporateNetwork = false,
                isTrustedSsid = isEffectiveTrusted,
                needCorporateRecheck = needCorporateRecheck,
                networkChanged = networkChanged,
                reason = "WireGuard connected and healthy ($validationTag)"
            )
        }

        // 7a. Validated trusted SSID: apply existing 20s initial / 3 drop fallback policy.
        if (isEffectiveTrusted) {
            wgFailCount += 1
            val droppedAfterUp = wgEverUp && wgFailCount >= TRUSTED_DROP_FAILS
            val failedInitialConnect = !wgEverUp && elapsed >= TRUSTED_CONNECT_TIMEOUT_SECONDS
            if (droppedAfterUp || failedInitialConnect) {
                trustedFallbackActive = true
                val detail = if (droppedAfterUp) {
                    "WireGuard dropped ($wgFailCount failures) on trusted SSID (${network.ssid})"
                } else {
                    "WireGuard failed to connect after ${elapsed}s on trusted SSID (${network.ssid})"
                }
                return VpnPolicyDecision(
                    state = VpnPolicyState.TRUSTED_FALLBACK,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = true,
                    networkChanged = networkChanged,
                    reason = "$detail ($validationTag); releasing network"
                )
            }
            return VpnPolicyDecision(
                state = VpnPolicyState.CAPTIVE_GRACE,
                shouldTunnelBeUp = true,
                shouldKillSwitchBeActive = false,
                captiveElapsedSeconds = elapsedInt,
                isCorporateNetwork = false,
                isTrustedSsid = true,
                needCorporateRecheck = needCorporateRecheck,
                networkChanged = networkChanged,
                reason = "Waiting for WireGuard on trusted SSID (${elapsedInt}s, $validationTag)",
                graceRemainingSeconds = if (!wgEverUp) (TRUSTED_CONNECT_TIMEOUT_SECONDS - elapsed).coerceAtLeast(1L) else null
            )
        }

        // 7b. Trusted SSID without Android validation: never fall back open; short grace only on fresh association.
        if (isTrustedSsidMatch && !network.isValidated) {
            if (!validationLostOnSameNetwork && !wgEverUp && elapsed < VALIDATION_GRACE_SECONDS) {
                return VpnPolicyDecision(
                    state = VpnPolicyState.CAPTIVE_GRACE,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = false,
                    needCorporateRecheck = false,
                    networkChanged = networkChanged,
                    reason = "Waiting for network validation on trusted SSID (${network.ssid}) (${elapsedInt}s/${VALIDATION_GRACE_SECONDS}s, $validationTag)",
                    graceRemainingSeconds = (VALIDATION_GRACE_SECONDS - elapsed).coerceAtLeast(1L)
                )
            }
            wgFailCount += 1
            val refresh = (wgFailCount % ENDPOINT_REFRESH_INTERVAL_FAILS) == 0
            val reason = if (validationLostOnSameNetwork) {
                "Trusted SSID (${network.ssid}) lost validation ($validationTag); kill switch enforced"
            } else {
                "Trusted SSID (${network.ssid}) not validated after ${elapsedInt}s ($validationTag); kill switch enforced"
            }
            return VpnPolicyDecision(
                state = VpnPolicyState.KILLSWITCH_ENFORCED,
                shouldTunnelBeUp = true,
                shouldKillSwitchBeActive = true,
                shouldRefreshEndpoint = refresh,
                captiveElapsedSeconds = elapsedInt,
                isCorporateNetwork = false,
                isTrustedSsid = false,
                needCorporateRecheck = false,
                networkChanged = networkChanged,
                reason = reason
            )
        }

        // 7c. Untrusted network: grace window before kill switch kicks in (immediate if validation was lost).
        wgFailCount += 1
        val refresh = (wgFailCount % ENDPOINT_REFRESH_INTERVAL_FAILS) == 0
        return if (validationLostOnSameNetwork || elapsed >= timeout) {
            val reason = if (validationLostOnSameNetwork) {
                "Untrusted network lost validation ($validationTag); kill switch enforced"
            } else {
                "Untrusted network timeout (${elapsedInt}s/${timeout}s, $validationTag); kill switch enforced"
            }
            VpnPolicyDecision(
                state = VpnPolicyState.KILLSWITCH_ENFORCED,
                shouldTunnelBeUp = true,
                shouldKillSwitchBeActive = true,
                shouldRefreshEndpoint = refresh,
                captiveElapsedSeconds = elapsedInt,
                isCorporateNetwork = false,
                isTrustedSsid = false,
                needCorporateRecheck = needCorporateRecheck,
                networkChanged = networkChanged,
                reason = reason
            )
        } else {
            VpnPolicyDecision(
                state = VpnPolicyState.CAPTIVE_GRACE,
                shouldTunnelBeUp = true,
                shouldKillSwitchBeActive = false,
                shouldRefreshEndpoint = refresh,
                captiveElapsedSeconds = elapsedInt,
                isCorporateNetwork = false,
                isTrustedSsid = false,
                needCorporateRecheck = needCorporateRecheck,
                networkChanged = networkChanged,
                reason = "Connecting WireGuard / portal grace (${elapsedInt}s/${timeout}s, $validationTag)",
                graceRemainingSeconds = (timeout - elapsed).coerceAtLeast(1L)
            )
        }
    }

    private fun extractBaseSignature(signature: String): String {
        return when {
            signature.endsWith("|v1") -> signature.removeSuffix("|v1")
            signature.endsWith("|v0") -> signature.removeSuffix("|v0")
            else -> signature
        }
    }

    companion object {
        const val VALIDATION_GRACE_SECONDS = 10L
        const val TRUSTED_CONNECT_TIMEOUT_SECONDS = 20L
        const val TRUSTED_DROP_FAILS = 3
        const val ENDPOINT_REFRESH_INTERVAL_FAILS = 5
    }
}
