package com.captiveguard.vpn.data

import android.content.Context
import android.content.RestrictionsManager
import android.content.SharedPreferences
import android.os.Bundle
import com.captiveguard.vpn.BuildConfig
import com.captiveguard.vpn.cloud.CloudEndpointConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class SettingsRepository(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<CaptiveGuardSettings> = _settings.asStateFlow()

    fun reload() {
        _settings.value = loadSettings()
    }

    fun updateSettings(transform: (CaptiveGuardSettings) -> CaptiveGuardSettings): CaptiveGuardSettings {
        val next = transform(_settings.value)
        val normalized = next.copy(
            captiveTimeoutSeconds = next.clampedCaptiveTimeoutSeconds,
            vpnHost = next.vpnHost.trim(),
            wgGatewayIp = next.wgGatewayIp.trim(),
            playStoreCountry = next.playStoreCountry.trim().ifEmpty { "BR" },
            playStoreLanguage = next.playStoreLanguage.trim().ifEmpty { "pt_BR" }
        )
        prefs.edit()
            .putString(KEY_WG_CONFIG, normalized.wireGuardConfigRaw)
            .putString(KEY_VPN_HOST, normalized.vpnHost)
            .putString(KEY_WG_GW, normalized.wgGatewayIp)
            .putBoolean(KEY_ALLOW_MANUAL_STOP, normalized.allowManualStop)
            .putInt(KEY_CAPTIVE_TIMEOUT, normalized.captiveTimeoutSeconds)
            .putString(KEY_TRUSTED_SSIDS, normalized.trustedSsidsRaw)
            .putBoolean(KEY_ADULT_GUARD_ENABLED, normalized.adultAppGuardEnabled)
            .putString(KEY_PLAY_COUNTRY, normalized.playStoreCountry)
            .putString(KEY_PLAY_LANG, normalized.playStoreLanguage)
            .putBoolean(KEY_BLOCK_MATURE_17, normalized.blockMature17Plus)
            .putString(KEY_ALLOWLIST_PKGS, normalized.allowlistedPackagesRaw)
            .putBoolean(KEY_DISALLOW_SAFE_BOOT, normalized.disallowSafeBoot)
            .putBoolean(KEY_DISALLOW_MODIFY_ACCOUNTS, normalized.disallowModifyAccounts)
            .putInt(KEY_SYNC_INTERVAL_SECONDS, normalized.clampedSyncIntervalSeconds)
            .putBoolean(KEY_UI_READ_ONLY, normalized.uiReadOnly)
            .putBoolean(KEY_ALLOW_SELF_DEPROVISION, normalized.allowSelfDeprovision)
            .apply()
        _settings.value = loadSettings()
        return _settings.value
    }

    fun getCloudEndpointConfig(): CloudEndpointConfig {
        val restrictions = readManagedRestrictions()
        val url = restrictions?.getString("cloud_config_url")?.takeIf { it.isNotBlank() }
            ?: BuildConfig.CLOUD_CONFIG_URL
        val token = restrictions?.getString("cloud_api_token")?.takeIf { it.isNotBlank() }
            ?: BuildConfig.CLOUD_API_TOKEN
        val certSha = restrictions?.getString("cloud_cert_sha256")?.takeIf { it.isNotBlank() }
            ?: BuildConfig.CLOUD_CERT_SHA256
        val emailOverride = restrictions?.getString("cloud_account_email")?.takeIf { it.isNotBlank() }
            ?: BuildConfig.CLOUD_ACCOUNT_EMAIL
        return CloudEndpointConfig(
            url = url.trim(),
            apiToken = token.trim(),
            certSha256 = certSha.trim(),
            accountEmailOverride = emailOverride.trim()
        )
    }

    fun isPolicyReadOnly(isDeviceOwner: Boolean): Boolean {
        val current = _settings.value
        return getCloudEndpointConfig().isConfigured ||
            hasManagedRestrictions() ||
            current.uiReadOnly ||
            (isDeviceOwner && !current.allowManualStop)
    }

    fun getSelectedGoogleAccount(): String =
        prefs.getString(KEY_SELECTED_GOOGLE_ACCOUNT, "") ?: ""

    fun setSelectedGoogleAccount(email: String) {
        prefs.edit().putString(KEY_SELECTED_GOOGLE_ACCOUNT, email.trim().lowercase()).apply()
    }

    fun getLastCloudEtag(): String? =
        prefs.getString(KEY_LAST_CLOUD_ETAG, null)?.takeIf { it.isNotBlank() }

    fun setLastCloudEtag(etag: String?) {
        prefs.edit().putString(KEY_LAST_CLOUD_ETAG, etag.orEmpty()).apply()
    }

    fun getLastCloudSyncEpochMs(): Long =
        prefs.getLong(KEY_LAST_CLOUD_SYNC_MS, 0L)

    fun setLastCloudSyncEpochMs(epochMs: Long) {
        prefs.edit().putLong(KEY_LAST_CLOUD_SYNC_MS, epochMs).apply()
    }

    fun hasSyncedCloudConfig(): Boolean = getLastCloudSyncEpochMs() > 0L

    fun hasManagedRestrictions(): Boolean {
        val bundle = readManagedRestrictions()
        return bundle != null && !bundle.isEmpty
    }

    private fun readManagedRestrictions(): Bundle? {
        return try {
            val rm = context.getSystemService(Context.RESTRICTIONS_SERVICE) as? RestrictionsManager
            rm?.applicationRestrictions
        } catch (_: Exception) {
            null
        }
    }

    private fun loadSettings(): CaptiveGuardSettings {
        val base = CaptiveGuardSettings(
            wireGuardConfigRaw = prefs.getString(KEY_WG_CONFIG, "") ?: "",
            vpnHost = prefs.getString(KEY_VPN_HOST, "") ?: "",
            wgGatewayIp = prefs.getString(KEY_WG_GW, "") ?: "",
            allowManualStop = prefs.getBoolean(KEY_ALLOW_MANUAL_STOP, false),
            captiveTimeoutSeconds = prefs.getInt(
                KEY_CAPTIVE_TIMEOUT,
                CaptiveGuardSettings.DEFAULT_CAPTIVE_TIMEOUT_SECONDS
            ).coerceIn(
                CaptiveGuardSettings.MIN_CAPTIVE_TIMEOUT_SECONDS,
                CaptiveGuardSettings.MAX_CAPTIVE_TIMEOUT_SECONDS
            ),
            trustedSsidsRaw = prefs.getString(KEY_TRUSTED_SSIDS, "") ?: "",
            adultAppGuardEnabled = prefs.getBoolean(KEY_ADULT_GUARD_ENABLED, true),
            playStoreCountry = prefs.getString(KEY_PLAY_COUNTRY, "BR") ?: "BR",
            playStoreLanguage = prefs.getString(KEY_PLAY_LANG, "pt_BR") ?: "pt_BR",
            blockMature17Plus = prefs.getBoolean(KEY_BLOCK_MATURE_17, false),
            allowlistedPackagesRaw = prefs.getString(KEY_ALLOWLIST_PKGS, "") ?: "",
            disallowSafeBoot = prefs.getBoolean(KEY_DISALLOW_SAFE_BOOT, true),
            disallowModifyAccounts = prefs.getBoolean(KEY_DISALLOW_MODIFY_ACCOUNTS, false),
            syncIntervalSeconds = prefs.getInt(
                KEY_SYNC_INTERVAL_SECONDS,
                CaptiveGuardSettings.DEFAULT_SYNC_INTERVAL_SECONDS
            ).coerceIn(
                CaptiveGuardSettings.MIN_SYNC_INTERVAL_SECONDS,
                CaptiveGuardSettings.MAX_SYNC_INTERVAL_SECONDS
            ),
            uiReadOnly = prefs.getBoolean(KEY_UI_READ_ONLY, false),
            allowSelfDeprovision = prefs.getBoolean(KEY_ALLOW_SELF_DEPROVISION, false)
        )

        val restrictions = readManagedRestrictions() ?: return base
        if (restrictions.isEmpty) return base

        return base.copy(
            wireGuardConfigRaw = restrictions.getString("wg_config")?.takeIf { it.isNotBlank() }
                ?: base.wireGuardConfigRaw,
            vpnHost = restrictions.getString("vpn_host")?.trim() ?: base.vpnHost,
            wgGatewayIp = restrictions.getString("wg_gw")?.trim() ?: base.wgGatewayIp,
            allowManualStop = if (restrictions.containsKey("allow_manual_stop")) {
                restrictions.getBoolean("allow_manual_stop", base.allowManualStop)
            } else {
                base.allowManualStop
            },
            captiveTimeoutSeconds = if (restrictions.containsKey("captive_timeout_seconds")) {
                restrictions.getInt("captive_timeout_seconds", base.captiveTimeoutSeconds)
                    .coerceIn(
                        CaptiveGuardSettings.MIN_CAPTIVE_TIMEOUT_SECONDS,
                        CaptiveGuardSettings.MAX_CAPTIVE_TIMEOUT_SECONDS
                    )
            } else {
                base.captiveTimeoutSeconds
            },
            trustedSsidsRaw = restrictions.getString("trusted_ssids") ?: base.trustedSsidsRaw,
            adultAppGuardEnabled = if (restrictions.containsKey("adult_app_guard_enabled")) {
                restrictions.getBoolean("adult_app_guard_enabled", base.adultAppGuardEnabled)
            } else {
                base.adultAppGuardEnabled
            },
            playStoreCountry = restrictions.getString("play_store_country")?.takeIf { it.isNotBlank() }
                ?: base.playStoreCountry,
            playStoreLanguage = restrictions.getString("play_store_language")?.takeIf { it.isNotBlank() }
                ?: base.playStoreLanguage,
            blockMature17Plus = if (restrictions.containsKey("block_mature_17_plus")) {
                restrictions.getBoolean("block_mature_17_plus", base.blockMature17Plus)
            } else {
                base.blockMature17Plus
            },
            disallowModifyAccounts = if (restrictions.containsKey("disallow_modify_accounts")) {
                restrictions.getBoolean("disallow_modify_accounts", base.disallowModifyAccounts)
            } else {
                base.disallowModifyAccounts
            },
            uiReadOnly = if (restrictions.containsKey("ui_read_only")) {
                restrictions.getBoolean("ui_read_only", base.uiReadOnly)
            } else {
                base.uiReadOnly
            }
        )
    }

    // --- Admin PIN (PBKDF2WithHmacSHA256 + 16-byte random salt) ---

    fun hasAdminPin(): Boolean {
        return !prefs.getString(KEY_ADMIN_PIN_HASH, null).isNullOrEmpty() &&
            !prefs.getString(KEY_ADMIN_PIN_SALT, null).isNullOrEmpty()
    }

    fun setAdminPin(pin: String) {
        require(pin.length >= 4) { "Admin PIN must have at least 4 characters" }
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        val hash = derivePinHash(pin, salt)
        prefs.edit()
            .putString(KEY_ADMIN_PIN_SALT, Base64.getEncoder().encodeToString(salt))
            .putString(KEY_ADMIN_PIN_HASH, Base64.getEncoder().encodeToString(hash))
            .apply()
    }

    fun verifyAdminPin(pin: String): Boolean {
        val saltStr = prefs.getString(KEY_ADMIN_PIN_SALT, null) ?: return false
        val hashStr = prefs.getString(KEY_ADMIN_PIN_HASH, null) ?: return false
        return try {
            val salt = Base64.getDecoder().decode(saltStr)
            val expected = Base64.getDecoder().decode(hashStr)
            val actual = derivePinHash(pin, salt)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    fun clearAdminPin() {
        prefs.edit()
            .remove(KEY_ADMIN_PIN_SALT)
            .remove(KEY_ADMIN_PIN_HASH)
            .apply()
    }

    private fun derivePinHash(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return factory.generateSecret(spec).encoded
    }

    companion object {
        private const val PREFS_NAME = "captiveguard_prefs"
        private const val KEY_WG_CONFIG = "wireguard_config_raw"
        private const val KEY_VPN_HOST = "vpn_host"
        private const val KEY_WG_GW = "wg_gateway_ip"
        private const val KEY_ALLOW_MANUAL_STOP = "allow_manual_stop"
        private const val KEY_CAPTIVE_TIMEOUT = "captive_timeout_seconds"
        private const val KEY_TRUSTED_SSIDS = "trusted_ssids_raw"
        private const val KEY_ADULT_GUARD_ENABLED = "adult_app_guard_enabled"
        private const val KEY_PLAY_COUNTRY = "play_store_country"
        private const val KEY_PLAY_LANG = "play_store_language"
        private const val KEY_BLOCK_MATURE_17 = "block_mature_17_plus"
        private const val KEY_ALLOWLIST_PKGS = "allowlisted_packages_raw"
        private const val KEY_DISALLOW_SAFE_BOOT = "disallow_safe_boot"
        private const val KEY_DISALLOW_MODIFY_ACCOUNTS = "disallow_modify_accounts"
        private const val KEY_SYNC_INTERVAL_SECONDS = "sync_interval_seconds"
        private const val KEY_UI_READ_ONLY = "ui_read_only"
        private const val KEY_ALLOW_SELF_DEPROVISION = "allow_self_deprovision"
        private const val KEY_SELECTED_GOOGLE_ACCOUNT = "selected_google_account"
        private const val KEY_LAST_CLOUD_ETAG = "last_cloud_etag"
        private const val KEY_LAST_CLOUD_SYNC_MS = "last_cloud_sync_ms"
        private const val KEY_ADMIN_PIN_SALT = "admin_pin_salt"
        private const val KEY_ADMIN_PIN_HASH = "admin_pin_hash"
        private const val PBKDF2_ITERATIONS = 120_000
        private const val PBKDF2_KEY_LENGTH_BITS = 256
    }
}
