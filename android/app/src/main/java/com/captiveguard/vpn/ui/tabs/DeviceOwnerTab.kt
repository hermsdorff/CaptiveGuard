package com.captiveguard.vpn.ui.tabs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.captiveguard.vpn.R
import com.captiveguard.vpn.cloud.CloudEndpointConfig
import com.captiveguard.vpn.cloud.CloudPairingParser
import com.captiveguard.vpn.data.DeviceOwnerStatus
import com.captiveguard.vpn.data.EventCategory
import com.captiveguard.vpn.data.EventLogEntry
import com.captiveguard.vpn.ui.components.BooleanStatusRow
import com.captiveguard.vpn.ui.components.KeyValueRow
import com.captiveguard.vpn.ui.components.SectionCard
import com.captiveguard.vpn.ui.components.SingleLineButton
import com.captiveguard.vpn.ui.components.SingleLineOutlinedButton
import com.captiveguard.vpn.ui.components.StatusPill
import com.captiveguard.vpn.ui.theme.CaptiveGuardThemeTokens

@Composable
fun DeviceOwnerTab(
    isDeviceOwnerFlavor: Boolean,
    deviceOwnerStatus: DeviceOwnerStatus,
    permissions: GuardPermissionsState,
    hasTrustedSsids: Boolean,
    adbCommand: String,
    isPolicyReadOnly: Boolean,
    canSelfDeprovision: Boolean,
    cloudEndpointConfig: CloudEndpointConfig,
    canEditCloudPairing: Boolean,
    hasAdminPin: Boolean,
    isAdminUnlocked: Boolean,
    logs: List<EventLogEntry>,
    onReapplyPolicies: () -> Unit,
    onSelfDeprovision: () -> Unit,
    onSaveCloudPairing: (CloudEndpointConfig) -> Result<Unit>,
    onRequestLocationPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onSetAdminPin: (String) -> Unit,
    onRemoveAdminPin: () -> Unit,
    onRequestUnlock: () -> Unit,
    onClearLogs: () -> Unit
) {
    val context = LocalContext.current
    val ext = CaptiveGuardThemeTokens.colors
    var newPin by remember { mutableStateOf("") }
    var pinFeedback by remember { mutableStateOf<String?>(null) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var copyFeedback by remember { mutableStateOf(false) }
    var showDeprovisionDialog by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf<EventCategory?>(null) }

    var pairingPayload by remember { mutableStateOf("") }
    var pairingUrl by remember(cloudEndpointConfig.url) { mutableStateOf(cloudEndpointConfig.url) }
    var pairingToken by remember { mutableStateOf("") }
    var pairingCert by remember(cloudEndpointConfig.certSha256) { mutableStateOf(cloudEndpointConfig.certSha256) }
    var pairingEmail by remember(cloudEndpointConfig.accountEmailOverride) { mutableStateOf(cloudEndpointConfig.accountEmailOverride) }
    var pairingFeedback by remember { mutableStateOf<String?>(null) }
    var pairingError by remember { mutableStateOf<String?>(null) }

    val filteredLogs = remember(logs, selectedCategory) {
        if (selectedCategory == null) logs else logs.filter { it.category == selectedCategory }
    }

    val pinSavedText = stringResource(R.string.hint_pin_saved)
    val pinRemovedText = stringResource(R.string.hint_pin_removed)
    val pinTooShortText = stringResource(R.string.hint_pin_too_short)
    val pairingSavedText = stringResource(R.string.hint_pairing_saved)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isDeviceOwnerFlavor) {
            // Device Owner Protections Card
            SectionCard(
                title = stringResource(R.string.section_device_owner),
                icon = Icons.Default.AdminPanelSettings,
                trailing = {
                    StatusPill(
                        text = if (deviceOwnerStatus.isDeviceOwner) {
                            stringResource(R.string.status_active)
                        } else {
                            stringResource(R.string.status_inactive)
                        },
                        backgroundColor = if (deviceOwnerStatus.isDeviceOwner) ext.successContainer else ext.neutralContainer,
                        textColor = if (deviceOwnerStatus.isDeviceOwner) ext.success else ext.onNeutralContainer
                    )
                }
            ) {
                BooleanStatusRow(stringResource(R.string.do_always_on), deviceOwnerStatus.alwaysOnConfigured)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_lockdown), deviceOwnerStatus.lockdownEnabled)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_disallow_config_vpn), deviceOwnerStatus.disallowConfigVpn)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_disallow_private_dns), deviceOwnerStatus.disallowConfigPrivateDns)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_private_dns_off), deviceOwnerStatus.privateDnsOff)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_uninstall_blocked), deviceOwnerStatus.uninstallBlocked)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_user_control_disabled), deviceOwnerStatus.userControlDisabled)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_disallow_config_location), deviceOwnerStatus.disallowConfigLocation)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_safe_boot), deviceOwnerStatus.disallowSafeBoot)
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.do_disallow_modify_accounts), deviceOwnerStatus.disallowModifyAccounts)
                if (deviceOwnerStatus.isDeviceOwner) {
                    Spacer(Modifier.size(4.dp))
                    SingleLineButton(
                        text = stringResource(R.string.btn_reapply_policies),
                        icon = Icons.Default.Refresh,
                        onClick = onReapplyPolicies,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.size(4.dp))
                SingleLineButton(
                    text = stringResource(R.string.btn_self_deprovision),
                    icon = Icons.Default.Delete,
                    enabled = deviceOwnerStatus.isDeviceOwner && canSelfDeprovision,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ext.danger,
                        contentColor = Color.White
                    ),
                    onClick = { showDeprovisionDialog = true },
                    modifier = Modifier.fillMaxWidth()
                )
                if (!canSelfDeprovision) {
                    Text(
                        text = stringResource(R.string.hint_self_deprovision_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.mutedText
                    )
                }
            }
        } else {
            SectionCard(
                title = stringResource(R.string.section_permissions),
                icon = Icons.Default.AdminPanelSettings
            ) {
                Text(
                    text = stringResource(R.string.hint_standard_flavor_info),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
                HorizontalDivider(color = ext.dividerSoft)
                BooleanStatusRow(stringResource(R.string.perm_notifications), permissions.hasNotifications)
                if (!permissions.hasNotifications) {
                    SingleLineOutlinedButton(
                        text = stringResource(R.string.btn_open_settings),
                        onClick = onRequestNotificationPermission,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (hasTrustedSsids) {
                    HorizontalDivider(color = ext.dividerSoft)
                    BooleanStatusRow(stringResource(R.string.perm_location), permissions.hasLocation)
                    if (!permissions.hasLocation) {
                        SingleLineOutlinedButton(
                            text = stringResource(R.string.btn_enable_location_for_ssid),
                            onClick = onRequestLocationPermission,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // Cloud config server pairing card (token stored encrypted via Android Keystore)
        SectionCard(
            title = stringResource(R.string.section_cloud_pairing),
            icon = Icons.Default.Key,
            trailing = {
                StatusPill(
                    text = if (cloudEndpointConfig.hasToken) {
                        stringResource(R.string.status_token_configured)
                    } else {
                        stringResource(R.string.status_token_missing)
                    },
                    backgroundColor = if (cloudEndpointConfig.hasToken) ext.successContainer else ext.warningContainer,
                    textColor = if (cloudEndpointConfig.hasToken) ext.success else ext.warning
                )
            }
        ) {
            KeyValueRow(
                label = stringResource(R.string.label_pairing_url),
                value = cloudEndpointConfig.url.ifBlank { stringResource(R.string.label_account_not_set) },
                monospace = cloudEndpointConfig.url.isNotBlank()
            )
            if (!canEditCloudPairing) {
                Text(
                    text = stringResource(R.string.hint_pairing_locked),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
            } else {
                Text(
                    text = stringResource(R.string.hint_pairing_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
                OutlinedTextField(
                    value = pairingPayload,
                    onValueChange = { pairingPayload = it; pairingError = null; pairingFeedback = null },
                    label = { Text(stringResource(R.string.label_pairing_payload)) },
                    placeholder = { Text("captiveguard://pair?url=https%3A%2F%2F...&token=...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SingleLineOutlinedButton(
                    text = stringResource(R.string.btn_import_pairing),
                    onClick = {
                        CloudPairingParser.parse(pairingPayload)
                            .onSuccess { parsed ->
                                onSaveCloudPairing(parsed)
                                    .onSuccess {
                                        pairingPayload = ""
                                        pairingToken = ""
                                        pairingError = null
                                        pairingFeedback = pairingSavedText
                                    }
                                    .onFailure { err ->
                                        pairingError = err.message
                                        pairingFeedback = null
                                    }
                            }
                            .onFailure { err ->
                                pairingError = err.message
                                pairingFeedback = null
                            }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider(color = ext.dividerSoft)
                OutlinedTextField(
                    value = pairingUrl,
                    onValueChange = { pairingUrl = it; pairingError = null; pairingFeedback = null },
                    label = { Text(stringResource(R.string.label_pairing_url)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pairingToken,
                    onValueChange = { pairingToken = it; pairingError = null; pairingFeedback = null },
                    label = { Text(stringResource(R.string.label_pairing_token)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pairingCert,
                    onValueChange = { pairingCert = it; pairingError = null; pairingFeedback = null },
                    label = { Text(stringResource(R.string.label_pairing_cert)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pairingEmail,
                    onValueChange = { pairingEmail = it; pairingError = null; pairingFeedback = null },
                    label = { Text(stringResource(R.string.label_pairing_email)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SingleLineButton(
                    text = stringResource(R.string.btn_save_pairing),
                    onClick = {
                        val candidate = CloudEndpointConfig(
                            url = pairingUrl.trim(),
                            apiToken = pairingToken.trim(),
                            certSha256 = pairingCert.trim(),
                            accountEmailOverride = pairingEmail.trim()
                        )
                        onSaveCloudPairing(candidate)
                            .onSuccess {
                                pairingToken = ""
                                pairingError = null
                                pairingFeedback = pairingSavedText
                            }
                            .onFailure { err ->
                                pairingError = err.message
                                pairingFeedback = null
                            }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                pairingError?.let { Text(it, color = ext.danger, style = MaterialTheme.typography.bodySmall) }
                pairingFeedback?.let { Text(it, color = ext.success, style = MaterialTheme.typography.bodySmall) }
            }
        }

        // Provisioning instructions when not Device Owner (deviceOwner flavor only)
        if (isDeviceOwnerFlavor && !deviceOwnerStatus.isDeviceOwner) {
            SectionCard(
                title = stringResource(R.string.section_provisioning),
                icon = Icons.Default.QrCode2
            ) {
                Text(
                    text = stringResource(R.string.hint_provisioning_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
                OutlinedTextField(
                    value = adbCommand,
                    onValueChange = {},
                    readOnly = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth()
                )
                SingleLineOutlinedButton(
                    text = if (copyFeedback) stringResource(R.string.hint_copied)
                    else stringResource(R.string.btn_copy),
                    icon = Icons.Default.ContentCopy,
                    onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cb.setPrimaryClip(ClipData.newPlainText("ADB Command", adbCommand))
                        copyFeedback = true
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Admin PIN management card (hidden in cloud/managed read-only mode)
        if (!isPolicyReadOnly) {
            SectionCard(
                title = stringResource(R.string.section_admin_lock),
                icon = Icons.Default.Key
            ) {
                if (hasAdminPin && !isAdminUnlocked) {
                    Text(
                        text = stringResource(R.string.hint_pin_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.mutedText
                    )
                    SingleLineButton(
                        text = stringResource(R.string.btn_unlock),
                        onClick = onRequestUnlock,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { newPin = it; pinError = null; pinFeedback = null },
                        label = { Text(stringResource(R.string.dialog_pin_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    SingleLineButton(
                        text = stringResource(R.string.btn_set_pin),
                        onClick = {
                            if (newPin.length < 4) {
                                pinError = pinTooShortText
                            } else {
                                onSetAdminPin(newPin)
                                newPin = ""
                                pinFeedback = pinSavedText
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (hasAdminPin) {
                        SingleLineOutlinedButton(
                            text = stringResource(R.string.btn_remove_pin),
                            onClick = {
                                onRemoveAdminPin()
                                pinFeedback = pinRemovedText
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    pinError?.let { Text(it, color = ext.danger, style = MaterialTheme.typography.bodySmall) }
                    pinFeedback?.let { Text(it, color = ext.success, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }

        // Event log card
        SectionCard(
            title = stringResource(R.string.section_event_log),
            icon = Icons.AutoMirrored.Filled.ListAlt,
            trailing = {
                TextButton(
                    onClick = onClearLogs,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(stringResource(R.string.btn_clear_logs), maxLines = 1)
                }
            }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text(stringResource(R.string.filter_all), maxLines = 1) }
                )
                EventCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.name, maxLines = 1) }
                    )
                }
            }
            if (filteredLogs.isEmpty()) {
                Text(
                    text = stringResource(R.string.label_no_logs),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
            } else {
                filteredLogs.take(80).forEachIndexed { idx, entry ->
                    if (idx > 0) HorizontalDivider(color = ext.dividerSoft)
                    val (catBg, catFg) = when (entry.category) {
                        EventCategory.VPN -> ext.successContainer to ext.success
                        EventCategory.NETWORK -> ext.accentContainer to ext.accent
                        EventCategory.CLOUD -> ext.accentContainer to ext.onAccentContainer
                        EventCategory.DEVICE_OWNER -> ext.warningContainer to ext.warning
                        EventCategory.APP_GUARD -> ext.dangerContainer to ext.danger
                    }
                    Column(
                        modifier = Modifier.padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusPill(entry.category.name, catBg, catFg)
                            Text(
                                text = entry.formattedTime(),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = ext.mutedText
                            )
                        }
                        Text(
                            text = entry.message,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }

    if (showDeprovisionDialog) {
        AlertDialog(
            onDismissRequest = { showDeprovisionDialog = false },
            title = { Text(stringResource(R.string.dialog_self_deprovision_title)) },
            text = { Text(stringResource(R.string.dialog_self_deprovision_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeprovisionDialog = false
                        onSelfDeprovision()
                    }
                ) {
                    Text(
                        text = stringResource(R.string.btn_confirm_self_deprovision),
                        color = ext.danger
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeprovisionDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}
