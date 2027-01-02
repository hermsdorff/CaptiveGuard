package com.captiveguard.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.captiveguard.vpn.R
import com.captiveguard.vpn.cloud.CloudEndpointConfig
import com.captiveguard.vpn.data.CachedAppRating
import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.data.EventLogEntry
import com.captiveguard.vpn.data.RuntimeStatus
import com.captiveguard.vpn.ui.components.AdminPinDialog
import com.captiveguard.vpn.ui.components.StatusPill
import com.captiveguard.vpn.ui.tabs.AppGuardTab
import com.captiveguard.vpn.ui.tabs.ConfigTab
import com.captiveguard.vpn.ui.tabs.DeviceOwnerTab
import com.captiveguard.vpn.ui.tabs.GuardPermissionsState
import com.captiveguard.vpn.ui.tabs.StatusTab
import com.captiveguard.vpn.ui.theme.CaptiveGuardThemeTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptiveGuardScreen(
    settings: CaptiveGuardSettings,
    status: RuntimeStatus,
    ratings: Map<String, CachedAppRating>,
    logs: List<EventLogEntry>,
    permissions: GuardPermissionsState,
    hasAdminPin: Boolean,
    hasManagedRestrictions: Boolean,
    cloudEndpointConfig: CloudEndpointConfig,
    canEditCloudPairing: Boolean,
    adbCommand: String,
    validateConfig: (String) -> Result<Unit>,
    verifyAdminPin: (String) -> Boolean,
    onSetAdminPin: (String) -> Unit,
    onRemoveAdminPin: () -> Unit,
    onSaveSettings: (CaptiveGuardSettings) -> Unit,
    onSaveCloudPairing: (CloudEndpointConfig) -> Result<Unit>,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onIdentifyAccountClick: () -> Unit,
    onSyncCloudClick: () -> Unit,
    onScanNow: () -> Unit,
    onUninstallApp: (CachedAppRating) -> Unit,
    onUninstallAllBlocked: () -> Unit,
    onReapplyPolicies: () -> Unit,
    onSelfDeprovision: () -> Unit,
    onClearLogs: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestBatteryOptimizationExemption: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var isAdminUnlocked by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    val wrongPinMsg = stringResource(R.string.hint_pin_wrong)
    val ext = CaptiveGuardThemeTokens.colors

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        val (pillText, pillBg, pillFg) = when {
                            status.isOnCorporateNetwork -> Triple(
                                stringResource(R.string.pill_lan),
                                ext.successContainer,
                                ext.success
                            )
                            status.vpnConnected || status.vpnTunnelUp -> Triple(
                                stringResource(R.string.pill_vpn_on),
                                ext.successContainer,
                                ext.success
                            )
                            status.killSwitchActive -> Triple(
                                stringResource(R.string.pill_vpn_off),
                                ext.dangerContainer,
                                ext.danger
                            )
                            else -> Triple(
                                stringResource(R.string.pill_vpn_off),
                                ext.neutralContainer,
                                ext.onNeutralContainer
                            )
                        }
                        Box(modifier = Modifier.padding(end = 12.dp)) {
                            StatusPill(text = pillText, backgroundColor = pillBg, textColor = pillFg)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = ext.navBarSurface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    )
                )
                HorizontalDivider(color = ext.cardBorder, thickness = 1.dp)
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = ext.cardBorder, thickness = 1.dp)
                val navItemColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = ext.mutedText,
                    unselectedTextColor = ext.mutedText
                )
                NavigationBar(containerColor = ext.navBarSurface, tonalElevation = 0.dp) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.Shield, contentDescription = null) },
                        label = {
                            Text(
                                stringResource(R.string.tab_status),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = {
                            Text(
                                stringResource(R.string.tab_config),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.Security, contentDescription = null) },
                        label = {
                            Text(
                                stringResource(R.string.tab_app_guard),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        colors = navItemColors,
                        icon = { Icon(Icons.Default.AdminPanelSettings, contentDescription = null) },
                        label = {
                            Text(
                                stringResource(R.string.tab_device_owner),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when (selectedTab) {
                0 -> StatusTab(
                    status = status,
                    hasWireGuardConfig = settings.wireGuardConfigRaw.isNotBlank(),
                    onConnectClick = onConnectClick,
                    onDisconnectClick = onDisconnectClick,
                    onIdentifyAccountClick = onIdentifyAccountClick,
                    onSyncCloudClick = onSyncCloudClick
                )
                1 -> ConfigTab(
                    settings = settings,
                    currentSsid = status.networkSnapshot.ssid,
                    isPolicyReadOnly = status.isPolicyReadOnly,
                    isAdminUnlocked = isAdminUnlocked,
                    hasAdminPin = hasAdminPin,
                    hasManagedRestrictions = hasManagedRestrictions,
                    validateConfig = validateConfig,
                    onRequestUnlock = { pinError = null; showPinDialog = true },
                    onLock = { isAdminUnlocked = false },
                    onSaveSettings = onSaveSettings
                )
                2 -> AppGuardTab(
                    settings = settings,
                    ratings = ratings,
                    isScanning = status.isScanningApps,
                    monitorServiceRunning = status.monitorServiceRunning,
                    serviceHeartbeat = status.serviceHeartbeat,
                    lastScanEpochMs = status.lastScanEpochMs,
                    permissions = permissions,
                    isPolicyReadOnly = status.isPolicyReadOnly,
                    isAdminUnlocked = isAdminUnlocked,
                    hasAdminPin = hasAdminPin,
                    onSaveSettings = onSaveSettings,
                    onScanNow = onScanNow,
                    onUninstallApp = onUninstallApp,
                    onUninstallAllBlocked = onUninstallAllBlocked,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onRequestLocationPermission = onRequestLocationPermission,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onRequestBatteryOptimizationExemption = onRequestBatteryOptimizationExemption
                )
                3 -> DeviceOwnerTab(
                    deviceOwnerStatus = status.deviceOwnerStatus,
                    adbCommand = adbCommand,
                    isPolicyReadOnly = status.isPolicyReadOnly,
                    canSelfDeprovision = status.canSelfDeprovision,
                    cloudEndpointConfig = cloudEndpointConfig,
                    canEditCloudPairing = canEditCloudPairing,
                    hasAdminPin = hasAdminPin,
                    isAdminUnlocked = isAdminUnlocked,
                    logs = logs,
                    onReapplyPolicies = onReapplyPolicies,
                    onSelfDeprovision = onSelfDeprovision,
                    onSaveCloudPairing = onSaveCloudPairing,
                    onSetAdminPin = {
                        onSetAdminPin(it)
                        isAdminUnlocked = true
                    },
                    onRemoveAdminPin = {
                        onRemoveAdminPin()
                        isAdminUnlocked = false
                    },
                    onRequestUnlock = { pinError = null; showPinDialog = true },
                    onClearLogs = onClearLogs
                )
            }
        }
    }

    if (showPinDialog) {
        AdminPinDialog(
            errorMessage = pinError,
            onDismiss = { showPinDialog = false; pinError = null },
            onConfirm = { entered ->
                if (verifyAdminPin(entered)) {
                    isAdminUnlocked = true
                    showPinDialog = false
                    pinError = null
                } else {
                    pinError = wrongPinMsg
                }
            }
        )
    }
}
