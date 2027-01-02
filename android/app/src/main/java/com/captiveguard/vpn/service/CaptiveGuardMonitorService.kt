package com.captiveguard.vpn.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.captiveguard.vpn.BuildConfig
import com.captiveguard.vpn.CaptiveGuardApp
import com.captiveguard.vpn.MainActivity
import com.captiveguard.vpn.R
import com.captiveguard.vpn.admin.DeviceOwnerController
import com.captiveguard.vpn.admin.ProvisioningPolicyResolver
import com.captiveguard.vpn.appguard.CaptiveGuardAccessibilityService
import com.captiveguard.vpn.appguard.PackageInstallMonitor
import com.captiveguard.vpn.appguard.UsageStatsForegroundPoller
import com.captiveguard.vpn.cloud.CloudSyncResult
import com.captiveguard.vpn.data.DeviceOwnerStatus
import com.captiveguard.vpn.data.EventCategory
import com.captiveguard.vpn.data.PermissionProfilePolicy
import com.captiveguard.vpn.data.TransportType
import com.captiveguard.vpn.vpn.ForegroundPollPolicy
import com.captiveguard.vpn.vpn.PolicyNetworkInput
import com.captiveguard.vpn.vpn.VpnPolicyEngine
import com.captiveguard.vpn.vpn.VpnPolicyState
import com.captiveguard.vpn.vpn.WatchdogDeadlineCalculator
import com.captiveguard.vpn.vpn.WatchdogTrigger
import com.captiveguard.vpn.vpn.WireGuardHealthEvaluator
import com.captiveguard.vpn.vpn.WireGuardTunnelController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class CaptiveGuardMonitorService : LifecycleService() {

    private lateinit var app: CaptiveGuardApp
    private val policyEngine = VpnPolicyEngine()
    private lateinit var usagePoller: UsageStatsForegroundPoller
    private lateinit var installMonitor: PackageInstallMonitor

    private val watchdogEvents = Channel<WatchdogTrigger>(Channel.CONFLATED)
    private val isScreenInteractiveFlow = MutableStateFlow(true)
    private var screenReceiverRegistered = false

    private var watchdogJob: Job? = null
    private var networkObserverJob: Job? = null
    private var networkDebounceJob: Job? = null
    private var settingsObserverJob: Job? = null
    private var foregroundPollJob: Job? = null
    private var periodicScanJob: Job? = null
    private var cloudSyncJob: Job? = null
    private var lastSyncedAccount: String = ""
    private var lastCloudSyncStatusText: String = ""

    private var lastPolicyState: VpnPolicyState? = null
    private var lastNetworkSignature: String = ""
    private var lastTransport: TransportType = TransportType.NONE
    private var cachedCorporateProbe: Boolean? = null
    private var corporateProbeRetryCount: Int = 0
    private var cachedPublicIp: String = ""
    private var lastNotificationText: String = ""
    private var cachedDeviceOwnerStatus: DeviceOwnerStatus? = null
    private var cachedResolvedAccount: String = ""
    private var lastSlowMetadataRefreshMs: Long = 0L
    private var lastEffectiveKillSwitch: Boolean? = null
    @Volatile
    private var deviceOwnerStatusDirty: Boolean = true

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    isScreenInteractiveFlow.value = true
                    wakeWatchdog(WatchdogTrigger.SCREEN_ON)
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractiveFlow.value = false
                }
            }
        }
    }

    private fun wakeWatchdog(trigger: WatchdogTrigger) {
        watchdogEvents.trySend(trigger)
    }

    override fun onCreate() {
        super.onCreate()
        isRunningInProcess = true
        app = applicationContext as CaptiveGuardApp
        usagePoller = UsageStatsForegroundPoller(this)
        installMonitor = PackageInstallMonitor(this, app.appGuardCoordinator, lifecycleScope)

        val powerManager = getSystemService(PowerManager::class.java)
        isScreenInteractiveFlow.value = runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)
        registerScreenReceiver()

        val unexpectedDeath = app.serviceHeartbeatStore.recordServiceStart(
            pid = android.os.Process.myPid(),
            reason = "onCreate"
        )
        if (unexpectedDeath) {
            app.eventLogStore.add(
                EventCategory.APP_GUARD,
                "Monitor service recovered after unexpected previous process termination (count=${app.serviceHeartbeatStore.heartbeat.value.unexpectedRestartCount})"
            )
        }
        app.runtimeStatusHolder.update { current ->
            val hb = app.serviceHeartbeatStore.heartbeat.value
            current.copy(
                monitorServiceRunning = true,
                serviceHeartbeat = hb,
                lastScanEpochMs = maxOf(current.lastScanEpochMs, hb.lastScanEpochMs)
            )
        }
        if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
            AppGuardWorkScheduler.ensurePeriodicScheduled(this)
        }

        val initialNotifText = getString(R.string.notif_initializing)
        lastNotificationText = initialNotifText
        startAsForeground(buildStatusNotification(initialNotifText))
        app.networkProbe.start()
        if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
            installMonitor.start()
        }

        startNetworkChangeObserver()
        startSettingsObserver()
        startWatchdogLoop()
        if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
            startForegroundPollLoop()
            startPeriodicScanLoop()
        }
        startCloudSyncLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action
        if (intent == null) {
            app.serviceHeartbeatStore.recordStartReason("START_STICKY_RESTART")
            app.eventLogStore.add(EventCategory.APP_GUARD, "Monitor service restarted by system (START_STICKY)")
        } else if (action == ACTION_BOOT_START ||
            action == ACTION_WORK_WAKEUP ||
            action == ACTION_TASK_REMOVED_RESTART
        ) {
            app.serviceHeartbeatStore.recordStartReason(action)
        }
        when (action) {
            ACTION_START, ACTION_BOOT_START, ACTION_WORK_WAKEUP -> {
                wakeWatchdog(WatchdogTrigger.MANUAL_ACTION)
            }
            ACTION_MANUAL_CONNECT -> handleManualConnect()
            ACTION_MANUAL_DISCONNECT -> handleManualDisconnect()
            ACTION_SCAN_APPS_NOW -> {
                if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        app.appGuardCoordinator.scanAllInstalledApps(forceRefresh = true)
                    }
                }
            }
            ACTION_CHECK_PACKAGE -> {
                if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
                    val pkg = intent?.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
                    if (pkg.isNotBlank()) {
                        lifecycleScope.launch(Dispatchers.IO) {
                            app.appGuardCoordinator.onPackageAddedOrFinished(pkg)
                        }
                    }
                }
            }
            ACTION_REAPPLY_POLICIES -> {
                val settings = app.settingsRepository.settings.value
                app.deviceOwnerController.applyBaselinePolicies(
                    settings,
                    hasSyncedAccount = app.settingsRepository.hasSyncedCloudConfig()
                )
                deviceOwnerStatusDirty = true
                app.eventLogStore.add(EventCategory.DEVICE_OWNER, "Policies reapplied manually")
                wakeWatchdog(WatchdogTrigger.MANUAL_ACTION)
            }
            ACTION_SYNC_CLOUD_CONFIG -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    syncCloudConfigNow(forceConditional = false)
                }
            }
            ACTION_SELF_DEPROVISION -> {
                lifecycleScope.launch(Dispatchers.IO) {
                    handleSelfDeprovision()
                }
            }
        }
        return START_STICKY
    }

    private suspend fun handleSelfDeprovision() {
        val settings = app.settingsRepository.settings.value
        val allowed = DeviceOwnerController.canSelfDeprovision(
            allowSelfDeprovision = settings.allowSelfDeprovision,
            hasSyncedCloudConfig = app.settingsRepository.hasSyncedCloudConfig(),
            isDeviceOwner = app.deviceOwnerController.isDeviceOwner()
        )
        if (!allowed) {
            app.eventLogStore.add(
                EventCategory.DEVICE_OWNER,
                "Self-deprovisioning rejected: not explicitly enabled in synced user profile JSON"
            )
            return
        }

        app.eventLogStore.add(EventCategory.DEVICE_OWNER, "Starting Device Owner self-deprovisioning...")
        app.wireGuardTunnelController.bringDown()
        val result = app.deviceOwnerController.selfDeprovision()
        if (result.success) {
            app.eventLogStore.add(EventCategory.DEVICE_OWNER, "Device Owner removed successfully")
        } else {
            val detail = result.errorMessage?.let { " ($it)" } ?: ""
            app.eventLogStore.add(
                EventCategory.DEVICE_OWNER,
                "Device Owner removal failed; stillDeviceOwner=${result.stillDeviceOwner}$detail"
            )
        }
        val doStatus = app.deviceOwnerController.getStatusSummary()
        cachedDeviceOwnerStatus = doStatus
        deviceOwnerStatusDirty = true
        lastSlowMetadataRefreshMs = SystemClock.elapsedRealtime()
        app.runtimeStatusHolder.update { current ->
            current.copy(
                deviceOwnerStatus = doStatus,
                killSwitchActive = false,
                vpnTunnelUp = false,
                canSelfDeprovision = DeviceOwnerController.canSelfDeprovision(
                    allowSelfDeprovision = app.settingsRepository.settings.value.allowSelfDeprovision,
                    hasSyncedCloudConfig = app.settingsRepository.hasSyncedCloudConfig(),
                    isDeviceOwner = doStatus.isDeviceOwner
                ),
                isPolicyReadOnly = app.settingsRepository.isPolicyReadOnly(doStatus.isDeviceOwner)
            )
        }
        wakeWatchdog(WatchdogTrigger.MANUAL_ACTION)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        app.eventLogStore.add(EventCategory.APP_GUARD, "App removed from Recents; keeping monitor service alive")
        runCatching { start(applicationContext, ACTION_TASK_REMOVED_RESTART) }
        if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
            AppGuardWorkScheduler.enqueueExpeditedCheck(applicationContext, "task_removed")
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunningInProcess = false
        app.serviceHeartbeatStore.recordServiceDestroy()
        app.runtimeStatusHolder.update { current ->
            current.copy(
                monitorServiceRunning = false,
                serviceHeartbeat = app.serviceHeartbeatStore.heartbeat.value
            )
        }
        watchdogJob?.cancel()
        networkObserverJob?.cancel()
        networkDebounceJob?.cancel()
        settingsObserverJob?.cancel()
        foregroundPollJob?.cancel()
        periodicScanJob?.cancel()
        cloudSyncJob?.cancel()
        unregisterScreenReceiver()
        installMonitor.stop()
        app.networkProbe.stop()
        super.onDestroy()
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenReceiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        runCatching { unregisterReceiver(screenReceiver) }
        screenReceiverRegistered = false
    }

    private fun startNetworkChangeObserver() {
        networkObserverJob?.cancel()
        networkObserverJob = lifecycleScope.launch(Dispatchers.Default) {
            app.networkProbe.networkChanges.collect {
                networkDebounceJob?.cancel()
                networkDebounceJob = launch {
                    delay(NETWORK_EVENT_DEBOUNCE_MS)
                    wakeWatchdog(WatchdogTrigger.NETWORK_CHANGED)
                }
            }
        }
    }

    private fun startSettingsObserver() {
        settingsObserverJob?.cancel()
        settingsObserverJob = lifecycleScope.launch(Dispatchers.Default) {
            app.settingsRepository.settings
                .drop(1)
                .collect {
                    deviceOwnerStatusDirty = true
                    wakeWatchdog(WatchdogTrigger.CONFIG_UPDATED)
                }
        }
    }

    private fun handleManualConnect() {
        val nowSeconds = SystemClock.elapsedRealtime() / 1000L
        synchronized(policyEngine) {
            policyEngine.requestManualStart(nowSeconds)
        }
        app.eventLogStore.add(EventCategory.VPN, "Manual WireGuard start requested")
        val raw = app.settingsRepository.settings.value.wireGuardConfigRaw
        if (raw.isBlank()) {
            app.eventLogStore.add(EventCategory.VPN, "Cannot connect: WireGuard config is empty")
        }
        wakeWatchdog(WatchdogTrigger.MANUAL_ACTION)
    }

    private fun handleManualDisconnect() {
        val settings = app.settingsRepository.settings.value
        val allowed = synchronized(policyEngine) {
            policyEngine.requestManualStop(settings.allowManualStop)
        }
        if (!allowed) {
            app.eventLogStore.add(
                EventCategory.VPN,
                "Manual stop blocked by security policy (ALLOW_MANUAL_STOP=0)"
            )
            return
        }
        app.eventLogStore.add(EventCategory.VPN, "WireGuard stopped manually (ALLOW_MANUAL_STOP=1)")
        deviceOwnerStatusDirty = true
        wakeWatchdog(WatchdogTrigger.MANUAL_ACTION)
    }

    private fun startWatchdogLoop() {
        watchdogJob?.cancel()
        watchdogJob = lifecycleScope.launch(Dispatchers.IO) {
            var trigger = WatchdogTrigger.INITIAL
            while (isActive) {
                val nextDeadlineMs = runCatching { executeWatchdogTick(trigger) }.getOrElse { err ->
                    app.eventLogStore.add(EventCategory.VPN, "Watchdog error: ${err.message}")
                    WatchdogDeadlineCalculator.FAILING_RECOVERY_DELAY_MS
                }
                trigger = withTimeoutOrNull(nextDeadlineMs) {
                    watchdogEvents.receive()
                } ?: WatchdogTrigger.TIMEOUT
            }
        }
    }

    private suspend fun executeWatchdogTick(trigger: WatchdogTrigger): Long {
        val settings = app.settingsRepository.settings.value
        val networkState = app.networkProbe.getState()
        val snapshot = networkState.snapshot
        val physicalNetwork = networkState.physicalNetwork
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val nowSeconds = nowElapsedMs / 1000L
        val nowEpochMs = System.currentTimeMillis()

        if (snapshot.signature != lastNetworkSignature) {
            val previousTransport = lastTransport
            lastNetworkSignature = snapshot.signature
            lastTransport = snapshot.transport
            cachedCorporateProbe = null
            corporateProbeRetryCount = 0
            cachedPublicIp = ""
            if (snapshot.hasNetwork) {
                val desc = if (snapshot.ssid.isNotEmpty()) snapshot.ssid else snapshot.transport.name
                app.eventLogStore.add(
                    EventCategory.NETWORK,
                    "Network changed ($previousTransport -> ${snapshot.transport}): $desc (gw=${snapshot.defaultGatewayIpv4.ifEmpty { "-" }}, isValidated=${snapshot.isValidated}, captive=${snapshot.hasCaptivePortal})"
                )
            } else {
                app.eventLogStore.add(EventCategory.NETWORK, "No active physical network")
            }
        }

        // Probe corporate network (`VPN_HOST`) only on validated networks when unresolved
        // (capped fast retries avoid permanent polling when external IP endpoints are blocked).
        val shouldAttemptCorporateProbe = snapshot.hasNetwork &&
            snapshot.isValidated &&
            cachedCorporateProbe == null &&
            (corporateProbeRetryCount <= MAX_CORPORATE_FAST_RETRIES ||
                trigger != WatchdogTrigger.TIMEOUT ||
                (nowElapsedMs - lastSlowMetadataRefreshMs) >= SLOW_METADATA_REFRESH_MS)
        if (shouldAttemptCorporateProbe) {
            val probe = app.networkProbe.checkCorporateNetwork(
                vpnHost = settings.vpnHost,
                snapshot = snapshot,
                physicalNetwork = physicalNetwork
            )
            if (probe.publicIp != null) {
                cachedPublicIp = probe.publicIp
            }
            if (probe.probeReady) {
                cachedCorporateProbe = probe.isCorporate
                corporateProbeRetryCount = 0
                if (probe.isCorporate) {
                    app.eventLogStore.add(
                        EventCategory.NETWORK,
                        "Corporate network detected (VPN_HOST=${settings.vpnHost}, isValidated=${snapshot.isValidated}); keeping WireGuard disabled"
                    )
                }
            } else {
                corporateProbeRetryCount += 1
            }
        }

        var tunnelHealth = app.wireGuardTunnelController.getTunnelHealth()
        val wgUp = tunnelHealth.isUp
        val wgHealthy = WireGuardHealthEvaluator.isHandshakeHealthy(
            isTunnelUp = wgUp,
            lastHandshakeEpochMs = tunnelHealth.lastHandshakeEpochMs,
            nowEpochMs = nowEpochMs
        )

        val decision = synchronized(policyEngine) {
            policyEngine.evaluateTick(
                network = PolicyNetworkInput(
                    hasNetwork = snapshot.hasNetwork,
                    signature = snapshot.signature,
                    ssid = snapshot.ssid,
                    hasCaptivePortal = snapshot.hasCaptivePortal,
                    isValidated = snapshot.isValidated,
                    transport = snapshot.transport
                ),
                nowSeconds = nowSeconds,
                allowManualStop = settings.allowManualStop,
                captiveTimeoutSeconds = settings.clampedCaptiveTimeoutSeconds,
                trustedSsids = settings.trustedSsids,
                wgHealthy = wgHealthy,
                corporateProbeResult = cachedCorporateProbe
            )
        }

        // Apply tunnel actions (always resolve DDNS endpoint host over physical network
        // so ISP dynamic IP changes recover cleanly even while Lockdown blocks tunnel DNS).
        val hasConfig = settings.wireGuardConfigRaw.isNotBlank()
        val vpnPrepared = hasConfig && isVpnPrepared()
        var tunnelActionTaken = false
        if (decision.shouldTunnelBeUp) {
            if (vpnPrepared) {
                if (decision.networkChanged && wgUp) {
                    app.eventLogStore.add(
                        EventCategory.VPN,
                        "Transport/network changed while tunnel UP; refreshing WireGuard endpoint"
                    )
                    val resolvedIp = resolveEndpointIpOverPhysical(settings.wireGuardConfigRaw, physicalNetwork)
                    app.wireGuardTunnelController.refreshEndpoint(settings.wireGuardConfigRaw, resolvedIp).onFailure { err ->
                        app.eventLogStore.add(EventCategory.VPN, "Endpoint refresh failed: ${err.message}")
                    }
                    tunnelActionTaken = true
                } else if (decision.shouldRefreshEndpoint) {
                    val resolvedIp = resolveEndpointIpOverPhysical(settings.wireGuardConfigRaw, physicalNetwork)
                    app.eventLogStore.add(EventCategory.VPN, "Refreshing WireGuard peer endpoint${if (resolvedIp != null) " ($resolvedIp)" else ""}")
                    app.wireGuardTunnelController.refreshEndpoint(settings.wireGuardConfigRaw, resolvedIp)
                    tunnelActionTaken = true
                } else if (!wgUp) {
                    val resolvedIp = resolveEndpointIpOverPhysical(settings.wireGuardConfigRaw, physicalNetwork)
                    app.wireGuardTunnelController.bringUp(settings.wireGuardConfigRaw, resolvedIp).onFailure { err ->
                        app.eventLogStore.add(EventCategory.VPN, "WireGuard bringUp failed: ${err.message}")
                    }
                    tunnelActionTaken = true
                }
            }
        } else {
            if (wgUp) {
                app.wireGuardTunnelController.bringDown()
                tunnelActionTaken = true
            }
        }

        if (tunnelActionTaken) {
            tunnelHealth = app.wireGuardTunnelController.getTunnelHealth()
        }

        // Synchronize Device Owner Always-On VPN lockdown state (never lock down before WireGuard config exists).
        val effectiveKillSwitch = ProvisioningPolicyResolver.shouldEnforceKillSwitch(
            hasWireGuardConfig = hasConfig,
            policyWantsKillSwitch = decision.shouldKillSwitchBeActive
        )
        val killSwitchChanged = lastEffectiveKillSwitch != effectiveKillSwitch
        lastEffectiveKillSwitch = effectiveKillSwitch
        app.deviceOwnerController.syncAlwaysOnVpn(lockdownEnabled = effectiveKillSwitch)

        // Log state transitions
        if (decision.state != lastPolicyState) {
            lastPolicyState = decision.state
            app.eventLogStore.add(EventCategory.VPN, "State -> ${decision.state.name}: ${decision.reason}")
        }

        val shouldRefreshMetadata = cachedDeviceOwnerStatus == null ||
            deviceOwnerStatusDirty ||
            killSwitchChanged ||
            trigger == WatchdogTrigger.MANUAL_ACTION ||
            trigger == WatchdogTrigger.CONFIG_UPDATED ||
            (nowElapsedMs - lastSlowMetadataRefreshMs) >= SLOW_METADATA_REFRESH_MS

        if (shouldRefreshMetadata) {
            cachedDeviceOwnerStatus = app.deviceOwnerController.getStatusSummary()
            cachedResolvedAccount = app.googleAccountResolver.resolveAccountEmail()
            lastSlowMetadataRefreshMs = nowElapsedMs
            deviceOwnerStatusDirty = false
        }

        val doStatus = cachedDeviceOwnerStatus ?: app.deviceOwnerController.getStatusSummary()
        val resolvedAccount = cachedResolvedAccount
        val summary = app.wireGuardTunnelController.getTunnelSummary(settings.wireGuardConfigRaw, tunnelHealth)

        app.serviceHeartbeatStore.recordHeartbeat(nowEpochMs)
        val latestHeartbeat = app.serviceHeartbeatStore.heartbeat.value
        app.runtimeStatusHolder.update { current ->
            current.copy(
                policyState = decision.state,
                vpnConnected = decision.state == VpnPolicyState.CONNECTED,
                vpnTunnelUp = summary.isUp,
                killSwitchActive = effectiveKillSwitch,
                captiveElapsedSeconds = decision.captiveElapsedSeconds,
                captiveTimeoutSeconds = settings.clampedCaptiveTimeoutSeconds,
                isOnCorporateNetwork = decision.isCorporateNetwork,
                isTrustedSsid = decision.isTrustedSsid,
                networkSnapshot = snapshot,
                publicIpv4 = cachedPublicIp,
                wgAddress = summary.address,
                wgDns = summary.dns,
                lastHandshakeEpochMs = summary.lastHandshakeEpochMs,
                deviceOwnerStatus = doStatus,
                manualStopLocked = !settings.allowManualStop,
                statusReason = decision.reason,
                cloudConfigured = app.cloudConfigSyncClient.isConfigured(),
                detectedGoogleAccount = resolvedAccount,
                lastCloudSyncEpochMs = app.settingsRepository.getLastCloudSyncEpochMs(),
                lastCloudSyncStatus = lastCloudSyncStatusText,
                isPolicyReadOnly = app.settingsRepository.isPolicyReadOnly(doStatus.isDeviceOwner),
                monitorServiceRunning = true,
                serviceHeartbeat = latestHeartbeat,
                lastScanEpochMs = maxOf(current.lastScanEpochMs, latestHeartbeat.lastScanEpochMs),
                canSelfDeprovision = DeviceOwnerController.canSelfDeprovision(
                    allowSelfDeprovision = settings.allowSelfDeprovision,
                    hasSyncedCloudConfig = app.settingsRepository.hasSyncedCloudConfig(),
                    isDeviceOwner = doStatus.isDeviceOwner
                )
            )
        }

        val nextNotifText = formatNotificationText(
            decision.state,
            snapshot.ssid,
            decision.captiveElapsedSeconds,
            settings.clampedCaptiveTimeoutSeconds
        )
        if (nextNotifText != lastNotificationText) {
            lastNotificationText = nextNotifText
            updateNotification(buildStatusNotification(nextNotifText))
        }

        val corporateRecheckFastRetry = decision.needCorporateRecheck &&
            corporateProbeRetryCount <= MAX_CORPORATE_FAST_RETRIES
        return WatchdogDeadlineCalculator.computeNextDelayMs(
            decision = decision,
            hasWireGuardConfig = vpnPrepared,
            tunnelActionTaken = tunnelActionTaken,
            corporateRecheckFastRetry = corporateRecheckFastRetry
        )
    }

    private fun startForegroundPollLoop() {
        foregroundPollJob?.cancel()
        foregroundPollJob = lifecycleScope.launch(Dispatchers.IO) {
            combine(
                app.settingsRepository.settings.map { it.adultAppGuardEnabled }.distinctUntilChanged(),
                isScreenInteractiveFlow,
                CaptiveGuardAccessibilityService.isServiceActive
            ) { guardEnabled, screenInteractive, accessibilityActive ->
                PermissionProfilePolicy.shouldRunAppGuardMonitors(
                    isDeviceOwnerFlavor = BuildConfig.IS_DEVICE_OWNER_FLAVOR,
                    adultAppGuardEnabled = guardEnabled
                ) && ForegroundPollPolicy.shouldRunUsageStatsFallback(
                    adultAppGuardEnabled = guardEnabled,
                    isScreenInteractive = screenInteractive,
                    isAccessibilityActive = accessibilityActive
                )
            }
                .distinctUntilChanged()
                .collectLatest { shouldPoll ->
                    if (!shouldPoll) return@collectLatest
                    while (isActive) {
                        val pkg = usagePoller.pollLatestForegroundPackage()
                        if (!pkg.isNullOrBlank()) {
                            app.appGuardCoordinator.onForegroundPackageDetected(pkg)
                        }
                        delay(ForegroundPollPolicy.FALLBACK_POLL_INTERVAL_MS)
                    }
                }
        }
    }

    private fun startPeriodicScanLoop() {
        periodicScanJob?.cancel()
        periodicScanJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(4_000L)
            while (isActive) {
                if (PermissionProfilePolicy.shouldRunAppGuardMonitors(
                        isDeviceOwnerFlavor = BuildConfig.IS_DEVICE_OWNER_FLAVOR,
                        adultAppGuardEnabled = app.settingsRepository.settings.value.adultAppGuardEnabled
                    )
                ) {
                    app.appGuardCoordinator.scanAllInstalledApps(forceRefresh = false)
                }
                delay(SCAN_INTERVAL_MS)
            }
        }
    }

    private fun startCloudSyncLoop() {
        cloudSyncJob?.cancel()
        cloudSyncJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(2_000L)
            while (isActive) {
                if (app.cloudConfigSyncClient.isConfigured()) {
                    val account = app.googleAccountResolver.resolveAccountEmail()
                    val accountChanged = account.isNotEmpty() && account != lastSyncedAccount
                    syncCloudConfigNow(forceConditional = !accountChanged)
                }
                val delayMs = ProvisioningPolicyResolver.resolveCloudSyncDelayMs(
                    hasSyncedCloudConfig = app.settingsRepository.hasSyncedCloudConfig(),
                    configuredIntervalSeconds = app.settingsRepository.settings.value.clampedSyncIntervalSeconds
                )
                delay(delayMs)
            }
        }
    }

    private suspend fun syncCloudConfigNow(forceConditional: Boolean) {
        if (!app.cloudConfigSyncClient.isConfigured()) {
            lastCloudSyncStatusText = "Not configured"
            return
        }
        val candidates = app.googleAccountResolver.resolveCandidateEmails()
        if (candidates.isEmpty()) {
            lastCloudSyncStatusText = "Google account not identified"
            app.runtimeStatusHolder.update { it.copy(lastCloudSyncStatus = lastCloudSyncStatusText, isSyncingCloud = false) }
            return
        }

        app.runtimeStatusHolder.update { it.copy(isSyncingCloud = true, detectedGoogleAccount = candidates.first()) }
        val previousWg = app.settingsRepository.settings.value.wireGuardConfigRaw
        val physicalNetwork = app.networkProbe.getCurrentPhysicalNetwork()
        val tunnelUp = app.wireGuardTunnelController.isTunnelUp()

        for (account in candidates) {
            val etag = if (forceConditional && account == lastSyncedAccount) {
                app.settingsRepository.getLastCloudEtag()
            } else {
                null
            }
            when (val result = app.cloudConfigSyncClient.fetch(account, physicalNetwork, etag, preferVpnTunnel = tunnelUp)) {
                is CloudSyncResult.Updated -> {
                    val updated = app.settingsRepository.updateSettings { current ->
                        result.payload.applyTo(current)
                    }
                    val nowMs = System.currentTimeMillis()
                    app.settingsRepository.setSelectedGoogleAccount(account)
                    app.settingsRepository.setLastCloudEtag(result.etag)
                    app.settingsRepository.setLastCloudSyncEpochMs(nowMs)
                    lastSyncedAccount = account
                    lastCloudSyncStatusText = "Synced ($account)"
                    app.eventLogStore.add(EventCategory.CLOUD, "Synced policy JSON for $account")

                    if (app.deviceOwnerController.isDeviceOwner()) {
                        app.deviceOwnerController.applyBaselinePolicies(updated, hasSyncedAccount = true)
                    }
                    if (updated.wireGuardConfigRaw != previousWg &&
                        updated.wireGuardConfigRaw.isNotBlank() &&
                        app.wireGuardTunnelController.isTunnelUp()
                    ) {
                        val resolvedIp = resolveEndpointIpOverPhysical(updated.wireGuardConfigRaw, physicalNetwork)
                        app.eventLogStore.add(EventCategory.VPN, "Cloud WireGuard config changed; refreshing tunnel")
                        app.wireGuardTunnelController.refreshEndpoint(updated.wireGuardConfigRaw, resolvedIp)
                    }
                    app.runtimeStatusHolder.update {
                        val isOwner = app.deviceOwnerController.isDeviceOwner()
                        it.copy(
                            isSyncingCloud = false,
                            lastCloudSyncEpochMs = nowMs,
                            lastCloudSyncStatus = lastCloudSyncStatusText,
                            detectedGoogleAccount = account,
                            isPolicyReadOnly = app.settingsRepository.isPolicyReadOnly(isOwner),
                            canSelfDeprovision = DeviceOwnerController.canSelfDeprovision(
                                allowSelfDeprovision = updated.allowSelfDeprovision,
                                hasSyncedCloudConfig = true,
                                isDeviceOwner = isOwner
                            )
                        )
                    }
                    return
                }
                CloudSyncResult.NotModified -> {
                    val nowMs = System.currentTimeMillis()
                    app.settingsRepository.setSelectedGoogleAccount(account)
                    app.settingsRepository.setLastCloudSyncEpochMs(nowMs)
                    lastSyncedAccount = account
                    lastCloudSyncStatusText = "Up to date ($account)"
                    app.runtimeStatusHolder.update {
                        it.copy(
                            isSyncingCloud = false,
                            lastCloudSyncEpochMs = nowMs,
                            lastCloudSyncStatus = lastCloudSyncStatusText,
                            detectedGoogleAccount = account
                        )
                    }
                    return
                }
                is CloudSyncResult.NotFound -> {
                    app.eventLogStore.add(EventCategory.CLOUD, "No profile on OpenWrt for $account (404)")
                    continue
                }
                CloudSyncResult.NoAccount -> {
                    lastCloudSyncStatusText = "Google account not identified"
                    app.runtimeStatusHolder.update { it.copy(isSyncingCloud = false, lastCloudSyncStatus = lastCloudSyncStatusText) }
                    return
                }
                CloudSyncResult.NotConfigured -> {
                    lastCloudSyncStatusText = "Not configured"
                    app.runtimeStatusHolder.update { it.copy(isSyncingCloud = false, lastCloudSyncStatus = lastCloudSyncStatusText) }
                    return
                }
                is CloudSyncResult.Failure -> {
                    lastCloudSyncStatusText = "Sync failed: ${result.reason}"
                    app.eventLogStore.add(EventCategory.CLOUD, "Sync failed for $account: ${result.reason}")
                    app.runtimeStatusHolder.update { it.copy(isSyncingCloud = false, lastCloudSyncStatus = lastCloudSyncStatusText) }
                    return
                }
            }
        }

        lastCloudSyncStatusText = "No profile found (${candidates.joinToString(", ")})"
        app.runtimeStatusHolder.update {
            it.copy(isSyncingCloud = false, lastCloudSyncStatus = lastCloudSyncStatusText)
        }
    }

    private var lastResolvedEndpointIp: String = ""

    private fun resolveEndpointIpOverPhysical(
        configRaw: String,
        physicalNetwork: android.net.Network?
    ): String? {
        val host = WireGuardTunnelController.extractEndpointHost(configRaw) ?: return null
        val ip = app.networkProbe.resolveIpv4(host, physicalNetwork)
        if (!ip.isNullOrBlank() && ip != lastResolvedEndpointIp) {
            lastResolvedEndpointIp = ip
            app.eventLogStore.add(
                EventCategory.VPN,
                "Resolved DDNS endpoint $host -> $ip over physical network"
            )
        }
        return ip
    }

    private fun isVpnPrepared(): Boolean {
        return app.deviceOwnerController.isDeviceOwner() || VpnService.prepare(this) == null
    }

    private fun formatNotificationText(
        state: VpnPolicyState,
        ssid: String,
        elapsed: Int,
        timeout: Int
    ): String {
        val netSuffix = if (ssid.isNotEmpty()) " ($ssid)" else ""
        return when (state) {
            VpnPolicyState.NO_NETWORK -> getString(R.string.notif_state_no_network)
            VpnPolicyState.ON_CORPORATE_NETWORK -> getString(R.string.notif_state_corporate) + netSuffix
            VpnPolicyState.CAPTIVE_GRACE -> getString(R.string.notif_state_captive_grace, elapsed, timeout) + netSuffix
            VpnPolicyState.CONNECTED -> getString(R.string.notif_state_connected) + netSuffix
            VpnPolicyState.TRUSTED_FALLBACK -> getString(R.string.notif_state_trusted_fallback) + netSuffix
            VpnPolicyState.MANUAL_STOP -> getString(R.string.notif_state_manual_stop) + netSuffix
            VpnPolicyState.KILLSWITCH_ENFORCED -> getString(R.string.notif_state_killswitch) + netSuffix
        }
    }

    private fun buildStatusNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CaptiveGuardApp.CHANNEL_VPN_STATUS)
            .setSmallIcon(R.drawable.ic_shield_vpn)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(notification: Notification) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val SCAN_INTERVAL_MS = 15L * 60L * 1000L
        private const val NETWORK_EVENT_DEBOUNCE_MS = 200L
        private const val SLOW_METADATA_REFRESH_MS = 60_000L
        private const val MAX_CORPORATE_FAST_RETRIES = 2

        @Volatile
        var isRunningInProcess: Boolean = false

        const val ACTION_START = "com.captiveguard.vpn.action.START"
        const val ACTION_BOOT_START = "com.captiveguard.vpn.action.BOOT_START"
        const val ACTION_WORK_WAKEUP = "com.captiveguard.vpn.action.WORK_WAKEUP"
        const val ACTION_TASK_REMOVED_RESTART = "com.captiveguard.vpn.action.TASK_REMOVED_RESTART"
        const val ACTION_CHECK_PACKAGE = "com.captiveguard.vpn.action.CHECK_PACKAGE"
        const val EXTRA_PACKAGE_NAME = "com.captiveguard.vpn.extra.PACKAGE_NAME"
        const val ACTION_MANUAL_CONNECT = "com.captiveguard.vpn.action.MANUAL_CONNECT"
        const val ACTION_MANUAL_DISCONNECT = "com.captiveguard.vpn.action.MANUAL_DISCONNECT"
        const val ACTION_SCAN_APPS_NOW = "com.captiveguard.vpn.action.SCAN_APPS_NOW"
        const val ACTION_REAPPLY_POLICIES = "com.captiveguard.vpn.action.REAPPLY_POLICIES"
        const val ACTION_SYNC_CLOUD_CONFIG = "com.captiveguard.vpn.action.SYNC_CLOUD_CONFIG"
        const val ACTION_SELF_DEPROVISION = "com.captiveguard.vpn.action.SELF_DEPROVISION"

        fun start(context: Context, action: String = ACTION_START) {
            val intent = Intent(context, CaptiveGuardMonitorService::class.java).apply {
                this.action = action
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startCheckPackage(context: Context, packageName: String) {
            val intent = Intent(context, CaptiveGuardMonitorService::class.java).apply {
                this.action = ACTION_CHECK_PACKAGE
                putExtra(EXTRA_PACKAGE_NAME, packageName)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
