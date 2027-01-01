package com.captiveguard.vpn.appguard

import com.captiveguard.vpn.data.CachedAppRating
import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.data.EnforcementAction
import com.captiveguard.vpn.data.EventCategory
import com.captiveguard.vpn.data.EventLogStore
import com.captiveguard.vpn.data.RatingCacheStore
import com.captiveguard.vpn.data.RatingStatus
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap

class AppGuardCoordinator(
    private val lookup: PlayStoreRatingLookup,
    private val enforcer: AppEnforcer,
    private val cache: RatingCacheStore,
    private val eventLogStore: EventLogStore,
    private val settingsProvider: () -> CaptiveGuardSettings,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onScanStateChanged: (scanning: Boolean, lastScanEpochMs: Long) -> Unit = { _, _ -> }
) {
    private val scanMutex = Mutex()
    private val pendingUninstallPackages = ConcurrentHashMap.newKeySet<String>()
    private val lastForegroundCheckMs = ConcurrentHashMap<String, Long>()
    private val inFlightPackages = ConcurrentHashMap.newKeySet<String>()

    fun isPendingUninstall(packageName: String): Boolean = pendingUninstallPackages.contains(packageName)

    /**
     * Scans all non-exempt installed apps, refreshing expired or missing Play Store entries.
     */
    suspend fun scanAllInstalledApps(forceRefresh: Boolean = false) {
        val settings = settingsProvider()
        if (!settings.adultAppGuardEnabled) return
        if (!scanMutex.tryLock()) return

        onScanStateChanged(true, 0L)
        try {
            val stalePackages = cache.entries.value.keys.filter { !enforcer.isPackageInstalled(it) }
            for (stalePkg in stalePackages) {
                onPackageRemoved(stalePkg)
            }
            val candidates = enforcer.getInstalledCandidatePackages()
            eventLogStore.add(
                EventCategory.APP_GUARD,
                "Scanning ${candidates.size} installed apps (forceRefresh=$forceRefresh)..."
            )
            var blockedCount = 0
            for ((pkg, label) in candidates) {
                if (!settingsProvider().adultAppGuardEnabled) break
                val isAdult = evaluatePackage(
                    packageName = pkg,
                    appLabel = label,
                    forceRefresh = forceRefresh
                )
                if (isAdult) {
                    blockedCount += 1
                    val rating = cache.get(pkg)?.contentRating ?: "18+"
                    enforcer.closeAndUninstall(pkg, label, rating, reason = "installed-scan")
                }
            }
            val finishedAt = clockMs()
            eventLogStore.add(
                EventCategory.APP_GUARD,
                "Scan completed: checked ${candidates.size} apps, found $blockedCount adult (18+)"
            )
            onScanStateChanged(false, finishedAt)
        } finally {
            scanMutex.unlock()
        }
    }

    /**
     * Called instantaneously when a foreground/open app is detected via AccessibilityService
     * or UsageStats polling.
     */
    suspend fun onForegroundPackageDetected(packageName: String) {
        val settings = settingsProvider()
        if (!settings.adultAppGuardEnabled) return
        if (enforcer.isExemptPackage(packageName)) return

        val now = clockMs()
        val cached = cache.get(packageName)
        if (cached != null &&
            cached.status == RatingStatus.ADULT_18_PLUS &&
            cached.ruleVersion >= CachedAppRating.CURRENT_RULE_VERSION
        ) {
            // Immediately block any known 18+ app without waiting for network!
            enforcer.closeAndUninstall(
                packageName = packageName,
                appLabel = cached.appLabel,
                contentRating = cached.contentRating.ifBlank { "18+" },
                reason = "foreground-cached"
            )
            return
        }

        // Throttle repeated network checks for the same foreground app.
        val lastCheck = lastForegroundCheckMs[packageName] ?: 0L
        if (now - lastCheck < FOREGROUND_THROTTLE_MS && cached != null && !cached.isExpired(now)) {
            return
        }
        lastForegroundCheckMs[packageName] = now

        if (cached != null && !cached.isExpired(now) && cached.status != RatingStatus.ERROR) {
            return
        }

        if (!inFlightPackages.add(packageName)) return
        try {
            val label = enforcer.getAppLabel(packageName)
            val isAdult = evaluatePackage(packageName, label, forceRefresh = false)
            if (isAdult) {
                val rating = cache.get(packageName)?.contentRating ?: "18+"
                enforcer.closeAndUninstall(packageName, label, rating, reason = "foreground-live")
            }
        } finally {
            inFlightPackages.remove(packageName)
        }
    }

    /**
     * Called when `PackageInstaller.SessionCallback` reports an active install session.
     * If classified 18+, attempts immediate cancellation AND queues the package for
     * uninstall on completion in case the installer ignores `abandonSession`.
     */
    suspend fun onInstallSessionDetected(sessionId: Int, packageName: String) {
        val settings = settingsProvider()
        if (!settings.adultAppGuardEnabled) return
        if (packageName.isBlank() || enforcer.isExemptPackage(packageName)) return

        val label = enforcer.getAppLabel(packageName)
        val isAdult = evaluatePackage(packageName, label, forceRefresh = false)
        if (isAdult) {
            pendingUninstallPackages.add(packageName)
            val rating = cache.get(packageName)?.contentRating ?: "18+"
            enforcer.cancelInstallSession(sessionId, packageName, label, rating)
        }
    }

    /**
     * Called when `ACTION_PACKAGE_ADDED` / `ACTION_PACKAGE_REPLACED` or session finished fires.
     */
    suspend fun onPackageAddedOrFinished(packageName: String) {
        val settings = settingsProvider()
        if (!settings.adultAppGuardEnabled) return
        if (packageName.isBlank() || enforcer.isExemptPackage(packageName)) return

        val label = enforcer.getAppLabel(packageName)
        if (pendingUninstallPackages.remove(packageName)) {
            val rating = cache.get(packageName)?.contentRating ?: "18+"
            enforcer.closeAndUninstall(packageName, label, rating, reason = "pending-after-install")
            return
        }

        val isAdult = evaluatePackage(packageName, label, forceRefresh = true)
        if (isAdult) {
            val rating = cache.get(packageName)?.contentRating ?: "18+"
            enforcer.closeAndUninstall(packageName, label, rating, reason = "newly-installed")
        }
    }

    /**
     * Called when a package is uninstalled (either silently or via user confirmation).
     */
    fun onPackageRemoved(packageName: String) {
        if (packageName.isBlank()) return
        pendingUninstallPackages.remove(packageName)
        cache.remove(packageName)
        enforcer.onPackageUninstalled(packageName)
    }

    private suspend fun evaluatePackage(
        packageName: String,
        appLabel: String,
        forceRefresh: Boolean
    ): Boolean {
        val settings = settingsProvider()
        val now = clockMs()
        val existing = cache.get(packageName)
        if (!forceRefresh && existing != null && !existing.isExpired(now)) {
            return existing.status == RatingStatus.ADULT_18_PLUS
        }

        val result = lookup.lookup(
            packageName = packageName,
            language = settings.playStoreLanguage,
            country = settings.playStoreCountry,
            blockMature17Plus = settings.blockMature17Plus
        )

        val updated = CachedAppRating(
            packageName = packageName,
            appLabel = appLabel,
            contentRating = result.contentRating,
            isAdult18Plus = result.isAdult18Plus,
            status = result.status,
            checkedAtEpochMs = now,
            lastAction = existing?.lastAction ?: EnforcementAction.NONE,
            applicationCategory = result.applicationCategory,
            contentDescriptors = result.contentDescriptors,
            ruleVersion = CachedAppRating.CURRENT_RULE_VERSION
        )
        cache.put(updated)
        if (!result.isAdult18Plus &&
            PlayStoreRatingParser.isAdult18Plus(result.contentRating, settings.blockMature17Plus)
        ) {
            eventLogStore.add(
                EventCategory.APP_GUARD,
                "Allowed non-erotic 18+ app $appLabel ($packageName) " +
                    "[cat=${result.applicationCategory.ifBlank { "-" }}, " +
                    "rating=${result.contentRating}, " +
                    "desc=${result.contentDescriptors.ifBlank { "none" }}]"
            )
        }
        return result.status == RatingStatus.ADULT_18_PLUS
    }

    companion object {
        const val FOREGROUND_THROTTLE_MS = 15_000L
    }
}
