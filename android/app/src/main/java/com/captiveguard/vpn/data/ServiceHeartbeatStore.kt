package com.captiveguard.vpn.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ServiceHeartbeat(
    val lastStartEpochMs: Long = 0L,
    val lastStartReason: String = "",
    val lastHeartbeatEpochMs: Long = 0L,
    val lastScanEpochMs: Long = 0L,
    val lastDestroyEpochMs: Long = 0L,
    val lastProcessPid: Int = 0,
    val unexpectedRestartCount: Int = 0,
    val lastUnexpectedDeathDetectedEpochMs: Long = 0L
)

object ServiceHealthEvaluator {
    const val DEFAULT_STALE_THRESHOLD_MS = 180_000L

    fun detectUnexpectedPreviousDeath(previous: ServiceHeartbeat, currentPid: Int): Boolean {
        return previous.lastStartEpochMs > 0L &&
            previous.lastProcessPid != 0 &&
            previous.lastProcessPid != currentPid &&
            previous.lastDestroyEpochMs < previous.lastStartEpochMs
    }

    fun applyStart(
        previous: ServiceHeartbeat,
        nowEpochMs: Long,
        currentPid: Int,
        reason: String
    ): Pair<ServiceHeartbeat, Boolean> {
        val wasUnexpectedDeath = detectUnexpectedPreviousDeath(previous, currentPid)
        val updated = previous.copy(
            lastStartEpochMs = nowEpochMs,
            lastStartReason = reason,
            lastHeartbeatEpochMs = nowEpochMs,
            lastProcessPid = currentPid,
            unexpectedRestartCount = if (wasUnexpectedDeath) {
                previous.unexpectedRestartCount + 1
            } else {
                previous.unexpectedRestartCount
            },
            lastUnexpectedDeathDetectedEpochMs = if (wasUnexpectedDeath) {
                nowEpochMs
            } else {
                previous.lastUnexpectedDeathDetectedEpochMs
            }
        )
        return updated to wasUnexpectedDeath
    }

    fun isServiceAlive(
        heartbeat: ServiceHeartbeat,
        serviceRunningInProcess: Boolean,
        nowEpochMs: Long,
        staleThresholdMs: Long = DEFAULT_STALE_THRESHOLD_MS
    ): Boolean {
        return serviceRunningInProcess &&
            heartbeat.lastHeartbeatEpochMs > 0L &&
            (nowEpochMs - heartbeat.lastHeartbeatEpochMs) <= staleThresholdMs
    }
}

class ServiceHeartbeatStore(private val context: Context) {

    @Volatile
    private var lastPersistedHeartbeatMs: Long = 0L

    private val _heartbeat = MutableStateFlow(load())
    val heartbeat: StateFlow<ServiceHeartbeat> = _heartbeat.asStateFlow()

    private fun getPrefs(): SharedPreferences? {
        return runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()
    }

    private fun load(): ServiceHeartbeat {
        val prefs = getPrefs() ?: return ServiceHeartbeat()
        return runCatching {
            ServiceHeartbeat(
                lastStartEpochMs = prefs.getLong(KEY_LAST_START_MS, 0L),
                lastStartReason = prefs.getString(KEY_LAST_START_REASON, "") ?: "",
                lastHeartbeatEpochMs = prefs.getLong(KEY_LAST_HEARTBEAT_MS, 0L),
                lastScanEpochMs = prefs.getLong(KEY_LAST_SCAN_MS, 0L),
                lastDestroyEpochMs = prefs.getLong(KEY_LAST_DESTROY_MS, 0L),
                lastProcessPid = prefs.getInt(KEY_LAST_PID, 0),
                unexpectedRestartCount = prefs.getInt(KEY_UNEXPECTED_RESTARTS, 0),
                lastUnexpectedDeathDetectedEpochMs = prefs.getLong(KEY_LAST_UNEXPECTED_DEATH_MS, 0L)
            )
        }.getOrDefault(ServiceHeartbeat())
    }

    private fun persist(state: ServiceHeartbeat) {
        val prefs = getPrefs() ?: return
        runCatching {
            prefs.edit()
                .putLong(KEY_LAST_START_MS, state.lastStartEpochMs)
                .putString(KEY_LAST_START_REASON, state.lastStartReason)
                .putLong(KEY_LAST_HEARTBEAT_MS, state.lastHeartbeatEpochMs)
                .putLong(KEY_LAST_SCAN_MS, state.lastScanEpochMs)
                .putLong(KEY_LAST_DESTROY_MS, state.lastDestroyEpochMs)
                .putInt(KEY_LAST_PID, state.lastProcessPid)
                .putInt(KEY_UNEXPECTED_RESTARTS, state.unexpectedRestartCount)
                .putLong(KEY_LAST_UNEXPECTED_DEATH_MS, state.lastUnexpectedDeathDetectedEpochMs)
                .apply()
        }
    }

    @Synchronized
    fun recordServiceStart(
        pid: Int,
        reason: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        val (updated, wasUnexpectedDeath) = ServiceHealthEvaluator.applyStart(
            previous = _heartbeat.value,
            nowEpochMs = nowEpochMs,
            currentPid = pid,
            reason = reason
        )
        _heartbeat.value = updated
        lastPersistedHeartbeatMs = nowEpochMs
        persist(updated)
        return wasUnexpectedDeath
    }

    @Synchronized
    fun recordStartReason(
        reason: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ) {
        val updated = _heartbeat.value.copy(
            lastStartReason = reason,
            lastHeartbeatEpochMs = nowEpochMs
        )
        _heartbeat.value = updated
        lastPersistedHeartbeatMs = nowEpochMs
        persist(updated)
    }

    @Synchronized
    fun recordHeartbeat(nowEpochMs: Long = System.currentTimeMillis()) {
        val updated = _heartbeat.value.copy(lastHeartbeatEpochMs = nowEpochMs)
        _heartbeat.value = updated
        if (nowEpochMs - lastPersistedHeartbeatMs >= HEARTBEAT_PERSIST_INTERVAL_MS) {
            lastPersistedHeartbeatMs = nowEpochMs
            persist(updated)
        }
    }

    @Synchronized
    fun recordScanCompleted(scanEpochMs: Long) {
        if (scanEpochMs <= 0L) return
        val updated = _heartbeat.value.copy(lastScanEpochMs = scanEpochMs)
        _heartbeat.value = updated
        persist(updated)
    }

    @Synchronized
    fun recordServiceDestroy(nowEpochMs: Long = System.currentTimeMillis()) {
        val updated = _heartbeat.value.copy(lastDestroyEpochMs = nowEpochMs)
        _heartbeat.value = updated
        persist(updated)
    }

    companion object {
        private const val PREFS_NAME = "captiveguard_heartbeat"
        private const val HEARTBEAT_PERSIST_INTERVAL_MS = 55_000L

        private const val KEY_LAST_START_MS = "last_start_epoch_ms"
        private const val KEY_LAST_START_REASON = "last_start_reason"
        private const val KEY_LAST_HEARTBEAT_MS = "last_heartbeat_epoch_ms"
        private const val KEY_LAST_SCAN_MS = "last_scan_epoch_ms"
        private const val KEY_LAST_DESTROY_MS = "last_destroy_epoch_ms"
        private const val KEY_LAST_PID = "last_process_pid"
        private const val KEY_UNEXPECTED_RESTARTS = "unexpected_restart_count"
        private const val KEY_LAST_UNEXPECTED_DEATH_MS = "last_unexpected_death_detected_epoch_ms"
    }
}
