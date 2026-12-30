# CaptiveGuard (OpenFortiVPN + WireGuard Manager)

> [Leia em Português (pt-BR)](README.pt-BR.md)

A PyQt5 system tray application and Linux system script suite for managing **WireGuard (`wg0`)** and **OpenFortiVPN** side by side, featuring a `iptables`-based Kill Switch, captive portal handling, trusted Wi-Fi SSID fallback, and Polkit privilege separation.

---

## Features

### 1. WireGuard (`wg0`), Kill Switch & Captive Portals
- **Default behavior:** whenever a network interface connects, `vpn-watchdog.sh` attempts to bring up `wg0` with a Kill Switch (`iptables`/`ip6tables` rules).
- **Captive portal grace window:** the NetworkManager dispatcher (`/etc/NetworkManager/dispatcher.d/90-wg0-captive-portal`) runs `/usr/local/sbin/wg0-captive-wait.sh`, temporarily allowing network access (default **300s**, configurable via `/etc/wireguard/captive-timeout.conf`) for captive portal login while waiting for the WireGuard handshake.
- **Trusted SSIDs (`/etc/wireguard/trusted-ssids.conf`):**
  - `wg0` still tries to connect by default.
  - If `wg0` **fails to connect** (20s in `vpn-watchdog.sh` or timeout in `wg0-captive-wait.sh`) or **drops** (3 consecutive health-check failures), automatic fallback (`/run/wg0-trusted-fallback`) stops `wg0` and lifts the Kill Switch so normal browsing works.
  - Switching networks or leaving the trusted SSID clears fallback flags and re-enables `wg0`.
- **Corporate vs. Personal mode (`/etc/wireguard/wg-tray.conf`):**
  - `ALLOW_MANUAL_STOP=0` *(default, enforced/corporate mode)*: manual WireGuard stop from the Qt UI or `wg-control.sh stop` is blocked; only automatic fallback on trusted SSIDs can lift the tunnel.
  - `ALLOW_MANUAL_STOP=1` *(personal/flexible mode)*: enables the **Disconnect** button and tray action to stop `wg0` manually.

```mermaid
flowchart TD
    A["Network connected (NetworkManager dispatcher)"] --> B["wg0-captive-wait.sh: lift Kill Switch temporarily"]
    B --> C{"Same network as VPN_HOST?"}
    C -- Yes --> D["Keep wg0 disabled (/run/wg0-at-home)"]
    C -- No --> E["Wait for wg0 handshake (captive portal window)"]
    E --> F{"Handshake OK?"}
    F -- Yes --> G["Start wg-quick@wg0 + apply Kill Switch"]
    F -- No --> H{"Trusted SSID?"}
    H -- Yes --> I["Trusted fallback: stop wg0 & lift Kill Switch"]
    H -- No --> G

    G --> J["vpn-watchdog.sh: health check (WG_GW ping or wg0 link)"]
    J -- Healthy --> G
    J -- "3 failures / timeout" --> H

    K["User clicks Disconnect / wg-control.sh stop"] --> L{"ALLOW_MANUAL_STOP = 1?"}
    L -- No --> M["Blocked by security policy"]
    L -- Yes --> N["Stop wg0 & lift Kill Switch (/run/wg0-manual-stop)"]
```

### 2. PyQt5 Tray Interface (FortiClient VPN + WireGuard)
- **Top status bar:** continuously shows `WireGuard` and `FortiVPN` state.
- **`FortiClient VPN` tab:** per-user profile management (`~/.config/openfortivpn-tray/`), split-tunnel/coexistence options with `wg0`, execution via `pkexec` (`/opt/openfortivpn-tray/vpn_runner.py`), and live logs.
- **`WireGuard` tab:** **Connect** / **Disconnect** controls (subject to `ALLOW_MANUAL_STOP`), network trust badge, live parameters (SSID, physical interface, local IP, default gateway, `wg0` IP, DNS), and admin-authenticated editor for `trusted-ssids.conf` and captive portal timeout.
- **Bilingual UI (EN / PT-BR):** automatically detects the system locale (`LANG` / `LC_ALL`, defaulting to English) and can be switched directly from the header selector or via `OPENFORTIVPN_TRAY_LANG=en|pt_BR`.

---

## Use Case: OpenWrt + AdGuard Home + WireGuard (Filtered Always-On Network)

This project was battle-tested in a real-world **OpenWrt + AdGuard Home + WireGuard** setup designed to enforce DNS-level content filtering both on the local network and remotely:

* **Router side (OpenWrt):**
  * **AdGuard Home** running directly on the router for DNS filtering and policy enforcement.
  * **DNS masquerade / firewall redirect** forcing all plain DNS queries on the LAN through AdGuard Home.
  * **WireGuard VPN server** hosted on the router so laptops running this manager keep the exact same DNS policy when outside the LAN.
  * **Encrypted DNS blocking** (DoT / known DoH bypasses) and **blocking DNS `HTTPS`/`SVCB` records (`recordtype = 65`)** to prevent Encrypted Client Hello (ECH) / alternative endpoint bypasses and keep domain-based filtering effective.
* **Client side (this project):**
  1. **Always-on filtering without breaking public Wi-Fi:** pointing `DNS` in `wg0.conf` to the router's AdGuard Home combined with a strict `iptables` Kill Switch normally locks out captive-portal Wi-Fi (hotels, airports, cafes). Here, `90-wg0-captive-portal` and `wg0-captive-wait.sh` open a temporary login window until the WireGuard handshake succeeds, then re-apply the Kill Switch and route all DNS queries back through AdGuard Home.
  2. **Coexistence with corporate OpenFortiVPN:** enabling `--set-routes=1` while keeping `--set-dns=0` and `--half-internet-routes=0` in the FortiClient profile lets you reach corporate subnets over `ppp0` while keeping internet traffic and AdGuard Home DNS filtering on `wg0`.
  3. **On-premise bypass (`VPN_HOST`):** when physically connected to the OpenWrt LAN, `VPN_HOST` detection keeps `wg0` disabled automatically since the router already enforces the same AdGuard Home policies locally.
* **Known trade-offs (by design / router hardware limits):**
  * No TLS SNI proxy on the router (due to router CPU/RAM constraints).
  * No firewall blocking of direct IP connections that were not resolved through AdGuard Home.
  * Even with those intentional boundaries, the combination provides a lightweight, practical, and reasonably resilient setup against unwanted or inappropriate content.

---

### 3. Security & Privilege Separation
- **Polkit (`/etc/polkit-1/rules.d/49-openfortivpn-wg-tray.rules`):** allows active local desktop sessions to run without a password prompt only:
  - `/opt/openfortivpn-tray/vpn_runner.py` (FortiClient VPN connect/disconnect)
  - `/usr/local/sbin/wg-control.sh` (WireGuard `start`, and `stop` only when `ALLOW_MANUAL_STOP=1`)
- **Dedicated admin user (`wgadmin`):** `setup-wg-admin.sh` configures a dedicated admin account for `/etc/wireguard/*` and global updates while restricting regular developer accounts to a package-management `sudoers` whitelist (`/etc/sudoers.d/90-dev-packages` for `apt`, `apt-get`, `dpkg`, `snap`, `flatpak`, etc.).

---

## Screenshots

| WireGuard & Network Status | FortiClient / OpenFortiVPN Profiles | System Tray & Context Menu |
| :---: | :---: | :---: |
| ![WireGuard tab](docs/screenshots/wireguard-tab.jpg) | ![FortiClient VPN tab](docs/screenshots/forticlient-tab.png) | ![System tray menu](docs/screenshots/tray-menu.jpg) |

---

## Project Structure

- `main.py`, `ui_main.py`, `vpn_manager.py`, `vpn_runner.py`, `config_manager.py`: PyQt5 application and OpenFortiVPN runner helper.
- `install.sh`: installer for the app, desktop entries, and system scripts/services.
- `setup-wg-admin.sh`: optional post-setup script for dedicated admin (`wgadmin`) and developer `sudoers` whitelist.
- `system/`: system files installed under `/usr/local/sbin/`, `/etc/NetworkManager/dispatcher.d/`, `/etc/systemd/system/`, `/etc/polkit-1/rules.d/`, and `/etc/wireguard/`.
- `android/`: native Kotlin + Jetpack Compose Android client (`com.captiveguard.vpn`) with desktop business-rule parity, Device Owner support (Always-On VPN + Lockdown Kill Switch + anti-bypass), OpenWrt cloud JSON sync by Google account with read-only UI mode, and Google Play 18+ app blocking/removal. See [android/README.md](android/README.md).
- `openwrt/`: lightweight `uhttpd` CGI HTTPS JSON endpoint and helper scripts to serve per-Google-account policies and WireGuard peer configs directly from the OpenWrt router. See [openwrt/README.md](openwrt/README.md).
- `tests/`: unit tests (`config_manager`).

---

## Configuration

1. **WireGuard (`/etc/wireguard/wg0.conf`):**
   - Must be owned by `root:root` with mode `600`.
   - `/etc/wireguard` should have mode `711` (or `755`) so the Qt app can read `trusted-ssids.conf` and `wg-tray.conf` while keeping `wg0.conf` protected.
2. **Manager policy & network parameters (`/etc/wireguard/wg-tray.conf`):**
   - `ALLOW_MANUAL_STOP`: `0` (enforced/corporate, default) or `1` (allow manual stop).
   - `VPN_HOST`: optional hostname/IP of the corporate VPN gateway; if the physical gateway or public IP matches it, `wg0` stays disabled (on-premise detection).
   - `WG_GW`: optional WireGuard tunnel gateway IP for `ping` health checks; leave empty to check `wg0` interface state only.
3. **Trusted SSIDs (`/etc/wireguard/trusted-ssids.conf`):**
   - One SSID per line (blank lines and `#` comments are ignored), mode `644 root:root`.
   - Preserved by `install.sh` on upgrades.

---

## Installation

### Global installation (app + system scripts)
```bash
sudo ./install.sh --global
```
- Installs the app to `/opt/openfortivpn-tray`, desktop shortcuts to `/usr/local/share/applications` and `/etc/xdg/autostart`, and system scripts/services.

### System scripts only
```bash
sudo ./install.sh --system-scripts
```

### Dedicated admin setup (`wgadmin`, optional for managed workstations)
```bash
sudo adduser wgadmin
sudo ./setup-wg-admin.sh --admin-user wgadmin
```

---

## Tests

```bash
python3 -m unittest discover -s tests
```

---

## License

This project is licensed under the **GNU General Public License v3.0 (GPLv3)** — see [LICENSE](LICENSE) for details.
