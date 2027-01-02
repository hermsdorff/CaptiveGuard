package com.captiveguard.vpn.admin

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Handles `android.app.action.ADMIN_POLICY_COMPLIANCE` after Managed Provisioning creates
 * the Device Owner state and before Setup Wizard completes.
 */
class AdminPolicyComplianceActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action != ProvisioningConstants.ACTION_ADMIN_POLICY_COMPLIANCE) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        runCatching {
            ProvisioningBootstrap.completeProvisioning(
                context = this,
                intent = intent,
                source = "ADMIN_POLICY_COMPLIANCE"
            )
        }
        setResult(RESULT_OK, Intent())
        finish()
    }
}
