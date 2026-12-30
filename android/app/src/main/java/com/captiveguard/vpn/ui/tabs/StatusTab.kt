package com.captiveguard.vpn.ui.tabs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiProtectedSetup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.captiveguard.vpn.R
import com.captiveguard.vpn.data.RuntimeStatus
import com.captiveguard.vpn.ui.components.KeyValueRow
import com.captiveguard.vpn.ui.components.SectionCard
import com.captiveguard.vpn.ui.components.SingleLineButton
import com.captiveguard.vpn.ui.components.SingleLineOutlinedButton
import com.captiveguard.vpn.ui.components.StatusPill
import com.captiveguard.vpn.ui.theme.CaptiveGuardThemeTokens
import com.captiveguard.vpn.vpn.VpnPolicyState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatusTab(
    status: RuntimeStatus,
    hasWireGuardConfig: Boolean,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onIdentifyAccountClick: () -> Unit,
    onSyncCloudClick: () -> Unit
) {
    val ext = CaptiveGuardThemeTokens.colors

    val heroIcon = when (status.policyState) {
        VpnPolicyState.CONNECTED -> Icons.Default.VerifiedUser
        VpnPolicyState.ON_CORPORATE_NETWORK -> Icons.Default.Business
        VpnPolicyState.CAPTIVE_GRACE -> Icons.Default.WifiProtectedSetup
        VpnPolicyState.TRUSTED_FALLBACK -> Icons.Default.Wifi
        VpnPolicyState.KILLSWITCH_ENFORCED -> Icons.Default.GppBad
        VpnPolicyState.MANUAL_STOP, VpnPolicyState.NO_NETWORK -> Icons.Default.Shield
    }
    val heroTitle = when (status.policyState) {
        VpnPolicyState.CONNECTED -> stringResource(R.string.state_connected_title)
        VpnPolicyState.ON_CORPORATE_NETWORK -> stringResource(R.string.state_corporate_title)
        VpnPolicyState.CAPTIVE_GRACE -> stringResource(R.string.state_captive_title)
        VpnPolicyState.TRUSTED_FALLBACK -> stringResource(R.string.state_trusted_fallback_title)
        VpnPolicyState.MANUAL_STOP -> stringResource(R.string.state_manual_stop_title)
        VpnPolicyState.KILLSWITCH_ENFORCED -> stringResource(R.string.state_killswitch_title)
        VpnPolicyState.NO_NETWORK -> stringResource(R.string.state_no_network_title)
    }
    val (heroBg, heroAccent, heroOnContainer) = when (status.policyState) {
        VpnPolicyState.CONNECTED, VpnPolicyState.ON_CORPORATE_NETWORK ->
            Triple(ext.successContainer, ext.success, ext.onSuccessContainer)
        VpnPolicyState.CAPTIVE_GRACE ->
            Triple(ext.warningContainer, ext.warning, ext.onWarningContainer)
        VpnPolicyState.TRUSTED_FALLBACK ->
            Triple(ext.accentContainer, ext.accent, ext.onAccentContainer)
        VpnPolicyState.KILLSWITCH_ENFORCED ->
            Triple(ext.dangerContainer, ext.danger, ext.onDangerContainer)
        VpnPolicyState.MANUAL_STOP, VpnPolicyState.NO_NETWORK ->
            Triple(ext.neutralContainer, ext.onNeutralContainer, MaterialTheme.colorScheme.onSurface)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hero Protection Status Card
        Card(
            colors = CardDefaults.cardColors(containerColor = heroBg),
            border = BorderStroke(1.dp, heroAccent.copy(alpha = 0.25f)),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(heroAccent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = heroIcon,
                            contentDescription = null,
                            tint = heroAccent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = heroTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = heroOnContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (status.statusReason.isNotBlank()) {
                            Text(
                                text = status.statusReason,
                                style = MaterialTheme.typography.bodySmall,
                                color = heroOnContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                // Compact semantic pills
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (status.deviceOwnerStatus.isDeviceOwner) {
                        StatusPill(
                            text = stringResource(R.string.badge_do_active),
                            backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            textColor = ext.accent,
                            icon = Icons.Default.AdminPanelSettings
                        )
                    }
                    when {
                        status.isOnCorporateNetwork -> StatusPill(
                            text = stringResource(R.string.badge_corp),
                            backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            textColor = ext.success,
                            icon = Icons.Default.Business
                        )
                        status.isTrustedSsid -> StatusPill(
                            text = stringResource(R.string.badge_trusted),
                            backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            textColor = ext.accent,
                            icon = Icons.Default.Wifi
                        )
                        status.networkSnapshot.hasNetwork -> StatusPill(
                            text = stringResource(R.string.badge_untrusted),
                            backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            textColor = ext.warning,
                            icon = Icons.Default.Wifi
                        )
                    }
                    if (status.killSwitchActive) {
                        StatusPill(
                            text = stringResource(R.string.badge_killswitch),
                            backgroundColor = ext.danger,
                            textColor = Color.White,
                            icon = Icons.Default.Lock
                        )
                    }
                }

                // Captive portal progress bar when waiting
                if (status.policyState == VpnPolicyState.CAPTIVE_GRACE) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(
                                R.string.label_captive_banner,
                                status.captiveElapsedSeconds,
                                status.captiveTimeoutSeconds
                            ),
                            color = heroOnContainer,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        val progress = if (status.captiveTimeoutSeconds > 0) {
                            (status.captiveElapsedSeconds.toFloat() / status.captiveTimeoutSeconds.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        LinearProgressIndicator(
                            progress = { progress },
                            color = ext.danger,
                            trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                    }
                }

                // Smart single contextual action (avoids squished wrapped buttons)
                when {
                    !status.vpnTunnelUp -> {
                        SingleLineButton(
                            text = stringResource(R.string.btn_connect),
                            icon = Icons.Default.PlayArrow,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ext.success,
                                contentColor = Color.White
                            ),
                            onClick = onConnectClick,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    !status.manualStopLocked -> {
                        SingleLineButton(
                            text = stringResource(R.string.btn_disconnect),
                            icon = Icons.Default.Stop,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ext.danger,
                                contentColor = Color.White
                            ),
                            onClick = onDisconnectClick,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                tint = heroOnContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stringResource(R.string.label_manual_locked),
                                style = MaterialTheme.typography.bodySmall,
                                color = heroOnContainer,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // Empty WireGuard config warning
        if (!hasWireGuardConfig) {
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
                    Icon(Icons.Default.Warning, contentDescription = null, tint = ext.warning)
                    Text(
                        text = stringResource(R.string.label_no_wg_config),
                        color = ext.onWarningContainer,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Cloud Policy & Google Account SectionCard
        if (status.cloudConfigured || status.isPolicyReadOnly) {
            SectionCard(
                title = stringResource(R.string.section_cloud_sync),
                icon = Icons.Default.CloudSync
            ) {
                KeyValueRow(
                    stringResource(R.string.label_google_account),
                    status.detectedGoogleAccount.ifEmpty { stringResource(R.string.label_account_not_set) }
                )
                HorizontalDivider(color = ext.dividerSoft)
                KeyValueRow(
                    stringResource(R.string.label_last_sync),
                    if (status.lastCloudSyncEpochMs > 0L) {
                        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                            .format(Instant.ofEpochMilli(status.lastCloudSyncEpochMs).atZone(ZoneId.systemDefault()))
                    } else {
                        stringResource(R.string.label_never)
                    },
                    monospace = status.lastCloudSyncEpochMs > 0L
                )
                if (status.lastCloudSyncStatus.isNotBlank()) {
                    HorizontalDivider(color = ext.dividerSoft)
                    KeyValueRow(
                        stringResource(R.string.label_sync_status),
                        status.lastCloudSyncStatus
                    )
                }
                Spacer(Modifier.height(4.dp))
                if (status.detectedGoogleAccount.isEmpty()) {
                    SingleLineOutlinedButton(
                        text = stringResource(R.string.label_pick_account),
                        icon = Icons.Default.AccountCircle,
                        onClick = onIdentifyAccountClick,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (status.cloudConfigured) {
                    SingleLineButton(
                        text = if (status.isSyncingCloud) stringResource(R.string.hint_syncing)
                        else stringResource(R.string.btn_sync_now),
                        icon = Icons.Default.Sync,
                        enabled = !status.isSyncingCloud,
                        onClick = onSyncCloudClick,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Network & WireGuard parameters SectionCard
        SectionCard(
            title = stringResource(R.string.section_network_params),
            icon = Icons.Default.Wifi
        ) {
            KeyValueRow(
                stringResource(R.string.label_ssid),
                status.networkSnapshot.ssid.ifEmpty { stringResource(R.string.label_no_wifi) }
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_transport),
                status.networkSnapshot.transport.name
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_local_ip),
                status.networkSnapshot.localIpv4.ifEmpty { "-" },
                monospace = true
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_gateway),
                status.networkSnapshot.defaultGatewayIpv4.ifEmpty { "-" },
                monospace = true
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_public_ip),
                status.publicIpv4.ifEmpty { "-" },
                monospace = true
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_wg_ip),
                status.wgAddress.ifEmpty { "-" },
                monospace = true
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_wg_dns),
                status.wgDns.ifEmpty { "-" },
                monospace = true
            )
            HorizontalDivider(color = ext.dividerSoft)
            KeyValueRow(
                stringResource(R.string.label_handshake),
                if (status.lastHandshakeEpochMs > 0L) {
                    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                        .format(Instant.ofEpochMilli(status.lastHandshakeEpochMs).atZone(ZoneId.systemDefault()))
                } else {
                    stringResource(R.string.label_never)
                },
                monospace = status.lastHandshakeEpochMs > 0L
            )
        }
    }
}
