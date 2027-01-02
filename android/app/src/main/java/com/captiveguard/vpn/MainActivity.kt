package com.captiveguard.vpn

import android.Manifest
import android.accounts.AccountManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.captiveguard.vpn.admin.DeviceOwnerController
import com.captiveguard.vpn.appguard.CaptiveGuardAccessibilityService
import com.captiveguard.vpn.appguard.UsageStatsForegroundPoller
import com.captiveguard.vpn.cloud.CloudEndpointConfig
import com.captiveguard.vpn.data.RatingStatus
import com.captiveguard.vpn.data.SettingsRepository
import com.captiveguard.vpn.service.CaptiveGuardMonitorService
import com.captiveguard.vpn.ui.CaptiveGuardScreen
import com.captiveguard.vpn.ui.tabs.GuardPermissionsState
import com.captiveguard.vpn.ui.theme.CaptiveGuardTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var app: CaptiveGuardApp
    private var hasAdminPinState by mutableStateOf(false)
    private var cloudEndpointConfigState by mutableStateOf(CloudEndpointConfig())
    private var permissionsState by mutableStateOf(
        GuardPermissionsState(false, false, false, false, false)
    )
    private var activeUninstallPackage: String? = null
    private var isActivityResumed: Boolean = false

    private val uninstallLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val pkg = activeUninstallPackage
        activeUninstallPackage = null
        if (!pkg.isNullOrBlank()) {
            app.appEnforcementManager.dequeueUninstallPrompt(pkg)
            if (!app.appEnforcementManager.isPackageInstalled(pkg)) {
                app.appGuardCoordinator.onPackageRemoved(pkg)
            }
        }
        maybeLaunchNextUninstallPrompt()
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_MANUAL_CONNECT)
        }
    }

    private val accountPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val email = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                ?.trim()
                ?.lowercase()
                .orEmpty()
            if (email.isNotEmpty()) {
                app.settingsRepository.setSelectedGoogleAccount(email)
                CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_SYNC_CLOUD_CONFIG)
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app = applicationContext as CaptiveGuardApp
        hasAdminPinState = app.settingsRepository.hasAdminPin()
        cloudEndpointConfigState = app.settingsRepository.getCloudEndpointConfig()
        refreshPermissions()
        CaptiveGuardMonitorService.start(this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                app.appEnforcementManager.pendingUninstallPrompts.collect {
                    maybeLaunchNextUninstallPrompt()
                }
            }
        }

        setContent {
            CaptiveGuardTheme {
                val settings by app.settingsRepository.settings.collectAsState()
                val status by app.runtimeStatusHolder.status.collectAsState()
                val ratings by app.ratingCacheRepository.entries.collectAsState()
                val logs by app.eventLogStore.entries.collectAsState()

                val hasManaged = app.settingsRepository.hasManagedRestrictions()
                val canEditPairing = SettingsRepository.canEditCloudPairing(
                    hasManagedRestrictions = hasManaged,
                    hasCloudToken = cloudEndpointConfigState.hasToken,
                    isPolicyReadOnly = status.isPolicyReadOnly
                )

                CaptiveGuardScreen(
                    isDeviceOwnerFlavor = BuildConfig.IS_DEVICE_OWNER_FLAVOR,
                    settings = settings,
                    status = status,
                    ratings = ratings,
                    logs = logs,
                    permissions = permissionsState,
                    hasAdminPin = hasAdminPinState,
                    hasManagedRestrictions = hasManaged,
                    cloudEndpointConfig = cloudEndpointConfigState,
                    canEditCloudPairing = canEditPairing,
                    adbCommand = app.deviceOwnerController.getProvisioningAdbCommand(),
                    validateConfig = { raw -> app.wireGuardTunnelController.validateConfig(raw).map { } },
                    verifyAdminPin = { pin -> app.settingsRepository.verifyAdminPin(pin) },
                    onSetAdminPin = { pin ->
                        app.settingsRepository.setAdminPin(pin)
                        hasAdminPinState = app.settingsRepository.hasAdminPin()
                    },
                    onRemoveAdminPin = {
                        app.settingsRepository.clearAdminPin()
                        hasAdminPinState = app.settingsRepository.hasAdminPin()
                    },
                    onSaveSettings = { updated ->
                        val saved = app.settingsRepository.updateSettings { updated }
                        if (app.deviceOwnerController.isDeviceOwner()) {
                            app.deviceOwnerController.applyBaselinePolicies(
                                saved,
                                hasSyncedAccount = app.settingsRepository.hasSyncedCloudConfig()
                            )
                        }
                    },
                    onSaveCloudPairing = { candidate ->
                        app.settingsRepository.savePairedCloudConfig(candidate).map {
                            cloudEndpointConfigState = app.settingsRepository.getCloudEndpointConfig()
                            CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_SYNC_CLOUD_CONFIG)
                        }
                    },
                    onConnectClick = { requestVpnAndConnect() },
                    onDisconnectClick = {
                        CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_MANUAL_DISCONNECT)
                    },
                    onIdentifyAccountClick = {
                        runCatching {
                            accountPickerLauncher.launch(app.googleAccountResolver.createChooseGoogleAccountIntent())
                        }
                    },
                    onSyncCloudClick = {
                        CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_SYNC_CLOUD_CONFIG)
                    },
                    onScanNow = {
                        CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_SCAN_APPS_NOW)
                    },
                    onUninstallApp = { item ->
                        app.appEnforcementManager.enqueueUninstallPrompt(
                            item.packageName,
                            item.appLabel,
                            item.contentRating
                        )
                        maybeLaunchNextUninstallPrompt()
                    },
                    onUninstallAllBlocked = {
                        app.ratingCacheRepository.entries.value.values
                            .filter { it.status == RatingStatus.ADULT_18_PLUS }
                            .forEach { item ->
                                app.appEnforcementManager.enqueueUninstallPrompt(
                                    item.packageName,
                                    item.appLabel,
                                    item.contentRating
                                )
                            }
                        maybeLaunchNextUninstallPrompt()
                    },
                    onReapplyPolicies = {
                        CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_REAPPLY_POLICIES)
                    },
                    onSelfDeprovision = {
                        CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_SELF_DEPROVISION)
                    },
                    onClearLogs = { app.eventLogStore.clear() },
                    onOpenUsageAccessSettings = {
                        runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                    },
                    onOpenAccessibilitySettings = {
                        runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    },
                    onRequestLocationPermission = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                        }
                    },
                    onRequestBatteryOptimizationExemption = {
                        val requestIntent = Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName")
                        )
                        runCatching { startActivity(requestIntent) }.onFailure {
                            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                        }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        app.settingsRepository.reload()
        hasAdminPinState = app.settingsRepository.hasAdminPin()
        cloudEndpointConfigState = app.settingsRepository.getCloudEndpointConfig()
        val hb = app.serviceHeartbeatStore.heartbeat.value
        val isOwner = app.deviceOwnerController.isDeviceOwner()
        app.runtimeStatusHolder.update { current ->
            current.copy(
                monitorServiceRunning = CaptiveGuardMonitorService.isRunningInProcess,
                serviceHeartbeat = hb,
                lastScanEpochMs = maxOf(current.lastScanEpochMs, hb.lastScanEpochMs),
                canSelfDeprovision = DeviceOwnerController.canSelfDeprovision(
                    allowSelfDeprovision = app.settingsRepository.settings.value.allowSelfDeprovision,
                    hasSyncedCloudConfig = app.settingsRepository.hasSyncedCloudConfig(),
                    isDeviceOwner = isOwner
                )
            )
        }
        refreshPermissions()
        maybeLaunchNextUninstallPrompt()
    }

    override fun onPause() {
        isActivityResumed = false
        super.onPause()
    }

    private fun maybeLaunchNextUninstallPrompt() {
        if (!isActivityResumed || activeUninstallPackage != null) return
        while (true) {
            val prompt = app.appEnforcementManager.pendingUninstallPrompts.value.firstOrNull() ?: return
            if (!app.appEnforcementManager.isPackageInstalled(prompt.packageName)) {
                app.appGuardCoordinator.onPackageRemoved(prompt.packageName)
                continue
            }
            activeUninstallPackage = prompt.packageName
            val deleteIntent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${prompt.packageName}"))
            runCatching {
                uninstallLauncher.launch(deleteIntent)
            }.onFailure {
                activeUninstallPackage = null
                app.appEnforcementManager.dequeueUninstallPrompt(prompt.packageName)
            }
            break
        }
    }

    private fun requestVpnAndConnect() {
        if (app.deviceOwnerController.isDeviceOwner()) {
            CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_MANUAL_CONNECT)
            return
        }
        val prepIntent = VpnService.prepare(this)
        if (prepIntent != null) {
            vpnPermissionLauncher.launch(prepIntent)
        } else {
            CaptiveGuardMonitorService.start(this, CaptiveGuardMonitorService.ACTION_MANUAL_CONNECT)
        }
    }

    private fun refreshPermissions() {
        val locationGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val powerManager = getSystemService(PowerManager::class.java)
        val ignoringBattery = runCatching {
            powerManager?.isIgnoringBatteryOptimizations(packageName) ?: false
        }.getOrDefault(false)
        permissionsState = GuardPermissionsState(
            isDeviceOwner = app.deviceOwnerController.isDeviceOwner(),
            hasUsageStats = UsageStatsForegroundPoller.hasUsageStatsPermission(this),
            hasAccessibility = isAccessibilityServiceEnabled(),
            hasLocation = locationGranted,
            hasNotifications = notificationsGranted,
            isIgnoringBatteryOptimizations = ignoringBattery
        )
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        return try {
            val expected = "${packageName}/${CaptiveGuardAccessibilityService::class.java.name}"
            val enabled = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                if (splitter.next().equals(expected, ignoreCase = true)) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}
