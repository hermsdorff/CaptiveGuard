package com.captiveguard.vpn.admin

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.UserManager
import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.data.DeviceOwnerStatus

internal enum class PermissionGrantAction {
    GRANT,
    DENY
}

internal data class PermissionPolicyEntry(
    val permission: String,
    val action: PermissionGrantAction
)

data class DeprovisionResult(
    val success: Boolean,
    val stillDeviceOwner: Boolean,
    val errorMessage: String? = null
)

class DeviceOwnerController(private val context: Context) {

    private val dpm: DevicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val adminComponent = CaptiveGuardDeviceAdminReceiver.getComponentName(context)
    private val selfPackage = context.packageName

    fun isDeviceOwner(): Boolean = runCatching {
        dpm.isDeviceOwnerApp(selfPackage)
    }.getOrDefault(false)

    fun isDeviceAdmin(): Boolean = runCatching {
        dpm.isAdminActive(adminComponent)
    }.getOrDefault(false)

    /**
     * Applies baseline Device Owner restrictions according to `CaptiveGuardSettings`.
     * No-op when not running as Device Owner.
     */
    fun applyBaselinePolicies(settings: CaptiveGuardSettings, hasSyncedAccount: Boolean = false) {
        if (!isDeviceOwner()) return

        val enforced = !settings.allowManualStop

        runCatching {
            if (enforced) {
                dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_VPN)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
                    @Suppress("DEPRECATION")
                    runCatching {
                        dpm.setGlobalSetting(adminComponent, "private_dns_mode", "off")
                        dpm.setGlobalSetting(adminComponent, "private_dns_specifier", "")
                    }
                }
                dpm.setUninstallBlocked(adminComponent, selfPackage, true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { dpm.setUserControlDisabledPackages(adminComponent, listOf(selfPackage)) }
                }
                if (settings.disallowSafeBoot) {
                    dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT)
                } else {
                    dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT)
                }
                // Only lock Google account modifications after the device has synced its account once.
                if (settings.disallowModifyAccounts && hasSyncedAccount) {
                    dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_MODIFY_ACCOUNTS)
                } else if (!settings.disallowModifyAccounts) {
                    dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_MODIFY_ACCOUNTS)
                }
            } else {
                dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_VPN)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
                }
                dpm.setUninstallBlocked(adminComponent, selfPackage, false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { dpm.setUserControlDisabledPackages(adminComponent, emptyList()) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_LOCATION)
                }
                dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_SAFE_BOOT)
                dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_MODIFY_ACCOUNTS)
            }
        }

        // Apply baseline runtime permission policy (foreground location only for Wi-Fi SSID reading).
        baselinePermissionPolicy(Build.VERSION.SDK_INT).forEach { entry ->
            val grantState = when (entry.action) {
                PermissionGrantAction.GRANT -> DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                PermissionGrantAction.DENY -> DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
            }
            setPermissionGrantState(entry.permission, grantState)
        }
        // Lock DISALLOW_CONFIG_LOCATION when enforced (without forcing device-wide Location on).
        if (enforced && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_LOCATION) }
        }
    }

    private fun setPermissionGrantState(permission: String, grantState: Int) {
        runCatching {
            dpm.setPermissionGrantState(
                adminComponent,
                selfPackage,
                permission,
                grantState
            )
        }
    }

    /**
     * Synchronizes Android Always-On VPN and Lockdown Kill Switch state.
     *
     * Note: On API 29+, CaptiveGuard's own package is added to `lockdownWhitelist` so it can
     * still probe the underlying physical network (corporate VPN_HOST check and Play Store
     * ratings) even when lockdown blocks all other non-VPN traffic.
     */
    fun syncAlwaysOnVpn(lockdownEnabled: Boolean) {
        if (!isDeviceOwner()) return

        val currentPkg = runCatching { dpm.getAlwaysOnVpnPackage(adminComponent) }.getOrNull()
        val currentLockdown = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                dpm.isAlwaysOnVpnLockdownEnabled(adminComponent)
            } else {
                false
            }
        }.getOrDefault(false)

        if (currentPkg == selfPackage && currentLockdown == lockdownEnabled) {
            return
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                dpm.setAlwaysOnVpnPackage(
                    adminComponent,
                    selfPackage,
                    lockdownEnabled,
                    setOf(selfPackage)
                )
            } else {
                dpm.setAlwaysOnVpnPackage(adminComponent, selfPackage, lockdownEnabled)
            }
        }
    }

    /**
     * Suspends a package immediately (force-kills running process and prevents reopening)
     * without hiding it so silent `PackageInstaller.uninstall` can still succeed.
     */
    fun forceCloseAndFreezeApp(packageName: String): Boolean {
        if (!isDeviceOwner()) return false
        return runCatching {
            val failed = dpm.setPackagesSuspended(adminComponent, arrayOf(packageName), true)
            failed.isEmpty()
        }.getOrDefault(false)
    }

    /**
     * Fallback for non-removable OEM/system apps when silent uninstall fails.
     */
    fun hideAppFallback(packageName: String): Boolean {
        if (!isDeviceOwner()) return false
        return runCatching {
            dpm.setApplicationHidden(adminComponent, packageName, true)
        }.getOrDefault(false)
    }

    /**
     * Removes Device Owner protections and clears Device Owner status from this package.
     * Callers must enforce `canSelfDeprovision(...)` before invoking.
     */
    fun selfDeprovision(): DeprovisionResult {
        if (!isDeviceOwner()) {
            return DeprovisionResult(success = true, stillDeviceOwner = false)
        }

        deprovisionRestrictionsToClear(Build.VERSION.SDK_INT).forEach { restriction ->
            runCatching { dpm.clearUserRestriction(adminComponent, restriction) }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                dpm.setAlwaysOnVpnPackage(adminComponent, null, false, emptySet())
            } else {
                dpm.setAlwaysOnVpnPackage(adminComponent, null, false)
            }
        }
        runCatching { dpm.setUninstallBlocked(adminComponent, selfPackage, false) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { dpm.setUserControlDisabledPackages(adminComponent, emptyList()) }
        }
        baselinePermissionPolicy(Build.VERSION.SDK_INT).forEach { entry ->
            setPermissionGrantState(entry.permission, DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT)
        }
        val clearResult = runCatching {
            @Suppress("DEPRECATION")
            dpm.clearDeviceOwnerApp(selfPackage)
        }
        val stillOwner = isDeviceOwner()
        return DeprovisionResult(
            success = !stillOwner,
            stillDeviceOwner = stillOwner,
            errorMessage = clearResult.exceptionOrNull()?.message
        )
    }

    fun getProvisioningAdbCommand(): String {
        return "adb shell dpm set-device-owner $selfPackage/${CaptiveGuardDeviceAdminReceiver::class.java.name}"
    }

    fun getStatusSummary(): DeviceOwnerStatus {
        val owner = isDeviceOwner()
        val admin = isDeviceAdmin()
        if (!owner) {
            return DeviceOwnerStatus(
                isDeviceOwner = false,
                isDeviceAdmin = admin
            )
        }

        val alwaysOnPkg = runCatching { dpm.getAlwaysOnVpnPackage(adminComponent) }.getOrNull().orEmpty()
        val lockdown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { dpm.isAlwaysOnVpnLockdownEnabled(adminComponent) }.getOrDefault(false)
        } else {
            false
        }
        val restrictions = runCatching { dpm.getUserRestrictions(adminComponent) }.getOrNull()
        val uninstallBlocked = runCatching { dpm.isUninstallBlocked(adminComponent, selfPackage) }.getOrDefault(false)
        val userControlDisabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                dpm.getUserControlDisabledPackages(adminComponent).contains(selfPackage)
            }.getOrDefault(false)
        } else {
            false
        }
        val disallowConfigLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            restrictions?.getBoolean(UserManager.DISALLOW_CONFIG_LOCATION, false) ?: false
        } else {
            false
        }
        val disallowPrivateDns = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            restrictions?.getBoolean(UserManager.DISALLOW_CONFIG_PRIVATE_DNS, false) ?: false
        } else {
            false
        }
        val privateDnsOff = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                dpm.getGlobalPrivateDnsMode(adminComponent) == DevicePolicyManager.PRIVATE_DNS_MODE_OFF
            }.getOrDefault(false)
        } else {
            false
        }

        return DeviceOwnerStatus(
            isDeviceOwner = true,
            isDeviceAdmin = admin,
            alwaysOnPackage = alwaysOnPkg,
            alwaysOnConfigured = alwaysOnPkg == selfPackage,
            lockdownEnabled = lockdown,
            disallowConfigVpn = restrictions?.getBoolean(UserManager.DISALLOW_CONFIG_VPN, false) ?: false,
            disallowConfigPrivateDns = disallowPrivateDns,
            privateDnsOff = privateDnsOff,
            disallowModifyAccounts = restrictions?.getBoolean(UserManager.DISALLOW_MODIFY_ACCOUNTS, false) ?: false,
            uninstallBlocked = uninstallBlocked,
            userControlDisabled = userControlDisabled,
            disallowConfigLocation = disallowConfigLocation,
            disallowSafeBoot = restrictions?.getBoolean(UserManager.DISALLOW_SAFE_BOOT, false) ?: false
        )
    }

    companion object {
        fun canSelfDeprovision(
            allowSelfDeprovision: Boolean,
            hasSyncedCloudConfig: Boolean,
            isDeviceOwner: Boolean
        ): Boolean = allowSelfDeprovision && hasSyncedCloudConfig && isDeviceOwner

        internal fun deprovisionRestrictionsToClear(sdkInt: Int): List<String> = buildList {
            add(UserManager.DISALLOW_CONFIG_VPN)
            add(UserManager.DISALLOW_SAFE_BOOT)
            add(UserManager.DISALLOW_MODIFY_ACCOUNTS)
            if (sdkInt >= Build.VERSION_CODES.P) {
                add(UserManager.DISALLOW_CONFIG_LOCATION)
            }
            if (sdkInt >= Build.VERSION_CODES.Q) {
                add(UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
            }
        }

        internal fun baselinePermissionPolicy(sdkInt: Int): List<PermissionPolicyEntry> = buildList {
            // On Android 12+ (targetSdk 35), ACCESS_FINE_LOCATION requires ACCESS_COARSE_LOCATION
            // to remain granted as well (foreground "Allow only while using" + "Use precise location").
            add(PermissionPolicyEntry(Manifest.permission.ACCESS_COARSE_LOCATION, PermissionGrantAction.GRANT))
            add(PermissionPolicyEntry(Manifest.permission.ACCESS_FINE_LOCATION, PermissionGrantAction.GRANT))
            add(PermissionPolicyEntry(Manifest.permission.GET_ACCOUNTS, PermissionGrantAction.GRANT))
            if (sdkInt >= Build.VERSION_CODES.Q) {
                // Explicitly revoke background location on existing installs instead of merely
                // stopping auto-grant, so Settings drops to "Allow only while using".
                add(PermissionPolicyEntry(Manifest.permission.ACCESS_BACKGROUND_LOCATION, PermissionGrantAction.DENY))
            }
            if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                add(PermissionPolicyEntry(Manifest.permission.POST_NOTIFICATIONS, PermissionGrantAction.GRANT))
            }
        }
    }
}
