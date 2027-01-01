package com.captiveguard.vpn.appguard

import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.captiveguard.vpn.CaptiveGuardApp
import com.captiveguard.vpn.R
import com.captiveguard.vpn.admin.DeviceOwnerController
import com.captiveguard.vpn.data.EnforcementAction
import com.captiveguard.vpn.data.EventCategory
import com.captiveguard.vpn.data.EventLogStore
import com.captiveguard.vpn.data.RatingCacheStore
import com.captiveguard.vpn.data.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PendingUninstallPrompt(
    val packageName: String,
    val appLabel: String,
    val contentRating: String
)

interface AppEnforcer {
    fun isExemptPackage(packageName: String): Boolean
    fun getInstalledCandidatePackages(): List<Pair<String, String>>
    fun getAppLabel(packageName: String): String
    fun isPackageInstalled(packageName: String): Boolean = true
    fun cancelInstallSession(sessionId: Int, packageName: String, appLabel: String, contentRating: String): Boolean
    fun closeAndUninstall(packageName: String, appLabel: String, contentRating: String, reason: String)
    fun onPackageUninstalled(packageName: String) {}
}

class AppEnforcementManager(
    private val context: Context,
    private val deviceOwnerController: DeviceOwnerController,
    private val settingsRepository: SettingsRepository,
    private val ratingCache: RatingCacheStore,
    private val eventLogStore: EventLogStore
) : AppEnforcer {

    private val pm: PackageManager = context.packageManager
    private val am: ActivityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val notificationManager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val _pendingUninstallPrompts = MutableStateFlow<List<PendingUninstallPrompt>>(emptyList())
    val pendingUninstallPrompts: StateFlow<List<PendingUninstallPrompt>> = _pendingUninstallPrompts.asStateFlow()

    override fun isPackageInstalled(packageName: String): Boolean {
        return runCatching {
            pm.getApplicationInfo(packageName, 0)
            true
        }.getOrDefault(false)
    }

    fun enqueueUninstallPrompt(packageName: String, appLabel: String, contentRating: String) {
        if (packageName.isBlank() || !isPackageInstalled(packageName)) return
        _pendingUninstallPrompts.update { current ->
            if (current.any { it.packageName == packageName }) {
                current
            } else {
                current + PendingUninstallPrompt(packageName, appLabel, contentRating)
            }
        }
    }

    fun dequeueUninstallPrompt(packageName: String) {
        _pendingUninstallPrompts.update { current ->
            current.filterNot { it.packageName == packageName }
        }
    }

    override fun onPackageUninstalled(packageName: String) {
        dequeueUninstallPrompt(packageName)
        runCatching { notificationManager.cancel(packageName.hashCode()) }
    }

    override fun isExemptPackage(packageName: String): Boolean {
        if (packageName.isBlank()) return true
        if (packageName == context.packageName) return true
        if (packageName in ALWAYS_EXEMPT_PACKAGES) return true
        if (packageName in settingsRepository.settings.value.allowlistedPackages) return true

        val appInfo = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull() ?: return false
        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isUpdatedSystem = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        if (isSystem && !isUpdatedSystem) {
            return true
        }
        if (isSystem && CORE_SYSTEM_PREFIXES.any { packageName.startsWith(it) }) {
            return true
        }
        return false
    }

    override fun getInstalledCandidatePackages(): List<Pair<String, String>> {
        val apps = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        return apps
            .filter { !isExemptPackage(it.packageName) }
            .map { info ->
                val label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName)
                info.packageName to label
            }
            .sortedBy { it.second.lowercase() }
    }

    override fun getAppLabel(packageName: String): String {
        return runCatching {
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
    }

    override fun cancelInstallSession(
        sessionId: Int,
        packageName: String,
        appLabel: String,
        contentRating: String
    ): Boolean {
        val cancelled = try {
            pm.packageInstaller.abandonSession(sessionId)
            true
        } catch (_: SecurityException) {
            // Session owned by Google Play Store or another installer; coordinator keeps it
            // queued in pendingUninstallPackages so it is uninstalled the instant it completes.
            false
        } catch (_: Exception) {
            false
        }

        if (cancelled) {
            ratingCache.updateAction(packageName, EnforcementAction.CANCELLED_INSTALL)
            val msg = "Cancelled 18+ install session for $appLabel ($packageName) [$contentRating]"
            eventLogStore.add(EventCategory.APP_GUARD, msg)
            postAlertNotification(
                packageName.hashCode(),
                context.getString(R.string.notif_adult_install_cancelled_title),
                context.getString(R.string.notif_adult_install_cancelled_body, appLabel, contentRating)
            )
        } else {
            val msg = "Queued $appLabel ($packageName) [$contentRating] for immediate uninstall after install completes"
            eventLogStore.add(EventCategory.APP_GUARD, msg)
            postAlertNotification(
                packageName.hashCode(),
                context.getString(R.string.notif_adult_install_queued_title),
                context.getString(R.string.notif_adult_install_queued_body, appLabel, contentRating)
            )
        }
        return cancelled
    }

    override fun closeAndUninstall(
        packageName: String,
        appLabel: String,
        contentRating: String,
        reason: String
    ) {
        if (deviceOwnerController.isDeviceOwner()) {
            // Only push to Home when closing an active/new app, not while scanning from CaptiveGuard.
            if (reason != "installed-scan") {
                sendToHome()
            }
            // Suspend package first to force-kill and freeze immediately while keeping it
            // eligible for silent PackageInstaller.uninstall().
            val suspended = deviceOwnerController.forceCloseAndFreezeApp(packageName)
            eventLogStore.add(
                EventCategory.APP_GUARD,
                "Closing & silently uninstalling 18+ app $appLabel ($packageName) [$contentRating] (suspended=$suspended, reason=$reason)"
            )
            triggerSilentUninstall(packageName, appLabel, contentRating)
        } else {
            // Standard (non-Device-Owner) mode:
            // Avoid calling sendToHome() during installed-scan or newly-installed so we don't push
            // CaptiveGuard into the background and trigger Android 14/15 BAL blocks.
            if (reason.startsWith("foreground")) {
                if (!CaptiveGuardAccessibilityService.requestGoHome()) {
                    sendToHome()
                }
            }
            runCatching { am.killBackgroundProcesses(packageName) }
            ratingCache.updateAction(packageName, EnforcementAction.UNINSTALL_PROMPTED)
            eventLogStore.add(
                EventCategory.APP_GUARD,
                "Prompting uninstall of 18+ app $appLabel ($packageName) [$contentRating] (not Device Owner, reason=$reason)"
            )
            // Enqueue for sequential foreground prompting by MainActivity (avoids BAL blocks and overlapping dialogs).
            enqueueUninstallPrompt(packageName, appLabel, contentRating)

            // Also attach a tappable notification contentIntent so tapping the alert opens the
            // system uninstall dialog immediately even when CaptiveGuard is in the background.
            val deleteIntent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val contentIntent = PendingIntent.getActivity(
                context,
                packageName.hashCode(),
                deleteIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            postAlertNotification(
                packageName.hashCode(),
                context.getString(R.string.notif_adult_blocked_title),
                context.getString(R.string.notif_adult_blocked_prompt_body, appLabel, contentRating),
                contentIntent = contentIntent
            )
        }
    }

    private fun triggerSilentUninstall(packageName: String, appLabel: String, contentRating: String) {
        try {
            val callbackIntent = Intent(context, UninstallResultReceiver::class.java).apply {
                action = UninstallResultReceiver.ACTION_UNINSTALL_RESULT
                putExtra(UninstallResultReceiver.EXTRA_PACKAGE_NAME, packageName)
                putExtra(UninstallResultReceiver.EXTRA_APP_LABEL, appLabel)
                putExtra(UninstallResultReceiver.EXTRA_CONTENT_RATING, contentRating)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                packageName.hashCode(),
                callbackIntent,
                flags
            )
            pm.packageInstaller.uninstall(packageName, pendingIntent.intentSender)
        } catch (e: Exception) {
            eventLogStore.add(
                EventCategory.APP_GUARD,
                "Silent uninstall call failed for $packageName: ${e.message}; trying hide fallback"
            )
            val hidden = deviceOwnerController.hideAppFallback(packageName)
            if (hidden) {
                ratingCache.updateAction(packageName, EnforcementAction.HIDDEN_FALLBACK)
            }
        }
    }

    fun sendToHome() {
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(homeIntent)
        }
    }

    fun postAlertNotification(
        notificationId: Int,
        title: String,
        body: String,
        contentIntent: PendingIntent? = null
    ) {
        runCatching {
            val builder = NotificationCompat.Builder(context, CaptiveGuardApp.CHANNEL_SECURITY_ALERTS)
                .setSmallIcon(R.drawable.ic_shield_vpn)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
            if (contentIntent != null) {
                builder.setContentIntent(contentIntent)
            }
            notificationManager.notify(notificationId, builder.build())
        }
    }

    companion object {
        private val ALWAYS_EXEMPT_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.vending",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.android.phone",
            "com.android.launcher",
            "com.android.launcher3",
            "com.google.android.apps.nexuslauncher"
        )

        private val CORE_SYSTEM_PREFIXES = listOf(
            "com.android.internal.",
            "com.android.providers.",
            "com.google.android.providers.",
            "com.google.android.ext.",
            "com.google.android.overlay."
        )
    }
}
