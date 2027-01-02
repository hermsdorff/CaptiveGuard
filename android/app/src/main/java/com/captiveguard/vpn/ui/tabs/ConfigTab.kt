package com.captiveguard.vpn.ui.tabs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.captiveguard.vpn.R
import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.ui.components.BooleanStatusRow
import com.captiveguard.vpn.ui.components.KeyValueRow
import com.captiveguard.vpn.ui.components.SectionCard
import com.captiveguard.vpn.ui.components.SingleLineButton
import com.captiveguard.vpn.ui.components.SingleLineOutlinedButton
import com.captiveguard.vpn.ui.components.StatusPill
import com.captiveguard.vpn.ui.theme.CaptiveGuardThemeTokens
import com.captiveguard.vpn.vpn.WireGuardTunnelController
import kotlin.math.roundToInt

@Composable
fun ConfigTab(
    isDeviceOwnerFlavor: Boolean,
    settings: CaptiveGuardSettings,
    currentSsid: String,
    isPolicyReadOnly: Boolean,
    isAdminUnlocked: Boolean,
    hasAdminPin: Boolean,
    hasManagedRestrictions: Boolean,
    hasLocationPermission: Boolean,
    validateConfig: (String) -> Result<Unit>,
    onRequestUnlock: () -> Unit,
    onLock: () -> Unit,
    onSaveSettings: (CaptiveGuardSettings) -> Unit,
    onRequestLocationPermission: () -> Unit
) {
    if (isPolicyReadOnly) {
        ReadOnlyConfigSummary(settings = settings, hasManagedRestrictions = hasManagedRestrictions)
        return
    }

    val context = LocalContext.current
    val ext = CaptiveGuardThemeTokens.colors
    val editable = !hasAdminPin || isAdminUnlocked

    var wgConfig by remember(settings.wireGuardConfigRaw) { mutableStateOf(settings.wireGuardConfigRaw) }
    var vpnHost by remember(settings.vpnHost) { mutableStateOf(settings.vpnHost) }
    var wgGw by remember(settings.wgGatewayIp) { mutableStateOf(settings.wgGatewayIp) }
    var allowManualStop by remember(settings.allowManualStop) { mutableStateOf(settings.allowManualStop) }
    var disallowSafeBoot by remember(settings.disallowSafeBoot) { mutableStateOf(settings.disallowSafeBoot) }
    var timeoutMinutes by remember(settings.captiveTimeoutSeconds) {
        mutableFloatStateOf((settings.clampedCaptiveTimeoutSeconds / 60f).coerceIn(1f, 60f))
    }
    var trustedSsids by remember(settings.trustedSsidsRaw) { mutableStateOf(settings.trustedSsidsRaw) }
    var savedFeedback by remember { mutableStateOf<String?>(null) }

    val importedSavedText = stringResource(R.string.hint_config_imported_saved)
    val savedText = stringResource(R.string.hint_config_saved)

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { rawText ->
                val sanitized = WireGuardTunnelController.sanitizeConfig(rawText)
                wgConfig = sanitized
                if (editable) {
                    onSaveSettings(
                        settings.copy(
                            wireGuardConfigRaw = sanitized,
                            vpnHost = vpnHost.trim(),
                            wgGatewayIp = wgGw.trim(),
                            allowManualStop = allowManualStop,
                            disallowSafeBoot = disallowSafeBoot,
                            captiveTimeoutSeconds = timeoutMinutes.roundToInt() * 60,
                            trustedSsidsRaw = trustedSsids
                        )
                    )
                    savedFeedback = importedSavedText
                }
            }
        }
    }

    val configValidation = remember(wgConfig) {
        if (wgConfig.isBlank()) null else validateConfig(wgConfig)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Admin lock banner
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (editable) MaterialTheme.colorScheme.surfaceVariant else ext.warningContainer
                ),
                border = BorderStroke(
                    1.dp,
                    if (editable) ext.cardBorder else ext.warning.copy(alpha = 0.3f)
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (editable) Icons.Default.LockOpen else Icons.Default.Lock,
                        contentDescription = null,
                        tint = if (editable) ext.accent else ext.warning,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = when {
                            !hasAdminPin -> stringResource(R.string.hint_no_pin)
                            isAdminUnlocked -> stringResource(R.string.hint_pin_unlocked)
                            else -> stringResource(R.string.hint_pin_locked)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (editable) MaterialTheme.colorScheme.onSurface else ext.onWarningContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (hasAdminPin) {
                        if (isAdminUnlocked) {
                            SingleLineOutlinedButton(
                                text = stringResource(R.string.btn_lock),
                                onClick = onLock
                            )
                        } else {
                            SingleLineButton(
                                text = stringResource(R.string.btn_unlock),
                                onClick = onRequestUnlock
                            )
                        }
                    }
                }
            }

            if (hasManagedRestrictions) {
                Text(
                    text = stringResource(R.string.hint_managed_config),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.accent
                )
            }

            SectionCard(
                title = stringResource(R.string.section_wg_config),
                icon = Icons.Default.VpnKey
            ) {
                SingleLineOutlinedButton(
                    text = stringResource(R.string.btn_import_conf),
                    icon = Icons.Default.FileOpen,
                    enabled = editable,
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = wgConfig,
                    onValueChange = { wgConfig = it; savedFeedback = null },
                    enabled = editable,
                    minLines = 6,
                    maxLines = 12,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    placeholder = { Text("[Interface]\nPrivateKey = ...\nAddress = ...\nDNS = ...\n\n[Peer]\nPublicKey = ...\nEndpoint = ...\nAllowedIPs = 0.0.0.0/0, ::/0") },
                    modifier = Modifier.fillMaxWidth()
                )
                configValidation?.let { result ->
                    if (result.isSuccess) {
                        StatusPill(
                            text = stringResource(R.string.hint_config_valid),
                            backgroundColor = ext.successContainer,
                            textColor = ext.success
                        )
                    } else {
                        Text(
                            text = stringResource(
                                R.string.hint_config_invalid,
                                result.exceptionOrNull()?.message ?: "error"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.danger
                        )
                    }
                }
            }

            SectionCard(
                title = stringResource(R.string.section_business_rules),
                icon = Icons.Default.Policy
            ) {
                OutlinedTextField(
                    value = vpnHost,
                    onValueChange = { vpnHost = it; savedFeedback = null },
                    enabled = editable,
                    singleLine = true,
                    label = { Text(stringResource(R.string.hint_vpn_host)) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = wgGw,
                    onValueChange = { wgGw = it; savedFeedback = null },
                    enabled = editable,
                    singleLine = true,
                    label = { Text(stringResource(R.string.hint_wg_gw)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.hint_allow_manual_stop),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = allowManualStop,
                        enabled = editable,
                        onCheckedChange = { allowManualStop = it; savedFeedback = null }
                    )
                }
                if (isDeviceOwnerFlavor) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.hint_disallow_safe_boot),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = disallowSafeBoot,
                            enabled = editable,
                            onCheckedChange = { disallowSafeBoot = it; savedFeedback = null }
                        )
                    }
                }
                Column {
                    Text(
                        text = stringResource(R.string.hint_captive_timeout, timeoutMinutes.roundToInt()),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    Slider(
                        value = timeoutMinutes,
                        onValueChange = { timeoutMinutes = it; savedFeedback = null },
                        valueRange = 1f..60f,
                        enabled = editable
                    )
                }
            }

            SectionCard(
                title = stringResource(R.string.section_trusted_ssids),
                icon = Icons.Default.Wifi
            ) {
                OutlinedTextField(
                    value = trustedSsids,
                    onValueChange = { trustedSsids = it; savedFeedback = null },
                    enabled = editable,
                    minLines = 3,
                    maxLines = 7,
                    placeholder = { Text(stringResource(R.string.hint_trusted_ssids)) },
                    modifier = Modifier.fillMaxWidth()
                )
                SingleLineOutlinedButton(
                    text = if (currentSsid.isNotBlank()) {
                        "${stringResource(R.string.btn_add_current_ssid)} ($currentSsid)"
                    } else {
                        stringResource(R.string.btn_add_current_ssid)
                    },
                    icon = Icons.Default.Add,
                    enabled = editable && currentSsid.isNotBlank(),
                    onClick = {
                        val existing = trustedSsids.lineSequence().map { it.trim() }.toSet()
                        if (currentSsid !in existing) {
                            trustedSsids = if (trustedSsids.isBlank()) {
                                currentSsid
                            } else {
                                trustedSsids.trimEnd() + "\n" + currentSsid
                            }
                            savedFeedback = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (!hasLocationPermission && trustedSsids.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.hint_location_needed_for_ssid),
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.warning
                    )
                    SingleLineOutlinedButton(
                        text = stringResource(R.string.btn_enable_location_for_ssid),
                        onClick = onRequestLocationPermission,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
        }

        // Sticky Save bar always visible at the bottom of the Config tab
        Surface(
            color = ext.navBarSurface,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, ext.cardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SingleLineButton(
                    text = stringResource(R.string.btn_save),
                    icon = Icons.Default.Save,
                    enabled = editable,
                    onClick = {
                        val sanitized = WireGuardTunnelController.sanitizeConfig(wgConfig)
                        wgConfig = sanitized
                        onSaveSettings(
                            settings.copy(
                                wireGuardConfigRaw = sanitized,
                                vpnHost = vpnHost.trim(),
                                wgGatewayIp = wgGw.trim(),
                                allowManualStop = allowManualStop,
                                disallowSafeBoot = disallowSafeBoot,
                                captiveTimeoutSeconds = timeoutMinutes.roundToInt() * 60,
                                trustedSsidsRaw = trustedSsids
                            )
                        )
                        savedFeedback = savedText
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                savedFeedback?.let { msg ->
                    Text(text = msg, color = ext.success, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadOnlyConfigSummary(
    settings: CaptiveGuardSettings,
    hasManagedRestrictions: Boolean
) {
    val ext = CaptiveGuardThemeTokens.colors
    val endpoint = remember(settings.wireGuardConfigRaw) {
        extractConfField(settings.wireGuardConfigRaw, "Endpoint")
    }
    val address = remember(settings.wireGuardConfigRaw) {
        extractConfField(settings.wireGuardConfigRaw, "Address")
    }
    val dns = remember(settings.wireGuardConfigRaw) {
        extractConfField(settings.wireGuardConfigRaw, "DNS")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = ext.warningContainer),
            border = BorderStroke(1.dp, ext.warning.copy(alpha = 0.3f)),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = ext.warning)
                Text(
                    text = stringResource(R.string.label_readonly_banner),
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.onWarningContainer
                )
            }
        }

        if (hasManagedRestrictions) {
            Text(
                text = stringResource(R.string.hint_managed_config),
                style = MaterialTheme.typography.bodySmall,
                color = ext.accent
            )
        }

        SectionCard(
            title = stringResource(R.string.section_wg_config),
            icon = Icons.Default.VpnKey,
            trailing = {
                StatusPill(
                    text = stringResource(R.string.status_locked),
                    backgroundColor = ext.accentContainer,
                    textColor = ext.accent,
                    icon = Icons.Default.Lock
                )
            }
        ) {
            KeyValueRow(
                stringResource(R.string.section_wg_config),
                if (settings.wireGuardConfigRaw.isNotBlank()) {
                    stringResource(R.string.label_wg_configured)
                } else {
                    "-"
                }
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(stringResource(R.string.label_wg_endpoint), endpoint.ifEmpty { "-" }, monospace = true)
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(stringResource(R.string.label_wg_ip), address.ifEmpty { "-" }, monospace = true)
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(stringResource(R.string.label_wg_dns), dns.ifEmpty { "-" }, monospace = true)
        }

        SectionCard(
            title = stringResource(R.string.section_business_rules),
            icon = Icons.Default.Policy
        ) {
            KeyValueRow("VPN_HOST", settings.vpnHost.ifEmpty { "-" }, monospace = true)
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow("WG_GW", settings.wgGatewayIp.ifEmpty { "-" }, monospace = true)
            HorizontalDivider(color = ext.dividerSoft)
            BooleanStatusRow("ALLOW_MANUAL_STOP", settings.allowManualStop, "1", "0")
            HorizontalDivider(color = ext.dividerSoft)
            BooleanStatusRow(stringResource(R.string.do_safe_boot), settings.disallowSafeBoot)
            HorizontalDivider(color = ext.dividerSoft)
            BooleanStatusRow(stringResource(R.string.do_disallow_modify_accounts), settings.disallowModifyAccounts)
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.hint_captive_timeout, settings.clampedCaptiveTimeoutSeconds / 60),
                "${settings.clampedCaptiveTimeoutSeconds}s",
                monospace = true
            )
        }

        SectionCard(
            title = stringResource(R.string.section_trusted_ssids),
            icon = Icons.Default.Wifi
        ) {
            if (settings.trustedSsids.isEmpty()) {
                Text(
                    text = "-",
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    settings.trustedSsids.forEach { ssid ->
                        StatusPill(
                            text = ssid,
                            backgroundColor = ext.accentContainer,
                            textColor = ext.onAccentContainer,
                            icon = Icons.Default.Wifi
                        )
                    }
                }
            }
        }
    }
}

private fun extractConfField(raw: String, key: String): String {
    if (raw.isBlank()) return ""
    val prefix = "${key.lowercase()}="
    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("#") || !trimmed.contains("=")) continue
        val idx = trimmed.indexOf('=')
        val k = trimmed.substring(0, idx).trim().lowercase()
        if ("$k=" == prefix) {
            return trimmed.substring(idx + 1).trim()
        }
    }
    return ""
}
