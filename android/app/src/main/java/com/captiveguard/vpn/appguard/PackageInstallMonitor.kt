package com.captiveguard.vpn.appguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Monitors both in-progress `PackageInstaller` sessions (to cancel 18+ installs early)
 * and completed package installs (`ACTION_PACKAGE_ADDED` / `ACTION_PACKAGE_REPLACED`).
 */
class PackageInstallMonitor(
    private val context: Context,
    private val coordinator: AppGuardCoordinator,
    private val scope: CoroutineScope
) {
    private val packageInstaller: PackageInstaller = context.packageManager.packageInstaller
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private val sessionCallback = object : PackageInstaller.SessionCallback() {
        override fun onCreated(sessionId: Int) = inspectSession(sessionId)
        override fun onBadgingChanged(sessionId: Int) = inspectSession(sessionId)
        override fun onActiveChanged(sessionId: Int, active: Boolean) {
            if (active) inspectSession(sessionId)
        }
        override fun onProgressChanged(sessionId: Int, progress: Float) = inspectSession(sessionId)
        override fun onFinished(sessionId: Int, success: Boolean) {
            if (!success) return
            val info = runCatching { packageInstaller.getSessionInfo(sessionId) }.getOrNull()
            val pkg = info?.appPackageName ?: return
            scope.launch {
                coordinator.onPackageAddedOrFinished(pkg)
            }
        }
    }

    private val packageAddedReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val pkg = intent.data?.schemeSpecificPart ?: return
            when (action) {
                Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REPLACED -> {
                    scope.launch {
                        coordinator.onPackageAddedOrFinished(pkg)
                    }
                }
                Intent.ACTION_PACKAGE_REMOVED -> {
                    if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                    scope.launch {
                        coordinator.onPackageRemoved(pkg)
                    }
                }
            }
        }
    }

    fun start() {
        if (registered) return
        runCatching {
            packageInstaller.registerSessionCallback(sessionCallback, mainHandler)
            // Check any sessions that were already active before the service started.
            packageInstaller.allSessions.forEach { info ->
                val pkg = info.appPackageName
                if (!pkg.isNullOrBlank()) {
                    scope.launch { coordinator.onInstallSessionDetected(info.sessionId, pkg) }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(
            context,
            packageAddedReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        registered = true
    }

    fun stop() {
        if (!registered) return
        runCatching { packageInstaller.unregisterSessionCallback(sessionCallback) }
        runCatching { context.unregisterReceiver(packageAddedReceiver) }
        registered = false
    }

    private fun inspectSession(sessionId: Int) {
        val info = runCatching { packageInstaller.getSessionInfo(sessionId) }.getOrNull() ?: return
        val pkg = info.appPackageName ?: return
        scope.launch {
            coordinator.onInstallSessionDetected(sessionId, pkg)
        }
    }
}
