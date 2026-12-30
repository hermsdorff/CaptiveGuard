package com.captiveguard.vpn

import com.captiveguard.vpn.appguard.AppEnforcer
import com.captiveguard.vpn.appguard.AppGuardCoordinator
import com.captiveguard.vpn.appguard.PlayStoreRatingLookup
import com.captiveguard.vpn.appguard.RatingLookupResult
import com.captiveguard.vpn.data.CachedAppRating
import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.data.EnforcementAction
import com.captiveguard.vpn.data.EventLogStore
import com.captiveguard.vpn.data.RatingCacheStore
import com.captiveguard.vpn.data.RatingStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppGuardCoordinatorTest {

    private class FakeCache : RatingCacheStore {
        private val _entries = MutableStateFlow<Map<String, CachedAppRating>>(emptyMap())
        override val entries: StateFlow<Map<String, CachedAppRating>> = _entries
        override fun get(packageName: String): CachedAppRating? = _entries.value[packageName]
        override fun put(rating: CachedAppRating) {
            _entries.value = _entries.value.toMutableMap().apply { put(rating.packageName, rating) }
        }
        override fun updateAction(packageName: String, action: EnforcementAction) {
            val existing = _entries.value[packageName] ?: return
            put(existing.copy(lastAction = action))
        }
        override fun clear() {
            _entries.value = emptyMap()
        }
    }

    private class FakeEnforcer(
        private val candidates: List<Pair<String, String>>,
        private val exempt: Set<String> = emptySet()
    ) : AppEnforcer {
        val uninstalled = mutableListOf<Pair<String, String>>() // pkg to reason
        val cancelledSessions = mutableListOf<Pair<Int, String>>() // sessionId to pkg

        override fun isExemptPackage(packageName: String): Boolean = packageName in exempt
        override fun getInstalledCandidatePackages(): List<Pair<String, String>> =
            candidates.filter { it.first !in exempt }
        override fun getAppLabel(packageName: String): String =
            candidates.firstOrNull { it.first == packageName }?.second ?: packageName
        override fun cancelInstallSession(
            sessionId: Int,
            packageName: String,
            appLabel: String,
            contentRating: String
        ): Boolean {
            cancelledSessions.add(sessionId to packageName)
            return false // Simulate Play Store owning the session
        }
        override fun closeAndUninstall(
            packageName: String,
            appLabel: String,
            contentRating: String,
            reason: String
        ) {
            uninstalled.add(packageName to reason)
        }
    }

    private class FakeLookup(private val ratings: Map<String, RatingLookupResult>) : PlayStoreRatingLookup {
        override suspend fun lookup(
            packageName: String,
            language: String,
            country: String,
            blockMature17Plus: Boolean
        ): RatingLookupResult {
            return ratings[packageName] ?: RatingLookupResult(
                packageName, "", false, RatingStatus.NOT_ON_PLAY_STORE
            )
        }
    }

    private fun adultResult(pkg: String) = RatingLookupResult(
        pkg, "Classificação 18 anos", true, RatingStatus.ADULT_18_PLUS
    )

    private fun safeResult(pkg: String) = RatingLookupResult(
        pkg, "Livre", false, RatingStatus.SAFE
    )

    @Test
    fun scanInstalledAppsUninstallsOnlyNonExemptAdultApps() = runTest {
        val cache = FakeCache()
        val enforcer = FakeEnforcer(
            candidates = listOf(
                "com.example.adult" to "AdultApp",
                "com.example.safe" to "SafeApp",
                "com.example.allowed" to "AllowedAdult"
            ),
            exempt = setOf("com.example.allowed")
        )
        val lookup = FakeLookup(
            mapOf(
                "com.example.adult" to adultResult("com.example.adult"),
                "com.example.safe" to safeResult("com.example.safe"),
                "com.example.allowed" to adultResult("com.example.allowed")
            )
        )
        val coordinator = AppGuardCoordinator(
            lookup = lookup,
            enforcer = enforcer,
            cache = cache,
            eventLogStore = EventLogStore(),
            settingsProvider = { CaptiveGuardSettings(adultAppGuardEnabled = true) },
            clockMs = { 1000L }
        )

        coordinator.scanAllInstalledApps(forceRefresh = true)
        assertEquals(listOf("com.example.adult" to "installed-scan"), enforcer.uninstalled)
    }

    @Test
    fun foregroundAdultAppTriggersImmediateCloseAndUninstall() = runTest {
        val cache = FakeCache()
        val enforcer = FakeEnforcer(candidates = listOf("com.example.dating" to "Dating"))
        val lookup = FakeLookup(mapOf("com.example.dating" to adultResult("com.example.dating")))
        val coordinator = AppGuardCoordinator(
            lookup = lookup,
            enforcer = enforcer,
            cache = cache,
            eventLogStore = EventLogStore(),
            settingsProvider = { CaptiveGuardSettings(adultAppGuardEnabled = true) },
            clockMs = { 5000L }
        )

        coordinator.onForegroundPackageDetected("com.example.dating")
        assertEquals(listOf("com.example.dating" to "foreground-live"), enforcer.uninstalled)

        // Second open hits cached ADULT_18_PLUS immediately
        coordinator.onForegroundPackageDetected("com.example.dating")
        assertEquals(listOf("com.example.dating" to "foreground-live", "com.example.dating" to "foreground-cached"), enforcer.uninstalled)
    }

    @Test
    fun installSessionCancelsAndQueuesUninstallWhenCompleted() = runTest {
        val cache = FakeCache()
        val enforcer = FakeEnforcer(candidates = listOf("com.example.casino" to "Casino18"))
        val lookup = FakeLookup(mapOf("com.example.casino" to adultResult("com.example.casino")))
        val coordinator = AppGuardCoordinator(
            lookup = lookup,
            enforcer = enforcer,
            cache = cache,
            eventLogStore = EventLogStore(),
            settingsProvider = { CaptiveGuardSettings(adultAppGuardEnabled = true) },
            clockMs = { 10_000L }
        )

        coordinator.onInstallSessionDetected(sessionId = 42, packageName = "com.example.casino")
        assertEquals(listOf(42 to "com.example.casino"), enforcer.cancelledSessions)
        assertTrue(coordinator.isPendingUninstall("com.example.casino"))

        coordinator.onPackageAddedOrFinished("com.example.casino")
        assertFalse(coordinator.isPendingUninstall("com.example.casino"))
        assertEquals(listOf("com.example.casino" to "pending-after-install"), enforcer.uninstalled)
    }
}
