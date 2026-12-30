package com.captiveguard.vpn.appguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.captiveguard.vpn.CaptiveGuardApp
import com.captiveguard.vpn.R
import com.captiveguard.vpn.data.EnforcementAction
import com.captiveguard.vpn.data.EventCategory

class UninstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_UNINSTALL_RESULT) return
        val app = context.applicationContext as? CaptiveGuardApp ?: return

        val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: return
        val label = intent.getStringExtra(EXTRA_APP_LABEL) ?: pkg
        val contentRating = intent.getStringExtra(EXTRA_CONTENT_RATING) ?: "18+"
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                app.ratingCacheRepository.updateAction(pkg, EnforcementAction.CLOSED_AND_UNINSTALLED)
                app.eventLogStore.add(
                    EventCategory.APP_GUARD,
                    "Silently uninstalled 18+ app $label ($pkg) [$contentRating]"
                )
                app.appEnforcementManager.postAlertNotification(
                    pkg.hashCode(),
                    context.getString(R.string.notif_adult_uninstalled_title),
                    context.getString(R.string.notif_adult_uninstalled_body, label, contentRating)
                )
            }
            else -> {
                // Non-removable system/stub app or uninstall blocked: fall back to hiding it.
                val hidden = app.deviceOwnerController.hideAppFallback(pkg)
                if (hidden) {
                    app.ratingCacheRepository.updateAction(pkg, EnforcementAction.HIDDEN_FALLBACK)
                    app.eventLogStore.add(
                        EventCategory.APP_GUARD,
                        "Uninstall failed for $label ($pkg): $statusMessage (status=$status). Hidden via Device Owner fallback."
                    )
                    app.appEnforcementManager.postAlertNotification(
                        pkg.hashCode(),
                        context.getString(R.string.notif_adult_hidden_title),
                        context.getString(R.string.notif_adult_hidden_body, label, contentRating)
                    )
                } else {
                    app.eventLogStore.add(
                        EventCategory.APP_GUARD,
                        "Uninstall failed for $label ($pkg): $statusMessage (status=$status)"
                    )
                }
            }
        }
    }

    companion object {
        const val ACTION_UNINSTALL_RESULT = "com.captiveguard.vpn.ACTION_UNINSTALL_RESULT"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_APP_LABEL = "extra_app_label"
        const val EXTRA_CONTENT_RATING = "extra_content_rating"
    }
}
