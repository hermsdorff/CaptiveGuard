# CaptiveGuard for Android

Native Kotlin + Jetpack Compose Android client (`com.captiveguard.vpn`) that mirrors CaptiveGuard's desktop business rules, supports **Android Device Owner** enforcement, and blocks **18+** apps using Google Play Store content ratings.

## Features

1. **Desktop Business-Rule Parity (WireGuard `GoBackend`):**
   - **Corporate network detection (`VPN_HOST`):** checks the underlying physical network (bypassing the tunnel via `Network.socketFactory` / `Network.getAllByName`) against the default gateway IPv4 or public IPv4 (`api.ipify.org` / `ifconfig.me`). When on the corporate LAN, WireGuard and the Kill Switch stay disabled.
   - **Always-on WireGuard + Kill Switch:** automatically connects WireGuard on external networks and enforces Kill Switch (`lockdownEnabled = true` in Device Owner mode).
   - **Captive portal grace window:** configurable timeout (`60s–3600s`, default `300s`). Keeps network access open during captive portal login or initial handshake.
   - **Trusted Wi-Fi SSIDs:** attempts to connect first; if WireGuard fails to connect after `20s` or drops `3` consecutive times, automatically lifts the tunnel/Kill Switch until leaving the trusted SSID.
   - **Corporate vs. flexible mode (`ALLOW_MANUAL_STOP`):** when `false` (default), manual disconnect is blocked in the UI and service.

2. **Device Owner Mode (`DevicePolicyManager`):**
   - Automatically configures **Always-On VPN** and dynamic **Lockdown Kill Switch** (whitelisting CaptiveGuard itself so physical-network probes still work during lockdown).
   - Blocks manual VPN tampering (`DISALLOW_CONFIG_VPN`), prevents uninstall (`setUninstallBlocked`), and optionally blocks Safe Boot (`DISALLOW_SAFE_BOOT`).
   - Auto-grants Location (for Wi-Fi SSID detection) and Notification permissions.
   - Supports **Android Enterprise Managed Configurations** (`res/xml/app_restrictions.xml`) for MDM/QR provisioning.
   - Works gracefully in standard (non-Device-Owner) mode with Admin PIN protection (PBKDF2-HMAC-SHA256).

3. **18+ App Guard (Google Play Store Rating Enforcement):**
   - Scans **installed apps** (on startup, every 15 minutes, or on demand).
   - Monitors **opened/foreground apps** via `AccessibilityService` (instant) and `UsageStatsManager` (2s fallback).
   - Monitors **installing apps** via `PackageInstaller.SessionCallback` and `ACTION_PACKAGE_ADDED`.
   - Parses Play Store HTML using structured `application/ld+json` (`SoftwareApplication.contentRating` and `applicationCategory`, falling back to `<span itemprop="contentRating">`) plus content descriptors from `AF_initDataCallback` `ds:5` (ignoring `ds:8` "Similar apps" and statutory boilerplate) to differentiate sexual/erotic/dating 18+ apps from commerce, finance, lottery, and other non-sexual 18+ apps.
   - Detects regional 18+ ratings (`Classificação 18 anos`, `PEGI 18`, `Rated for 18+`, `Adults only 18+`, `USK: Ages 18+`, plus optional ESRB `Mature 17+`), blocks `DATING`, `SOCIAL`, and sexual/erotic-descriptor 18+ apps, performs a targeted secondary `PEGI 18` (`gl=GB`) lookup for sub-18+ non-exempt apps carrying sexual descriptors (catching apps rated 14+ in BR but `PEGI 18` internationally while sparing mainstream apps), and exempts utility/commerce/finance categories (`SHOPPING`, `FINANCE`, etc.) and non-sexual 18+ apps (e.g. lotteries).
   - Prunes uninstalled packages from the rating cache during scans so stale/cancelled-install ghost entries are automatically removed.
   - Closes & silently uninstalls 18+ apps in Device Owner mode (`setPackagesSuspended` → silent `PackageInstaller.uninstall` → `setApplicationHidden` fallback for non-removable stubs), or kills background process + prompts uninstall in standard mode.
   - Cancels active 18+ install sessions (`abandonSession`) when allowed, and queues them for immediate uninstall upon completion otherwise.

## OpenWrt / CaptiveGuard Alignment

This client is designed to work directly with the OpenWrt CaptiveGuard stack without modifying router-side `nftables` rules:

- **DNS path:** Client WireGuard `DNS` points to the OpenWrt router (`AdGuard Home :53` → `dnsmasq-full :5353`), allowing `nftset` to populate `dns_approved_v4` / `dns_approved_v6` (`timeout 12h`) for `dns_egress_guard`.
- **Private DNS (DoT `:853`) bypass prevention:** In Device Owner enforced mode (`ALLOW_MANUAL_STOP=0`), CaptiveGuard applies `UserManager.DISALLOW_CONFIG_PRIVATE_DNS` and sets `private_dns_mode=off` (clearing `private_dns_specifier`), preventing Android Private DNS from bypassing AdGuard Home.
- **Configuration template:** See [wg0.conf.example](wg0.conf.example) for a secret-free template ready for import via SAF or MDM Managed Configurations.
- **Wi-Fi ↔ mobile data handovers:** When the underlying transport/network changes while the tunnel is already UP, `CaptiveGuardMonitorService` refreshes the WireGuard peer endpoint immediately so sockets rebind to the new physical interface.
- **Desktop business-rule parity:** Uses the exact same policy keys and semantics (`VPN_HOST`, `WG_GW`, `ALLOW_MANUAL_STOP`, `trusted-ssids.conf`, `captive-timeout.conf`).

## OpenWrt Cloud JSON Config & Read-Only Mode

To prevent users from tampering with settings or extracting WireGuard private keys, the Android app can fetch its full per-Google-account policy and WireGuard peer config from the lightweight HTTPS JSON endpoint running directly on the OpenWrt router ([../openwrt/README.md](../openwrt/README.md)):

1. Install the endpoint on OpenWrt with `openwrt/install-openwrt-config-server.sh` and create per-account profiles with `openwrt/captiveguard-add-user.sh <email> <peer.conf>`.
2. Supply `cloudConfigUrl`, `cloudApiToken`, optional `cloudCertSha256` (for self-signed TLS pinning), and optional `cloudAccountEmail` either via:
   - `android/local.properties` (see [local.properties.example](local.properties.example)) at build time, **or**
   - Android Enterprise **Managed Configurations** (`res/xml/app_restrictions.xml`) at provisioning time.
3. The app resolves the device's Google account via `AccountManager` (or one-time **Identify Google Account** picker), syncs periodically (over LAN during initial provisioning and over the active WireGuard `wg0` tunnel when remote, keeping port `8443` closed on WAN), and **automatically switches the UI to 100% read-only mode** (hiding raw private keys, switches, import, Save, and PIN controls).
4. Optional `disallow_modify_accounts: true` in the profile JSON locks Google account changes after the first successful sync (`DISALLOW_MODIFY_ACCOUNTS`).

## Distribution Flavors & Permissions Matrix

The Android app defines two product flavors (`flavorDimensions += "mode"`, both using `applicationId = "com.captiveguard.vpn"`):

- **`standard`** — minimal WireGuard VPN client suitable for non-Device-Owner distribution (no DPC, Accessibility, `QUERY_ALL_PACKAGES`, `PACKAGE_USAGE_STATS`, `REQUEST_DELETE_PACKAGES`, `KILL_BACKGROUND_PROCESSES`, `GET_ACCOUNTS`, or `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`).
- **`deviceOwner`** — full Android Enterprise Fully Managed Device DPC + 18+ App Guard client (installed via QR Code or ADB on a factory-reset device).

Sensitive permissions are never requested automatically on app launch; the UI shows a contextual rationale dialog before requesting each permission or opening System Settings, and only when the corresponding feature is enabled.

| Permission / Component | `standard` | `deviceOwner` | Purpose / When Requested |
|---|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | Yes | Yes | Core VPN tunnel, connectivity monitoring, corporate network probe. |
| `FOREGROUND_SERVICE` + `SPECIAL_USE` / `SYSTEM_EXEMPTED` | Yes | Yes | Persistent VPN watchdog and WireGuard `GoBackend$VpnService` (required on Android 14+). |
| `RECEIVE_BOOT_COMPLETED` | Yes | Yes | Restart VPN watchdog on boot or app upgrade. |
| `POST_NOTIFICATIONS` | Yes (optional) | Yes (auto-granted) | Ongoing VPN status notification & alerts; requested on demand in `standard`. |
| `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION` | Yes (on demand) | Yes (auto-granted) | Foreground-only Wi-Fi SSID reading for Trusted SSID fallback; prompted only when Trusted SSIDs are configured. No GPS coordinates stored. |
| `ACCESS_BACKGROUND_LOCATION` | **No** | **No** | Removed and explicitly denied in Device Owner (foreground location suffices for SSID reading). |
| `GET_ACCOUNTS` | **No** | Yes (auto-granted) | Resolves device Google account for OpenWrt per-account profile sync. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | **No** | Yes (on demand) | Helps prevent OEM background sleep of the persistent App Guard monitor. |
| `QUERY_ALL_PACKAGES` | **No** | Yes | Scans installed apps for Play Store 18+ ratings. |
| `PACKAGE_USAGE_STATS` | **No** | Yes (on demand) | Screen-on fallback for foreground 18+ app detection when Accessibility is disabled. |
| `REQUEST_DELETE_PACKAGES` / `KILL_BACKGROUND_PROCESSES` | **No** | Yes | App Guard removal/termination flow when 18+ apps are detected. |
| `BIND_DEVICE_ADMIN` (`GET_PROVISIONING_MODE`, `ADMIN_POLICY_COMPLIANCE`) | **No** | Yes | Fully Managed Device QR/ADB provisioning and policy enforcement. |
| `BIND_ACCESSIBILITY_SERVICE` | **No** | Yes (optional, off by default) | Instant foreground 18+ app detection; disabled by default with banking-compatibility warning. |
| `PackageChangedReceiver` / `UninstallResultReceiver` | **No** | Yes | Background package install interception and silent uninstall callback. |

## Build & Test

Requires Android SDK Platform 35, Build Tools 36.0.0, and JDK 17+.

```bash
cd android
./gradlew testStandardDebugUnitTest testDeviceOwnerDebugUnitTest assembleStandardDebug assembleDeviceOwnerDebug
```

Debug APK outputs:
- `android/app/build/outputs/apk/standard/debug/app-standard-debug.apk`
- `android/app/build/outputs/apk/deviceOwner/debug/app-deviceOwner-debug.apk`

To build signed release APKs (`DEBUG = false`), configure the release signing keys (and optional APK Signature Scheme v3.1 key-rotation lineage) in gitignored `android/local.properties` (see [local.properties.example](local.properties.example)) and run:

```bash
cd android
./gradlew testStandardReleaseUnitTest testDeviceOwnerReleaseUnitTest assembleStandardRelease assembleDeviceOwnerRelease
```

Release APK outputs:
- `android/app/build/outputs/apk/standard/release/app-standard-release.apk`
- `android/app/build/outputs/apk/deviceOwner/release/app-deviceOwner-release.apk`

## Provisioning as Device Owner (QR Code — Recommended)

CaptiveGuard implements the official Android Enterprise Fully Managed Device provisioning flow (`android.app.action.GET_PROVISIONING_MODE` returning `PROVISIONING_MODE_FULLY_MANAGED_DEVICE` and `android.app.action.ADMIN_POLICY_COMPLIANCE`), without declaring `MANAGE_DEVICE_ADMINS` and without requiring Developer Options or USB Debugging.

1. Build the signed `deviceOwner` release APK (`./gradlew testReleaseUnitTest assembleDeviceOwnerRelease`) and host `android/app/build/outputs/apk/deviceOwner/release/app-deviceOwner-release.apk` at a direct **HTTPS** URL accessible during initial device setup.
2. Generate the provisioning payload and QR images (package checksum by default, or `--checksum-type signature` for certificate checksum):

   ```bash
   python3 android/scripts/generate_provisioning_qr.py \
     --apk android/app/build/outputs/apk/deviceOwner/release/app-deviceOwner-release.apk \
     --url https://example.com/captiveguard/app-release.apk
   ```

   Outputs are written to `android/build/provisioning/` (gitignored): `provisioning-qr.json`, `provisioning-qr.svg`, and `provisioning-qr.png`.
   - Never embed WireGuard private keys, API tokens, or long-lived secrets in the QR payload — the script and the app's `ProvisioningExtrasParser` explicitly reject forbidden secret keys.
   - Only optional non-secret defaults (`--vpn-host`, `--wg-gw`, `--trusted-ssid`, `--captive-timeout`, `--allow-manual-stop`) are accepted as admin extras.
   - If setup Wi-Fi is needed, use a temporary/guest network (`--wifi-ssid`, `--wifi-password-stdin`).
3. On a new or freshly factory-reset device:
   - Tap the welcome screen **6 times** to open the built-in QR code scanner.
   - Scan `provisioning-qr.svg` / `provisioning-qr.png` (do **not** enable Developer Options or USB Debugging).
   - Finish setup: Android invokes `ProvisioningModeActivity` (`Fully Managed Device`) and `AdminPolicyComplianceActivity`, which applies baseline policies with Kill Switch and `DISALLOW_MODIFY_ACCOUNTS` **unlocked** until a WireGuard config and first cloud sync succeed, and keeps Accessibility **disabled by default** for banking compatibility.
   - After setup completes, add the personal Google account; CaptiveGuard retries OpenWrt cloud sync every 30s until the first successful sync completes, then switches to the configured interval (`900s` default).

### Local Web Container (QR Code + APK Download)

To host the QR Code web page and direct APK download locally without baking the APK into an image (`app-release.apk` is mounted read-only):

```bash
cd android/provisioning-server
cp .env.example .env   # edit PROVISIONING_BASE_URL to your LAN IP or HTTPS domain
docker compose up -d --build
```

Open the URL configured in `PROVISIONING_BASE_URL` (proxied to `captiveguard-provisioning:8080` over the external Docker network `proxy_net`, with no host port published) to display the QR Code and download `app-release.apk` directly. After rebuilding the release APK, run `docker compose restart` to refresh the checksum and QR Code. For Android Enterprise setups that require valid TLS, terminate HTTPS at your reverse proxy and set `PROVISIONING_BASE_URL=https://...` and `PROVISIONING_ALLOW_HTTP=false`.

## Provisioning as Device Owner (ADB)

On a freshly factory-reset device (before adding any Google accounts):

```bash
adb install android/app/build/outputs/apk/deviceOwner/debug/app-deviceOwner-debug.apk
adb shell dpm set-device-owner com.captiveguard.vpn/.admin.CaptiveGuardDeviceAdminReceiver
```

## Local Validation Checklist

1. **Build & unit tests:** run `cd android && ./gradlew testStandardDebugUnitTest testDeviceOwnerDebugUnitTest assembleStandardDebug assembleDeviceOwnerDebug` and verify `BUILD SUCCESSFUL` and both debug APKs exist.
2. **ADB install & Device Owner activation:** install on a factory-reset device (no accounts) and run `adb shell dpm set-device-owner com.captiveguard.vpn/.admin.CaptiveGuardDeviceAdminReceiver`.
3. **Verify policies & Always-On Lockdown:** run `adb shell dumpsys device_policy` and confirm:
   - `DISALLOW_CONFIG_VPN` and `DISALLOW_CONFIG_PRIVATE_DNS` are active
   - `private_dns_mode` is `off` (`adb shell settings get global private_dns_mode`)
   - `setUninstallBlocked` is enabled for `com.captiveguard.vpn`
   - Always-On VPN points to `com.captiveguard.vpn` with Lockdown toggled `true` on untrusted networks / `false` during captive portal grace, corporate LAN bypass, or trusted SSID fallback
4. **Network & OpenWrt DNS flow:**
   - Test Wi-Fi ↔ 4G/5G handover (verify WireGuard endpoint refresh & reconnection in **Admin → Event Log**)
   - Test corporate LAN bypass (`VPN_HOST` match keeps tunnel disabled)
   - Test trusted SSID fallback (`20s` connect failure or `3` drops)
   - Confirm DNS queries from the phone hit OpenWrt `AdGuard Home (:53) → dnsmasq-full (:5353)` and populate `dns_approved_v4` / `dns_approved_v6`
5. **18+ App Guard:** test installed-app scan, opening an 18+ app (closed + uninstalled/hidden), and active 18+ install cancellation or immediate post-install removal.

## Notes

- **Accessibility & Usage Access:** On non-managed devices, enable both under **18+ Guard → Permissions** for instant foreground app detection.
- **Enterprise MDM / Managed Configs:** Supported keys are defined in `app/src/main/res/xml/app_restrictions.xml` (`wg_config`, `vpn_host`, `wg_gw`, `allow_manual_stop`, `captive_timeout_seconds`, `trusted_ssids`, `adult_app_guard_enabled`, `play_store_country`, `play_store_language`, `block_mature_17_plus`).
- **Play Store 429 / Non-Play Apps:** Play Store lookups are rate-limited and cached (`SAFE`: 7 days, `NOT_ON_PLAY_STORE`: 24h). Apps not listed on Google Play are logged as `N/A` and not removed automatically.
