package com.captiveguard.vpn.admin

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Handles `android.app.action.GET_PROVISIONING_MODE` during official Android Enterprise
 * QR Code provisioning, selecting Fully Managed Device (`Device Owner`) mode.
 */
class ProvisioningModeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val allowedModes = intent?.getIntegerArrayListExtra(
            ProvisioningConstants.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES
        )
        val decision = ProvisioningPolicyResolver.resolveProvisioningMode(
            action = intent?.action,
            allowedModes = allowedModes
        )

        if (!decision.allowed) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val resultIntent = Intent().apply {
            putExtra(ProvisioningConstants.EXTRA_PROVISIONING_MODE, decision.mode)
            val sanitizedExtras = runCatching {
                ProvisioningBootstrap.sanitizeAdminExtrasBundle(
                    ProvisioningBootstrap.extractAdminExtrasBundle(intent)
                )
            }.getOrNull()
            if (sanitizedExtras != null) {
                putExtra(ProvisioningConstants.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE, sanitizedExtras)
            }
        }
        setResult(RESULT_OK, resultIntent)
        finish()
    }
}
