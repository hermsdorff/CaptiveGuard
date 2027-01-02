package com.captiveguard.vpn.ui.tabs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.captiveguard.vpn.data.CachedAppRating
import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.data.PermissionProfilePolicy
import com.captiveguard.vpn.data.RatingStatus
import com.captiveguard.vpn.data.SensitivePermission
import com.captiveguard.vpn.data.ServiceHealthEvaluator
import com.captiveguard.vpn.data.ServiceHeartbeat
import com.captiveguard.vpn.ui.components.BooleanStatusRow
import com.captiveguard.vpn.ui.components.KeyValueRow
import com.captiveguard.vpn.ui.components.SectionCard
import com.captiveguard.vpn.ui.components.SingleLineButton
import com.captiveguard.vpn.ui.components.StatusPill
import com.captiveguard.vpn.ui.theme.CaptiveGuardThemeTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class GuardPermissionsState(
    val isDeviceOwner: Boolean,
    val hasUsageStats: Boolean,
    val hasAccessibility: Boolean,
    val hasLocation: Boolean,
    val hasNotifications: Boolean,
    val isIgnoringBatteryOptimizations: Boolean = false
)

@Composable
fun AppGuardTab(
    settings: CaptiveGuardSettings,
    ratings: Map<String, CachedAppRating>,
    isScanning: Boolean,
    monitorServiceRunning: Boolean,
    serviceHeartbeat: ServiceHeartbeat,
    lastScanEpochMs: Long,
    permissions: GuardPermissionsState,
    isPolicyReadOnly: Boolean,
    isAdminUnlocked: Boolean,
    hasAdminPin: Boolean,
    onSaveSettings: (CaptiveGuardSettings) -> Unit,
    onScanNow: () -> Unit,
    onUninstallApp: (CachedAppRating) -> Unit,
    onUninstallAllBlocked: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestBatteryOptimizationExemption: () -> Unit
) {
    val ext = CaptiveGuardThemeTokens.colors
    val editable = !isPolicyReadOnly && (!hasAdminPin || isAdminUnlocked)
    var guardEnabled by remember(settings.adultAppGuardEnabled) { mutableStateOf(settings.adultAppGuardEnabled) }
    var blockMature17 by remember(settings.blockMature17Plus) { mutableStateOf(settings.blockMature17Plus) }
    var country by remember(settings.playStoreCountry) { mutableStateOf(settings.playStoreCountry) }
    var language by remember(settings.playStoreLanguage) { mutableStateOf(settings.playStoreLanguage) }
    var allowlist by remember(settings.allowlistedPackagesRaw) { mutableStateOf(settings.allowlistedPackagesRaw) }

    val sortedRatings = remember(ratings) {
        ratings.values.sortedWith(
            compareByDescending<CachedAppRating> { it.status == RatingStatus.ADULT_18_PLUS }
                .thenBy { it.appLabel.lowercase() }
        )
    }
    val safeCount = sortedRatings.count { it.status == RatingStatus.SAFE }
    val adultCount = sortedRatings.count { it.status == RatingStatus.ADULT_18_PLUS }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Metric tiles + Scan button
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, ext.cardBorder),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricTile(
                        label = stringResource(R.string.stat_checked),
                        value = sortedRatings.size.toString(),
                        bg = ext.accentContainer,
                        fg = ext.accent,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = stringResource(R.string.stat_safe),
                        value = safeCount.toString(),
                        bg = ext.successContainer,
                        fg = ext.success,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = stringResource(R.string.stat_blocked),
                        value = adultCount.toString(),
                        bg = ext.dangerContainer,
                        fg = ext.danger,
                        modifier = Modifier.weight(1f)
                    )
                }
                Button(
                    onClick = onScanNow,
                    enabled = !isScanning,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isScanning) stringResource(R.string.stat_scanning)
                        else stringResource(R.string.btn_scan_now),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (adultCount > 0 && !permissions.isDeviceOwner) {
                    Button(
                        onClick = onUninstallAllBlocked,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ext.danger,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.btn_uninstall_all_blocked, adultCount),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        val formatter = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss") }
        val formatTs: (Long) -> String = { epochMs ->
            formatter.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
        }
        val effectiveLastScanMs = maxOf(lastScanEpochMs, serviceHeartbeat.lastScanEpochMs)
        val isServiceAlive = ServiceHealthEvaluator.isServiceAlive(
            heartbeat = serviceHeartbeat,
            serviceRunningInProcess = monitorServiceRunning,
            nowEpochMs = System.currentTimeMillis()
        )
        SectionCard(
            title = stringResource(R.string.section_monitor_health),
            icon = Icons.Default.Security
        ) {
            BooleanStatusRow(stringResource(R.string.label_monitor_service), isServiceAlive)
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_last_scan),
                if (effectiveLastScanMs > 0L) formatTs(effectiveLastScanMs) else stringResource(R.string.label_never),
                monospace = effectiveLastScanMs > 0L
            )
            HorizontalDivider(color = ext.dividerSoft)
            val startValue = if (serviceHeartbeat.lastStartEpochMs > 0L) {
                val reasonSuffix = serviceHeartbeat.lastStartReason.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                formatTs(serviceHeartbeat.lastStartEpochMs) + reasonSuffix
            } else {
                stringResource(R.string.label_never)
            }
            KeyValueRow(
                stringResource(R.string.label_last_service_start),
                startValue,
                monospace = serviceHeartbeat.lastStartEpochMs > 0L
            )
            HorizontalDivider(color = ext.dividerSoft)
            val restartValue = if (serviceHeartbeat.unexpectedRestartCount > 0 && serviceHeartbeat.lastUnexpectedDeathDetectedEpochMs > 0L) {
                "${serviceHeartbeat.unexpectedRestartCount} (${formatTs(serviceHeartbeat.lastUnexpectedDeathDetectedEpochMs)})"
            } else {
                serviceHeartbeat.unexpectedRestartCount.toString()
            }
            KeyValueRow(
                stringResource(R.string.label_unexpected_restarts),
                restartValue,
                monospace = serviceHeartbeat.unexpectedRestartCount > 0
            )
        }

        SectionCard(
            title = stringResource(R.string.section_permissions),
            icon = Icons.Default.VerifiedUser
        ) {
            val showLocation = PermissionProfilePolicy.isPermissionRelevantForFeature(
                SensitivePermission.LOCATION_FOR_SSID,
                isDeviceOwnerFlavor = true,
                hasTrustedSsids = settings.trustedSsids.isNotEmpty(),
                adultAppGuardEnabled = settings.adultAppGuardEnabled
            )
            val showAppGuardPerms = PermissionProfilePolicy.isPermissionRelevantForFeature(
                SensitivePermission.USAGE_STATS,
                isDeviceOwnerFlavor = true,
                hasTrustedSsids = settings.trustedSsids.isNotEmpty(),
                adultAppGuardEnabled = settings.adultAppGuardEnabled
            )
            PermissionRow(stringResource(R.string.perm_device_owner), permissions.isDeviceOwner, null)
            if (showAppGuardPerms) {
                HorizontalDivider(color = ext.dividerSoft)
                PermissionRow(stringResource(R.string.perm_accessibility), permissions.hasAccessibility, onOpenAccessibilitySettings)
                Text(
                    text = stringResource(R.string.hint_accessibility_banking_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (permissions.hasAccessibility) ext.warning else ext.mutedText
                )
                HorizontalDivider(color = ext.dividerSoft)
                PermissionRow(stringResource(R.string.perm_usage_stats), permissions.hasUsageStats, onOpenUsageAccessSettings)
                HorizontalDivider(color = ext.dividerSoft)
                PermissionRow(
                    stringResource(R.string.perm_battery_optimization),
                    permissions.isIgnoringBatteryOptimizations,
                    onRequestBatteryOptimizationExemption
                )
            }
            if (showLocation) {
                HorizontalDivider(color = ext.dividerSoft)
                PermissionRow(stringResource(R.string.perm_location), permissions.hasLocation, onRequestLocationPermission)
            }
            HorizontalDivider(color = ext.dividerSoft)
            PermissionRow(stringResource(R.string.perm_notifications), permissions.hasNotifications, onRequestNotificationPermission)
        }

        SectionCard(
            title = stringResource(R.string.section_app_guard_settings),
            icon = Icons.Default.Security
        ) {
            if (isPolicyReadOnly) {
                Text(
                    text = stringResource(R.string.label_managed_readonly_appguard),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
                BooleanStatusRow(stringResource(R.string.hint_adult_guard_enabled), settings.adultAppGuardEnabled)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.hint_block_mature_17), settings.blockMature17Plus)
                HorizontalDivider(color = ext.dividerSoft)
                KeyValueRow("Play Store", "${settings.playStoreCountry} / ${settings.playStoreLanguage}")
                if (settings.allowlistedPackages.isNotEmpty()) {
                    HorizontalDivider(color = ext.dividerSoft)
                    KeyValueRow("Allowlist", settings.allowlistedPackages.joinToString(", "))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.hint_adult_guard_enabled),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = guardEnabled,
                        enabled = editable,
                        onCheckedChange = { guardEnabled = it }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.hint_block_mature_17),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = blockMature17,
                        enabled = editable,
                        onCheckedChange = { blockMature17 = it }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = country == "BR",
                        enabled = editable,
                        onClick = { country = "BR"; language = "pt_BR" },
                        label = { Text("BR / pt_BR", maxLines = 1) }
                    )
                    FilterChip(
                        selected = country == "US",
                        enabled = editable,
                        onClick = { country = "US"; language = "en" },
                        label = { Text("US / en", maxLines = 1) }
                    )
                    FilterChip(
                        selected = country == "GB",
                        enabled = editable,
                        onClick = { country = "GB"; language = "en" },
                        label = { Text("GB / en", maxLines = 1) }
                    )
                }
                OutlinedTextField(
                    value = allowlist,
                    onValueChange = { allowlist = it },
                    enabled = editable,
                    minLines = 2,
                    maxLines = 5,
                    label = { Text(stringResource(R.string.hint_allowlist)) },
                    modifier = Modifier.fillMaxWidth()
                )
                SingleLineButton(
                    text = stringResource(R.string.btn_save),
                    icon = Icons.Default.Save,
                    enabled = editable,
                    onClick = {
                        onSaveSettings(
                            settings.copy(
                                adultAppGuardEnabled = guardEnabled,
                                blockMature17Plus = blockMature17,
                                playStoreCountry = country,
                                playStoreLanguage = language,
                                allowlistedPackagesRaw = allowlist
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        SectionCard(
            title = stringResource(R.string.section_scanned_apps),
            icon = Icons.Default.Apps
        ) {
            if (sortedRatings.isEmpty()) {
                Text(
                    text = stringResource(R.string.label_no_apps_scanned),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
            } else {
                sortedRatings.take(100).forEachIndexed { idx, app ->
                    if (idx > 0) HorizontalDivider(color = ext.dividerSoft)
                    val (bg, fg, txt) = when (app.status) {
                        RatingStatus.ADULT_18_PLUS -> Triple(ext.dangerContainer, ext.danger, "18+")
                        RatingStatus.SAFE -> Triple(ext.successContainer, ext.success, "OK")
                        RatingStatus.NOT_ON_PLAY_STORE -> Triple(ext.neutralContainer, ext.onNeutralContainer, "N/A")
                        RatingStatus.ERROR -> Triple(ext.warningContainer, ext.warning, "ERR")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(bg),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = app.appLabel.take(1).uppercase().ifEmpty { "?" },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = fg
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.appLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val details = buildList {
                                add(app.packageName)
                                add(app.contentRating.ifBlank { app.status.name })
                                if (app.applicationCategory.isNotBlank()) {
                                    add(app.applicationCategory)
                                }
                                if (app.status == RatingStatus.ADULT_18_PLUS && app.contentDescriptors.isNotBlank()) {
                                    add(app.contentDescriptors)
                                }
                            }.joinToString(" • ")
                            Text(
                                text = details,
                                style = MaterialTheme.typography.bodySmall,
                                color = ext.mutedText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            StatusPill(txt, bg, fg)
                            if (app.status == RatingStatus.ADULT_18_PLUS) {
                                TextButton(
                                    onClick = { onUninstallApp(app) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.btn_uninstall),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ext.danger,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            color = fg,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg.copy(alpha = 0.85f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    onAction: (() -> Unit)?
) {
    val ext = CaptiveGuardThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (granted) ext.success else ext.warning,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        if (!granted && onAction != null) {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = stringResource(R.string.btn_open_settings),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
