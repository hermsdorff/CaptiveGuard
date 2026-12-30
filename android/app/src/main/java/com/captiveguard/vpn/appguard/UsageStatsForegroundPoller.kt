package com.captiveguard.vpn.appguard

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

class UsageStatsForegroundPoller(private val context: Context) {

    private val usageStatsManager =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    private var lastEventTimeMs: Long = 0L

    fun pollLatestForegroundPackage(): String? {
        if (!hasUsageStatsPermission(context)) return null
        val manager = usageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val start = if (lastEventTimeMs > 0L) lastEventTimeMs else (now - 5_000L)
        return try {
            val events = manager.queryEvents(start, now)
            val event = UsageEvents.Event()
            var latestPkg: String? = null
            var latestTs = start
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForegroundEvent =
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            event.eventType == UsageEvents.Event.ACTIVITY_RESUMED)
                if (isForegroundEvent && event.timeStamp >= latestTs) {
                    latestTs = event.timeStamp
                    latestPkg = event.packageName
                }
            }
            lastEventTimeMs = maxOf(lastEventTimeMs, latestTs)
            latestPkg
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        fun hasUsageStatsPermission(context: Context): Boolean {
            return try {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(),
                        context.packageName
                    )
                } else {
                    appOps.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(),
                        context.packageName
                    )
                }
                mode == AppOpsManager.MODE_ALLOWED
            } catch (_: Exception) {
                false
            }
        }
    }
}
