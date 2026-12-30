package com.captiveguard.vpn.cloud

import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import com.captiveguard.vpn.data.SettingsRepository

class GoogleAccountResolver(
    private val context: Context,
    private val settingsRepository: SettingsRepository
) {
    /**
     * Returns all candidate Google account emails in priority order:
     * 1. Managed Configuration / BuildConfig override (`cloud_account_email`)
     * 2. Previously synced or manually selected account
     * 3. Visible `com.google` accounts from `AccountManager` (sorted deterministically)
     */
    fun resolveCandidateEmails(): List<String> {
        val override = settingsRepository.getCloudEndpointConfig().accountEmailOverride
        val selected = settingsRepository.getSelectedGoogleAccount()
        val deviceAccounts = runCatching {
            AccountManager.get(context)
                .getAccountsByType(GOOGLE_ACCOUNT_TYPE)
                .mapNotNull { it.name }
        }.getOrDefault(emptyList())

        return buildCandidateOrder(
            overrideEmail = override,
            selectedEmail = selected,
            deviceAccounts = deviceAccounts
        )
    }

    /**
     * Returns the primary Google account email (top candidate).
     */
    fun resolveAccountEmail(): String = resolveCandidateEmails().firstOrNull().orEmpty()

    /**
     * Intent to prompt the user once to pick their Google account when GMS hides
     * account names until explicitly selected on Android 8–14.
     */
    fun createChooseGoogleAccountIntent(): Intent {
        return AccountManager.newChooseAccountIntent(
            null,
            null,
            arrayOf(GOOGLE_ACCOUNT_TYPE),
            null,
            null,
            null,
            null
        )
    }

    companion object {
        const val GOOGLE_ACCOUNT_TYPE = "com.google"

        fun buildCandidateOrder(
            overrideEmail: String,
            selectedEmail: String,
            deviceAccounts: List<String>
        ): List<String> {
            val ordered = LinkedHashSet<String>()
            val cleanOverride = overrideEmail.trim().lowercase()
            if (cleanOverride.isNotEmpty()) ordered.add(cleanOverride)

            val cleanSelected = selectedEmail.trim().lowercase()
            if (cleanSelected.isNotEmpty()) ordered.add(cleanSelected)

            deviceAccounts
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .sorted()
                .forEach { ordered.add(it) }

            return ordered.toList()
        }
    }
}
