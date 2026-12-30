package com.captiveguard.vpn.vpn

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
    val hasCaptivePortal: Boolean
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
    val reason: String = ""
)

class VpnPolicyEngine {

    private var lastNetSignature: String? = null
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
        val isTrusted = network.ssid.isNotEmpty() && network.ssid in trustedSsids

        if (!network.hasNetwork) {
            lastNetSignature = null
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
                reason = "No active physical network"
            )
        }

        // 1. Detect network or SSID change (resets flags just like vpn-watchdog.sh).
        var networkChanged = false
        if (network.signature != lastNetSignature) {
            networkChanged = true
            lastNetSignature = network.signature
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
                isTrustedSsid = isTrusted,
                networkChanged = networkChanged,
                reason = "Manual stop active (ALLOW_MANUAL_STOP=1)"
            )
        }

        // 3. Respect active trusted-SSID fallback while still on a trusted SSID.
        if (trustedFallbackActive) {
            if (isTrusted) {
                return VpnPolicyDecision(
                    state = VpnPolicyState.TRUSTED_FALLBACK,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    isCorporateNetwork = false,
                    isTrustedSsid = true,
                    networkChanged = networkChanged,
                    reason = "Trusted SSID fallback active (${network.ssid})"
                )
            } else {
                // Left trusted SSID: clear fallback and immediately try reconnecting.
                trustedFallbackActive = false
                graceStartSeconds = nowSeconds
                wgEverUp = false
                wgFailCount = 0
            }
        }

        // 4. Resolve corporate / on-premise detection (VPN_HOST).
        if (!corporateCheckResolved && corporateProbeResult != null) {
            corporateCheckResolved = true
            atHome = corporateProbeResult
        }

        if (atHome) {
            return VpnPolicyDecision(
                state = VpnPolicyState.ON_CORPORATE_NETWORK,
                shouldTunnelBeUp = false,
                shouldKillSwitchBeActive = false,
                isCorporateNetwork = true,
                isTrustedSsid = isTrusted,
                networkChanged = networkChanged,
                reason = "Connected to corporate network (VPN_HOST match)"
            )
        }

        val elapsed = (nowSeconds - graceStartSeconds).coerceAtLeast(0L)
        val elapsedInt = elapsed.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val needCorporateRecheck = !corporateCheckResolved

        // 5. Captive portal active: keep network open during grace period.
        if (network.hasCaptivePortal) {
            return if (elapsed < timeout) {
                VpnPolicyDecision(
                    state = VpnPolicyState.CAPTIVE_GRACE,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = isTrusted,
                    needCorporateRecheck = needCorporateRecheck,
                    networkChanged = networkChanged,
                    reason = "Captive portal detected; grace window ${elapsedInt}s/${timeout}s"
                )
            } else if (isTrusted) {
                trustedFallbackActive = true
                VpnPolicyDecision(
                    state = VpnPolicyState.TRUSTED_FALLBACK,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = true,
                    networkChanged = networkChanged,
                    reason = "Captive portal timeout on trusted SSID (${network.ssid}); fallback enabled"
                )
            } else {
                VpnPolicyDecision(
                    state = VpnPolicyState.KILLSWITCH_ENFORCED,
                    shouldTunnelBeUp = true,
                    shouldKillSwitchBeActive = true,
                    captiveElapsedSeconds = elapsedInt,
                    isCorporateNetwork = false,
                    isTrustedSsid = false,
                    needCorporateRecheck = needCorporateRecheck,
                    networkChanged = networkChanged,
                    reason = "Captive portal timeout on untrusted network; kill switch enforced"
                )
            }
        }

        // 6. Normal network evaluation: keep tunnel UP and check health.
        if (wgHealthy) {
            // Re-verify corporate network after handshake if DNS wasn't ready initially
            // (matches wg0-captive-wait.sh line 189).
            if (!corporateCheckResolved && corporateProbeResult == true) {
                corporateCheckResolved = true
                atHome = true
                return VpnPolicyDecision(
                    state = VpnPolicyState.ON_CORPORATE_NETWORK,
                    shouldTunnelBeUp = false,
                    shouldKillSwitchBeActive = false,
                    isCorporateNetwork = true,
                    isTrustedSsid = isTrusted,
                    networkChanged = networkChanged,
                    reason = "Corporate network confirmed after handshake"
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
                isTrustedSsid = isTrusted,
                needCorporateRecheck = needCorporateRecheck,
                networkChanged = networkChanged,
                reason = "WireGuard connected and healthy"
            )
        }

        // Tunnel not healthy: increment failure count and apply trusted vs untrusted policy.
        wgFailCount += 1
        if (isTrusted) {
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
                    reason = "$detail; releasing network"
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
                reason = "Waiting for WireGuard on trusted SSID (${elapsedInt}s)"
            )
        }

        // Untrusted network: grace window before kill switch kicks in.
        val refresh = (wgFailCount % ENDPOINT_REFRESH_INTERVAL_FAILS) == 0
        return if (elapsed >= timeout) {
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
                reason = "Untrusted network timeout (${elapsedInt}s/${timeout}s); kill switch enforced"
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
                reason = "Connecting WireGuard / portal grace (${elapsedInt}s/${timeout}s)"
            )
        }
    }

    companion object {
        const val TRUSTED_CONNECT_TIMEOUT_SECONDS = 20L
        const val TRUSTED_DROP_FAILS = 3
        const val ENDPOINT_REFRESH_INTERVAL_FAILS = 5
    }
}
