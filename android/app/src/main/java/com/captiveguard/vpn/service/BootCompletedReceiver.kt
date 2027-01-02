package com.captiveguard.vpn.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.captiveguard.vpn.BuildConfig
import com.captiveguard.vpn.CaptiveGuardApp
import com.captiveguard.vpn.data.EventCategory

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val app = context.applicationContext as? CaptiveGuardApp
            app?.eventLogStore?.add(EventCategory.VPN, "Boot/upgrade receiver triggered ($action)")
            if (BuildConfig.IS_DEVICE_OWNER_FLAVOR && app != null && app.deviceOwnerController.isDeviceOwner()) {
                app.deviceOwnerController.applyBaselinePolicies(
                    app.settingsRepository.settings.value,
                    hasSyncedAccount = app.settingsRepository.hasSyncedCloudConfig()
                )
            }
            if (BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
                AppGuardWorkScheduler.ensurePeriodicScheduled(context)
            }
            val started = runCatching {
                CaptiveGuardMonitorService.start(context, CaptiveGuardMonitorService.ACTION_BOOT_START)
            }.isSuccess
            if (!started && BuildConfig.IS_DEVICE_OWNER_FLAVOR) {
                AppGuardWorkScheduler.enqueueExpeditedCheck(context, action)
            }
        }
    }
}
