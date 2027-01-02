package com.captiveguard.vpn.appguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.captiveguard.vpn.service.AppGuardWorkScheduler
import com.captiveguard.vpn.service.CaptiveGuardMonitorService

class PackageChangedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (pkg.isBlank()) return
        if (action == Intent.ACTION_PACKAGE_REMOVED &&
            intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        ) {
            return
        }
        if (CaptiveGuardMonitorService.isRunningInProcess) {
            return
        }
        if (action == Intent.ACTION_PACKAGE_ADDED || action == Intent.ACTION_PACKAGE_REPLACED) {
            val started = runCatching {
                CaptiveGuardMonitorService.startCheckPackage(context, pkg)
            }.isSuccess
            if (!started) {
                AppGuardWorkScheduler.enqueueExpeditedCheck(context, action)
            }
        }
    }
}
