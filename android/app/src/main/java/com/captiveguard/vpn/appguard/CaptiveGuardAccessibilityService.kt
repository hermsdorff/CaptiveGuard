package com.captiveguard.vpn.appguard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.captiveguard.vpn.CaptiveGuardApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Instantly detects when the user opens any app and notifies [AppGuardCoordinator].
 */
class CaptiveGuardAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val app = applicationContext as? CaptiveGuardApp ?: return
        scope.launch {
            app.appGuardCoordinator.onForegroundPackageDetected(pkg)
        }
    }

    override fun onInterrupt() {
        // Nothing to release.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (activeInstance === this) {
            activeInstance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var activeInstance: CaptiveGuardAccessibilityService? = null

        fun requestGoHome(): Boolean {
            return runCatching { activeInstance?.performGlobalAction(GLOBAL_ACTION_HOME) == true }
                .getOrDefault(false)
        }
    }
}
