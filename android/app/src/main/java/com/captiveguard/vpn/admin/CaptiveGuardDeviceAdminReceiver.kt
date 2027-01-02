package com.captiveguard.vpn.admin

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.captiveguard.vpn.CaptiveGuardApp
import com.captiveguard.vpn.data.EventCategory
import com.captiveguard.vpn.service.CaptiveGuardMonitorService

class CaptiveGuardDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        val app = context.applicationContext as? CaptiveGuardApp ?: return
        runCatching {
            app.eventLogStore.add(EventCategory.DEVICE_OWNER, "Device Admin enabled")
            app.deviceOwnerController.applyBaselinePolicies(
                app.settingsRepository.settings.value,
                hasSyncedAccount = app.settingsRepository.hasSyncedCloudConfig()
            )
            if (ProvisioningBootstrap.isDeviceProvisioned(context)) {
                runCatching { CaptiveGuardMonitorService.start(context) }
            }
        }
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        ProvisioningBootstrap.completeProvisioning(
            context = context,
            intent = intent,
            source = "PROFILE_PROVISIONING_COMPLETE"
        )
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        val app = context.applicationContext as? CaptiveGuardApp ?: return
        app.eventLogStore.add(EventCategory.DEVICE_OWNER, "Device Admin disabled")
    }

    companion object {
        fun getComponentName(context: Context): ComponentName {
            return ComponentName(context.applicationContext, CaptiveGuardDeviceAdminReceiver::class.java)
        }
    }
}
