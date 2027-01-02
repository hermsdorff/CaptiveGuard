package com.captiveguard.vpn

import com.captiveguard.vpn.data.ServiceHealthEvaluator
import com.captiveguard.vpn.data.ServiceHeartbeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceHeartbeatTest {

    @Test
    fun detectUnexpectedPreviousDeathHandlesFirstStartCleanStopAndUncleanKill() {
        assertFalse(ServiceHealthEvaluator.detectUnexpectedPreviousDeath(ServiceHeartbeat(), currentPid = 1001))

        val cleanStop = ServiceHeartbeat(
            lastStartEpochMs = 1_000L,
            lastDestroyEpochMs = 2_000L,
            lastProcessPid = 1000
        )
        assertFalse(ServiceHealthEvaluator.detectUnexpectedPreviousDeath(cleanStop, currentPid = 1001))

        val uncleanKill = ServiceHeartbeat(
            lastStartEpochMs = 3_000L,
            lastDestroyEpochMs = 2_000L,
            lastProcessPid = 1000
        )
        assertTrue(ServiceHealthEvaluator.detectUnexpectedPreviousDeath(uncleanKill, currentPid = 1001))

        assertFalse(ServiceHealthEvaluator.detectUnexpectedPreviousDeath(uncleanKill, currentPid = 1000))
    }

    @Test
    fun applyStartTracksUnexpectedRestartsAndPreservesLastScan() {
        val uncleanPrevious = ServiceHeartbeat(
            lastStartEpochMs = 10_000L,
            lastStartReason = "onCreate",
            lastHeartbeatEpochMs = 15_000L,
            lastScanEpochMs = 12_345L,
            lastDestroyEpochMs = 5_000L,
            lastProcessPid = 42,
            unexpectedRestartCount = 1,
            lastUnexpectedDeathDetectedEpochMs = 9_000L
        )
        val (recovered, wasUnexpected) = ServiceHealthEvaluator.applyStart(
            previous = uncleanPrevious,
            nowEpochMs = 20_000L,
            currentPid = 99,
            reason = "onCreate"
        )
        assertTrue(wasUnexpected)
        assertEquals(2, recovered.unexpectedRestartCount)
        assertEquals(20_000L, recovered.lastUnexpectedDeathDetectedEpochMs)
        assertEquals(12_345L, recovered.lastScanEpochMs)
        assertEquals(20_000L, recovered.lastStartEpochMs)
        assertEquals(99, recovered.lastProcessPid)

        val cleanPrevious = recovered.copy(lastDestroyEpochMs = 25_000L)
        val (normalRestart, wasUnexpectedAfterClean) = ServiceHealthEvaluator.applyStart(
            previous = cleanPrevious,
            nowEpochMs = 30_000L,
            currentPid = 105,
            reason = "ACTION_BOOT_START"
        )
        assertFalse(wasUnexpectedAfterClean)
        assertEquals(2, normalRestart.unexpectedRestartCount)
        assertEquals(20_000L, normalRestart.lastUnexpectedDeathDetectedEpochMs)
        assertEquals("ACTION_BOOT_START", normalRestart.lastStartReason)
    }

    @Test
    fun isServiceAliveRequiresRunningFlagAndFreshHeartbeat() {
        val hb = ServiceHeartbeat(lastHeartbeatEpochMs = 100_000L)

        assertTrue(
            ServiceHealthEvaluator.isServiceAlive(
                heartbeat = hb,
                serviceRunningInProcess = true,
                nowEpochMs = 150_000L,
                staleThresholdMs = 90_000L
            )
        )
        assertFalse(
            ServiceHealthEvaluator.isServiceAlive(
                heartbeat = hb,
                serviceRunningInProcess = false,
                nowEpochMs = 150_000L,
                staleThresholdMs = 90_000L
            )
        )
        assertFalse(
            ServiceHealthEvaluator.isServiceAlive(
                heartbeat = hb,
                serviceRunningInProcess = true,
                nowEpochMs = 200_000L,
                staleThresholdMs = 90_000L
            )
        )
    }

    @Test
    fun defaultStaleThresholdToleratesIdle60sWatchdogInterval() {
        assertEquals(180_000L, ServiceHealthEvaluator.DEFAULT_STALE_THRESHOLD_MS)
        val hb = ServiceHeartbeat(lastHeartbeatEpochMs = 100_000L)

        assertTrue(
            ServiceHealthEvaluator.isServiceAlive(
                heartbeat = hb,
                serviceRunningInProcess = true,
                nowEpochMs = 160_000L
            )
        )
        assertTrue(
            ServiceHealthEvaluator.isServiceAlive(
                heartbeat = hb,
                serviceRunningInProcess = true,
                nowEpochMs = 220_000L
            )
        )
        assertFalse(
            ServiceHealthEvaluator.isServiceAlive(
                heartbeat = hb,
                serviceRunningInProcess = true,
                nowEpochMs = 281_000L
            )
        )
    }
}
