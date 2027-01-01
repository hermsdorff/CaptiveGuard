package com.captiveguard.vpn.admin

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.UserManager
import com.captiveguard.vpn.data.CaptiveGuardSettings
import com.captiveguard.vpn.data.DeviceOwnerStatus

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

        // Auto-grant permissions required for Wi-Fi SSID detection, Google account lookup, and notifications.
        autoGrantPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        autoGrantPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        autoGrantPermission(Manifest.permission.GET_ACCOUNTS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            autoGrantPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            autoGrantPermission(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { dpm.setLocationEnabled(adminComponent, true) }
        }
        if (enforced && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_LOCATION) }
        }
    }

    private fun autoGrantPermission(permission: String) {
        runCatching {
            dpm.setPermissionGrantState(
                adminComponent,
                selfPackage,
                permission,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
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
}
