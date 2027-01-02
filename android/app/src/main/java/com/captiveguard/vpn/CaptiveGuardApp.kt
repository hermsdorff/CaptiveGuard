package com.captiveguard.vpn

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.captiveguard.vpn.admin.DeviceOwnerController
import com.captiveguard.vpn.appguard.AppEnforcementManager
import com.captiveguard.vpn.appguard.AppGuardCoordinator
import com.captiveguard.vpn.appguard.PlayStoreRatingChecker
import com.captiveguard.vpn.cloud.CloudConfigSyncClient
import com.captiveguard.vpn.cloud.GoogleAccountResolver
import com.captiveguard.vpn.data.EventCategory
import com.captiveguard.vpn.data.EventLogStore
import com.captiveguard.vpn.data.RatingCacheRepository
import com.captiveguard.vpn.data.RuntimeStatusHolder
import com.captiveguard.vpn.data.ServiceHeartbeatStore
import com.captiveguard.vpn.data.SettingsRepository
import com.captiveguard.vpn.service.AppGuardWorkScheduler
import com.captiveguard.vpn.service.CaptiveGuardMonitorService
import com.captiveguard.vpn.vpn.NetworkProbe
import com.captiveguard.vpn.vpn.WireGuardTunnelController
import com.wireguard.android.backend.GoBackend

class CaptiveGuardApp : Application() {

    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var ratingCacheRepository: RatingCacheRepository
        private set
    lateinit var eventLogStore: EventLogStore
        private set
    lateinit var runtimeStatusHolder: RuntimeStatusHolder
        private set
    lateinit var serviceHeartbeatStore: ServiceHeartbeatStore
        private set
    lateinit var deviceOwnerController: DeviceOwnerController
        private set
    lateinit var wireGuardTunnelController: WireGuardTunnelController
        private set
    lateinit var networkProbe: NetworkProbe
        private set
    lateinit var playStoreRatingChecker: PlayStoreRatingChecker
        private set
    lateinit var appEnforcementManager: AppEnforcementManager
        private set
    lateinit var appGuardCoordinator: AppGuardCoordinator
        private set
    lateinit var googleAccountResolver: GoogleAccountResolver
        private set
    lateinit var cloudConfigSyncClient: CloudConfigSyncClient
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        settingsRepository = SettingsRepository(this)
        ratingCacheRepository = RatingCacheRepository(this)
        eventLogStore = EventLogStore()
        runtimeStatusHolder = RuntimeStatusHolder()
        serviceHeartbeatStore = ServiceHeartbeatStore(this)
        val initialHeartbeat = serviceHeartbeatStore.heartbeat.value
        deviceOwnerController = DeviceOwnerController(this)
        runtimeStatusHolder.update { current ->
            current.copy(
                lastScanEpochMs = initialHeartbeat.lastScanEpochMs,
                serviceHeartbeat = initialHeartbeat,
                canSelfDeprovision = DeviceOwnerController.canSelfDeprovision(
                    allowSelfDeprovision = settingsRepository.settings.value.allowSelfDeprovision,
                    hasSyncedCloudConfig = settingsRepository.hasSyncedCloudConfig(),
                    isDeviceOwner = deviceOwnerController.isDeviceOwner()
                )
            )
        }
        wireGuardTunnelController = WireGuardTunnelController(this)
        networkProbe = NetworkProbe(this)
        googleAccountResolver = GoogleAccountResolver(this, settingsRepository)
        cloudConfigSyncClient = CloudConfigSyncClient(settingsRepository)
        playStoreRatingChecker = PlayStoreRatingChecker()
        appEnforcementManager = AppEnforcementManager(
            context = this,
            deviceOwnerController = deviceOwnerController,
            settingsRepository = settingsRepository,
            ratingCache = ratingCacheRepository,
            eventLogStore = eventLogStore
        )
        appGuardCoordinator = AppGuardCoordinator(
            lookup = playStoreRatingChecker,
            enforcer = appEnforcementManager,
            cache = ratingCacheRepository,
            eventLogStore = eventLogStore,
            settingsProvider = { settingsRepository.settings.value },
            onScanStateChanged = { scanning, lastScanMs ->
                if (lastScanMs > 0L) {
                    serviceHeartbeatStore.recordScanCompleted(lastScanMs)
                }
                val latestHeartbeat = serviceHeartbeatStore.heartbeat.value
                runtimeStatusHolder.update { current ->
                    current.copy(
                        isScanningApps = scanning,
                        lastScanEpochMs = if (lastScanMs > 0L) lastScanMs else maxOf(current.lastScanEpochMs, latestHeartbeat.lastScanEpochMs),
                        serviceHeartbeat = latestHeartbeat
                    )
                }
            }
        )

        if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
            AppGuardWorkScheduler.ensurePeriodicScheduled(this)
        }

        // Hook Android Always-On VPN callback so OS restarts trigger our watchdog service.
        GoBackend.setAlwaysOnCallback {
            eventLogStore.add(EventCategory.VPN, "Android Always-On VPN callback triggered")
            runCatching { CaptiveGuardMonitorService.start(this) }
        }

        // Apply baseline Device Owner restrictions right away if already provisioned.
        if (BuildConfig.IS_DEVICE_OWNER_FLAVOR && deviceOwnerController.isDeviceOwner()) {
            runCatching {
                deviceOwnerController.applyBaselinePolicies(
                    settingsRepository.settings.value,
                    hasSyncedAccount = settingsRepository.hasSyncedCloudConfig()
                )
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return

        val vpnChannel = NotificationChannel(
            CHANNEL_VPN_STATUS,
            getString(R.string.channel_vpn_status_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_vpn_status_desc)
            setShowBadge(false)
        }

        val alertsChannel = NotificationChannel(
            CHANNEL_SECURITY_ALERTS,
            getString(R.string.channel_security_alerts_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.channel_security_alerts_desc)
        }

        nm.createNotificationChannel(vpnChannel)
        nm.createNotificationChannel(alertsChannel)
    }

    companion object {
        const val CHANNEL_VPN_STATUS = "captiveguard_vpn_status"
        const val CHANNEL_SECURITY_ALERTS = "captiveguard_security_alerts"
    }
}
