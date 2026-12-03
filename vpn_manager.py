"""Qt process controller for OpenFortiVPN and WireGuard status monitoring."""

from __future__ import annotations

import os
import re
import stat
import subprocess
import tempfile
from enum import Enum
from pathlib import Path
from typing import Optional

from PyQt5.QtCore import QObject, QProcess, QTimer, pyqtSignal

from config_manager import DEFAULT_CONFIG_DIR, VpnProfile


class VpnState(str, Enum):
    DISCONNECTED = "disconnected"
    CONNECTING = "connecting"
    CONNECTED = "connected"
    ERROR = "error"


SYSTEM_RUNNER_PATH = Path("/opt/openfortivpn-tray/vpn_runner.py")
LOCAL_RUNNER_PATH = Path(__file__).resolve().parent / "vpn_runner.py"
RUNNER_PATH = SYSTEM_RUNNER_PATH if SYSTEM_RUNNER_PATH.exists() else LOCAL_RUNNER_PATH
WG_CONTROL_PATH = Path("/usr/local/sbin/wg-control.sh")
WG_CONTROL_FALLBACK = Path(__file__).resolve().parent / "system/usr/local/sbin/wg-control.sh"
WG_SAVE_SSIDS_PATH = Path("/usr/local/sbin/wg-save-ssids.sh")
WG_SAVE_SSIDS_FALLBACK = Path(__file__).resolve().parent / "system/usr/local/sbin/wg-save-ssids.sh"
WG_SAVE_TIMEOUT_PATH = Path("/usr/local/sbin/wg-save-timeout.sh")
WG_SAVE_TIMEOUT_FALLBACK = Path(__file__).resolve().parent / "system/usr/local/sbin/wg-save-timeout.sh"
TRUSTED_SSIDS_PATH = Path("/etc/wireguard/trusted-ssids.conf")
TRUSTED_SSIDS_FALLBACK = (
    Path(__file__).resolve().parent / "system/etc/wireguard/trusted-ssids.conf"
)
TRAY_CONF_PATH = Path("/etc/wireguard/wg-tray.conf")
TRAY_CONF_FALLBACK = (
    Path(__file__).resolve().parent / "system/etc/wireguard/wg-tray.conf"
)
CAPTIVE_TIMEOUT_PATH = Path("/etc/wireguard/captive-timeout.conf")
CAPTIVE_STATUS_PATH = Path("/run/wg0-captive-status")
CAPTIVE_PID_PATH = Path("/run/wg0-captive-wait.pid")
AT_HOME_PATH = Path("/run/wg0-at-home")
TRUSTED_CERT_RE = re.compile(
    r"(?:--trusted-cert[= ]\s*|trusted-cert\s*=\s*)([0-9a-fA-F]{64})"
)


class VpnManager(QObject):
    """Manages openfortivpn execution via pkexec + vpn_runner.py."""

    state_changed = pyqtSignal(str)
    log_received = pyqtSignal(str)
    trusted_cert_detected = pyqtSignal(str)
    wg_status_changed = pyqtSignal(bool, str)
    wg_network_changed = pyqtSignal(str, bool)
    wg_network_info_changed = pyqtSignal(dict)
    trusted_ssids_saved = pyqtSignal(bool, str)
    wg_captive_progress = pyqtSignal(bool, int, int)
    captive_timeout_saved = pyqtSignal(bool, str)

    def __init__(self, parent: Optional[QObject] = None) -> None:
        super().__init__(parent)
        self._process: Optional[QProcess] = None
        self._wg_process: Optional[QProcess] = None
        self._ssids_process: Optional[QProcess] = None
        self._ssids_temp_path: Optional[Path] = None
        self._timeout_process: Optional[QProcess] = None
        self._state: VpnState = VpnState.DISCONNECTED
        self._temp_config_path: Optional[Path] = None
        self._active_profile_name: str = ""
        self._log_file_path: Path = DEFAULT_CONFIG_DIR / "vpn.log"

        self._wg_timer = QTimer(self)
        self._wg_timer.setInterval(4000)
        self._wg_timer.timeout.connect(self.check_wireguard_status)
        self._wg_timer.start()

        self._captive_timer = QTimer(self)
        self._captive_timer.setInterval(1000)
        self._captive_timer.timeout.connect(self.check_captive_status)
        self._captive_timer.start()

    @property
    def state(self) -> VpnState:
        return self._state

    @property
    def active_profile_name(self) -> str:
        return self._active_profile_name

    def _set_state(self, new_state: VpnState) -> None:
        if self._state != new_state:
            self._state = new_state
            self.state_changed.emit(new_state.value)

    def get_current_ssid(self) -> str:
        """Return the active Wi-Fi SSID, or empty string if unavailable."""
        for cmd in ("/usr/sbin/iwgetid", "iwgetid"):
            try:
                out = subprocess.check_output(
                    [cmd, "-r"],
                    text=True,
                    stderr=subprocess.DEVNULL,
                )
                return out.strip()
            except (subprocess.SubprocessError, FileNotFoundError):
                continue
        return ""

    def load_trusted_ssids(self) -> set[str]:
        """Load trusted SSIDs from system config (with repo fallback)."""
        conf_path = TRUSTED_SSIDS_PATH if TRUSTED_SSIDS_PATH.exists() else TRUSTED_SSIDS_FALLBACK
        if not conf_path.exists():
            return set()
        try:
            ssids: set[str] = set()
            for raw in conf_path.read_text(encoding="utf-8").splitlines():
                line = raw.strip()
                if line and not line.startswith("#"):
                    ssids.add(line)
            return ssids
        except OSError:
            return set()

    def is_current_ssid_trusted(self) -> tuple[str, bool]:
        """Return (current_ssid, is_trusted)."""
        ssid = self.get_current_ssid()
        if not ssid:
            return "", False
        return ssid, ssid in self.load_trusted_ssids()

    def get_network_info(self) -> dict[str, str]:
        """Collect current network and WireGuard parameters without requiring root."""
        ssid, is_trusted = self.is_current_ssid_trusted()
        trusted_list = sorted(self.load_trusted_ssids())

        phys_iface = ""
        gateway = ""
        try:
            routes = subprocess.check_output(
                ["ip", "-4", "route", "show", "default"],
                text=True,
                stderr=subprocess.DEVNULL,
            )
            for line in routes.splitlines():
                parts = line.split()
                if "dev" in parts:
                    dev_idx = parts.index("dev") + 1
                    dev = parts[dev_idx] if dev_idx < len(parts) else ""
                    if dev == "wg0":
                        continue
                    phys_iface = dev
                    if "via" in parts:
                        via_idx = parts.index("via") + 1
                        gateway = parts[via_idx] if via_idx < len(parts) else ""
                    break
        except subprocess.SubprocessError:
            pass

        local_ip = self._get_iface_ipv4(phys_iface) if phys_iface else ""
        wg_ip = self._get_iface_ipv4("wg0")
        dns_servers = self._get_resolv_dns()

        return {
            "ssid": ssid,
            "is_trusted": "1" if is_trusted else "0",
            "is_same_vpn_network": "1" if AT_HOME_PATH.exists() else "0",
            "trusted_ssids": "\n".join(trusted_list),
            "phys_iface": phys_iface or "-",
            "gateway": gateway or "-",
            "local_ip": local_ip or "-",
            "wg_ip": wg_ip or "-",
            "dns": ", ".join(dns_servers) if dns_servers else "-",
        }

    def _get_iface_ipv4(self, iface: str) -> str:
        if not iface:
            return ""
        try:
            out = subprocess.check_output(
                ["ip", "-4", "-o", "addr", "show", "dev", iface, "scope", "global"],
                text=True,
                stderr=subprocess.DEVNULL,
            )
            for line in out.splitlines():
                parts = line.split()
                if "inet" in parts:
                    idx = parts.index("inet") + 1
                    if idx < len(parts):
                        return parts[idx]
        except subprocess.SubprocessError:
            pass
        return ""

    def _get_resolv_dns(self) -> list[str]:
        resolv = Path("/etc/resolv.conf")
        if not resolv.exists():
            return []
        servers: list[str] = []
        try:
            for raw in resolv.read_text(encoding="utf-8", errors="replace").splitlines():
                line = raw.strip()
                if line.startswith("nameserver"):
                    parts = line.split()
                    if len(parts) >= 2:
                        servers.append(parts[1])
        except OSError:
            pass
        return servers

    def check_wireguard_status(self) -> None:
        """Check active WireGuard interfaces and trusted SSID status without root."""
        info = self.get_network_info()
        ssid = info["ssid"]
        is_trusted = info["is_trusted"] == "1"
        self.wg_network_changed.emit(ssid, is_trusted)
        self.wg_network_info_changed.emit(info)

        try:
            out = subprocess.check_output(
                ["ip", "-o", "link", "show", "type", "wireguard"],
                text=True,
                stderr=subprocess.DEVNULL,
            )
            interfaces = []
            for line in out.splitlines():
                parts = line.split(":")
                if len(parts) >= 2:
                    interfaces.append(parts[1].strip())
            if interfaces:
                self.wg_status_changed.emit(True, ", ".join(interfaces))
            else:
                self.wg_status_changed.emit(False, "")
        except subprocess.SubprocessError:
            self.wg_status_changed.emit(False, "")
        self.check_captive_status()

    def check_captive_status(self) -> None:
        """Read /run/wg0-captive-status and emit progress for the tray ring."""
        if not CAPTIVE_STATUS_PATH.exists() or not CAPTIVE_PID_PATH.exists():
            self.wg_captive_progress.emit(False, 0, 0)
            return
        try:
            pid_str = CAPTIVE_PID_PATH.read_text(encoding="utf-8").strip()
            if not pid_str.isdigit() or not Path(f"/proc/{pid_str}").exists():
                self.wg_captive_progress.emit(False, 0, 0)
                return
            data: dict[str, int] = {}
            for line in CAPTIVE_STATUS_PATH.read_text(encoding="utf-8").splitlines():
                if "=" in line:
                    k, v = line.split("=", 1)
                    if v.strip().isdigit():
                        data[k.strip()] = int(v.strip())
            active = data.get("ACTIVE", 0) == 1
            elapsed = data.get("ELAPSED", 0)
            timeout = data.get("TIMEOUT", 300)
            self.wg_captive_progress.emit(active, elapsed, timeout)
        except OSError:
            self.wg_captive_progress.emit(False, 0, 0)

    def read_captive_timeout_seconds(self) -> int:
        """Return configured captive-portal timeout in seconds (default 300)."""
        if CAPTIVE_TIMEOUT_PATH.exists():
            try:
                raw = CAPTIVE_TIMEOUT_PATH.read_text(encoding="utf-8").strip()
                val = int(raw)
                if 60 <= val <= 3600:
                    return val
            except (OSError, ValueError):
                pass
        return 300

    def save_captive_timeout_seconds(self, seconds: int) -> None:
        """Persist captive-portal timeout in /etc/wireguard/captive-timeout.conf via pkexec."""
        if self._timeout_process is not None and self._timeout_process.state() != QProcess.NotRunning:
            self.captive_timeout_saved.emit(False, "Já existe um salvamento em andamento.")
            return
        script = WG_SAVE_TIMEOUT_PATH if WG_SAVE_TIMEOUT_PATH.exists() else WG_SAVE_TIMEOUT_FALLBACK
        if not script.exists():
            self.captive_timeout_saved.emit(False, f"Script não encontrado: {script}")
            return

        self._emit_log(
            f"[app] Solicitando autenticação de administrador para salvar tempo limite ({seconds}s)..."
        )
        self._timeout_process = QProcess(self)
        self._timeout_process.setProcessChannelMode(QProcess.MergedChannels)
        self._timeout_process.finished.connect(self._on_save_timeout_finished)
        self._timeout_process.start("pkexec", [str(script), str(seconds)])

    def _on_save_timeout_finished(self, exit_code: int, _exit_status: QProcess.ExitStatus) -> None:
        err_output = ""
        if self._timeout_process is not None:
            err_output = bytes(self._timeout_process.readAllStandardOutput()).decode(
                "utf-8", errors="replace"
            ).strip()
        if exit_code == 0:
            self._emit_log("[app] Tempo limite de portal cativo salvo com sucesso.")
            self.captive_timeout_saved.emit(True, "Tempo limite atualizado com sucesso.")
        elif exit_code in (126, 127):
            msg = "Autenticação de administrador cancelada ou negada."
            self._emit_log(f"[app] {msg}")
            self.captive_timeout_saved.emit(False, msg)
        else:
            msg = err_output or f"Falha ao salvar tempo limite (código {exit_code})."
            self._emit_log(f"[app] {msg}")
            self.captive_timeout_saved.emit(False, msg)

    def read_trusted_ssids_raw(self) -> str:
        """Return raw text of trusted-ssids.conf for editing."""
        conf_path = TRUSTED_SSIDS_PATH if TRUSTED_SSIDS_PATH.exists() else TRUSTED_SSIDS_FALLBACK
        if not conf_path.exists():
            return ""
        try:
            return conf_path.read_text(encoding="utf-8")
        except OSError:
            return ""

    def save_trusted_ssids(self, content: str) -> None:
        """Save trusted-ssids.conf via pkexec (requires admin authentication)."""
        if self._ssids_process is not None and self._ssids_process.state() != QProcess.NotRunning:
            self._emit_log("[app] Já existe uma gravação de SSIDs em andamento.")
            return

        script = WG_SAVE_SSIDS_PATH if WG_SAVE_SSIDS_PATH.exists() else WG_SAVE_SSIDS_FALLBACK
        if not script.exists():
            self.trusted_ssids_saved.emit(False, f"Script não encontrado: {script}")
            return

        fd, tmp_name = tempfile.mkstemp(prefix="wg_trusted_ssids_", suffix=".conf")
        self._ssids_temp_path = Path(tmp_name)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as fh:
                fh.write(content)
            os.chmod(self._ssids_temp_path, 0o644)
        except OSError as exc:
            self.trusted_ssids_saved.emit(False, f"Erro ao preparar arquivo temporário: {exc}")
            return

        self._emit_log("[app] Solicitando autenticação de administrador para salvar SSIDs confiáveis...")
        self._ssids_process = QProcess(self)
        self._ssids_process.setProcessChannelMode(QProcess.MergedChannels)
        self._ssids_process.finished.connect(self._on_save_ssids_finished)
        self._ssids_process.start("pkexec", [str(script), str(self._ssids_temp_path)])

    def _on_save_ssids_finished(self, exit_code: int, _exit_status: QProcess.ExitStatus) -> None:
        err_output = ""
        if self._ssids_process is not None:
            err_output = bytes(self._ssids_process.readAllStandardOutput()).decode(
                "utf-8", errors="replace"
            ).strip()

        if self._ssids_temp_path and self._ssids_temp_path.exists():
            try:
                self._ssids_temp_path.unlink()
            except OSError:
                pass
        self._ssids_temp_path = None

        if exit_code == 0:
            self._emit_log("[app] SSIDs confiáveis salvos com sucesso.")
            self.trusted_ssids_saved.emit(True, "SSIDs confiáveis atualizados com sucesso.")
            self.check_wireguard_status()
        elif exit_code in (126, 127):
            msg = "Autenticação de administrador cancelada ou negada."
            self._emit_log(f"[app] {msg}")
            self.trusted_ssids_saved.emit(False, msg)
        else:
            msg = err_output or f"Falha ao salvar SSIDs (código {exit_code})."
            self._emit_log(f"[app] {msg}")
            self.trusted_ssids_saved.emit(False, msg)

    def is_manual_stop_allowed(self) -> bool:
        """Return True when ALLOW_MANUAL_STOP=1 in wg-tray.conf."""
        path = TRAY_CONF_PATH if TRAY_CONF_PATH.exists() else TRAY_CONF_FALLBACK
        if not path.exists():
            return False
        try:
            for raw_line in path.read_text(encoding="utf-8", errors="replace").splitlines():
                line = raw_line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                key, val = line.split("=", 1)
                if key.strip() == "ALLOW_MANUAL_STOP":
                    cleaned = val.strip().strip("\"'")
                    return cleaned == "1"
        except OSError:
            return False
        return False

    def stop_wireguard(self) -> None:
        """Stop WireGuard when allowed by wg-tray.conf policy."""
        if self.is_manual_stop_allowed():
            self._run_wg_control("stop")
            return
        self._emit_log(
            "[app] Parada manual do WireGuard bloqueada: a desativação pela interface foi desabilitada por segurança."
        )

    def start_wireguard(self) -> None:
        """Start WireGuard via pkexec + wg-control.sh."""
        self._run_wg_control("start")

    def _run_wg_control(self, action: str) -> None:
        if self._wg_process is not None and self._wg_process.state() != QProcess.NotRunning:
            self._emit_log("[app] Operação do WireGuard já está em andamento.")
            return

        script = WG_CONTROL_PATH if WG_CONTROL_PATH.exists() else WG_CONTROL_FALLBACK
        if not script.exists():
            self._emit_log(f"[app] Script não encontrado: {script}")
            return

        self._emit_log(
            f"[app] {'Parando' if action == 'stop' else 'Iniciando'} WireGuard..."
        )
        self._wg_process = QProcess(self)
        self._wg_process.setProcessChannelMode(QProcess.MergedChannels)
        self._wg_process.readyReadStandardOutput.connect(self._on_wg_output)
        self._wg_process.finished.connect(self._on_wg_finished)
        self._wg_process.start("pkexec", [str(script), action])

    def _on_wg_output(self) -> None:
        if self._wg_process is None:
            return
        raw = bytes(self._wg_process.readAllStandardOutput()).decode("utf-8", errors="replace")
        for line in raw.splitlines():
            if line.strip():
                self._emit_log(f"[wg] {line}")

    def _on_wg_finished(self, exit_code: int, _exit_status: QProcess.ExitStatus) -> None:
        if exit_code in (126, 127):
            self._emit_log("[app] Autenticação cancelada ou negada para controle do WireGuard.")
        elif exit_code != 0:
            self._emit_log(f"[app] Controle do WireGuard retornou código {exit_code}.")
        self.check_wireguard_status()

    def connect_profile(self, profile: VpnProfile) -> None:
        """Start openfortivpn for the given profile."""
        if self._process is not None and self._process.state() != QProcess.NotRunning:
            self._emit_log("[app] Já existe uma conexão em andamento.")
            return

        if not profile.host.strip():
            self._emit_log("[app] Erro: URL / Host não informado.")
            self._set_state(VpnState.ERROR)
            return

        fd, tmp_name = tempfile.mkstemp(prefix="openfortivpn_", suffix=".conf")
        self._temp_config_path = Path(tmp_name)
        try:
            with os.fdopen(fd, "w", encoding="utf-8") as fh:
                fh.write(profile.to_openfortivpn_config())
            os.chmod(self._temp_config_path, stat.S_IRUSR | stat.S_IWUSR)
        except OSError as exc:
            self._emit_log(f"[app] Erro ao criar arquivo temporário: {exc}")
            self._set_state(VpnState.ERROR)
            return

        self._active_profile_name = profile.name
        self._set_state(VpnState.CONNECTING)
        self._emit_log(
            f"[app] Conectando '{profile.name}' ({profile.host}:{profile.port})..."
        )

        args = [
            str(RUNNER_PATH),
            "--config",
            str(self._temp_config_path),
            "--host",
            profile.host.strip(),
        ]
        if profile.bypass_wg_for_gateway:
            args.append("--bypass-wg")
        for route in profile.parsed_custom_routes():
            args.extend(["--custom-route", route])

        self._process = QProcess(self)
        self._process.setProcessChannelMode(QProcess.MergedChannels)
        self._process.readyReadStandardOutput.connect(self._on_output)
        self._process.finished.connect(self._on_finished)
        self._process.errorOccurred.connect(self._on_error)
        self._process.start("pkexec", args)

    def disconnect_vpn(self) -> None:
        """Signal the root runner to terminate openfortivpn cleanly."""
        if self._process is None or self._process.state() == QProcess.NotRunning:
            self._set_state(VpnState.DISCONNECTED)
            return

        self._emit_log("[app] Encerrando conexão FortiVPN...")
        self._process.write(b"QUIT\n")
        self._process.closeWriteChannel()

    def _emit_log(self, line: str) -> None:
        self.log_received.emit(line)
        try:
            self._log_file_path.parent.mkdir(parents=True, exist_ok=True)
            with self._log_file_path.open("a", encoding="utf-8") as fh:
                fh.write(line + "\n")
        except OSError:
            pass

    def _on_output(self) -> None:
        if self._process is None:
            return
        raw = bytes(self._process.readAllStandardOutput()).decode("utf-8", errors="replace")
        for line in raw.splitlines():
            self._emit_log(line)
            if "Tunnel is up and running" in line:
                self._set_state(VpnState.CONNECTED)
            cert_match = TRUSTED_CERT_RE.search(line)
            if cert_match:
                self.trusted_cert_detected.emit(cert_match.group(1))

    def _on_error(self, _error: QProcess.ProcessError) -> None:
        if self._process is not None:
            self._emit_log(f"[app] Erro de processo: {self._process.errorString()}")
        self._cleanup_temp_file()
        self._set_state(VpnState.ERROR)

    def _on_finished(self, exit_code: int, _exit_status: QProcess.ExitStatus) -> None:
        self._cleanup_temp_file()
        if exit_code == 126 or exit_code == 127:
            self._emit_log(
                "[app] Autenticação cancelada ou negada pelo usuário."
            )
            self._set_state(VpnState.DISCONNECTED)
        elif exit_code != 0 and self._state == VpnState.CONNECTING:
            self._emit_log(f"[app] openfortivpn encerrou com código {exit_code}.")
            self._set_state(VpnState.ERROR)
        else:
            self._emit_log(f"[app] Desconectado (código {exit_code}).")
            self._set_state(VpnState.DISCONNECTED)
        self._active_profile_name = ""
        self.check_wireguard_status()

    def _cleanup_temp_file(self) -> None:
        if self._temp_config_path and self._temp_config_path.exists():
            try:
                self._temp_config_path.unlink()
            except OSError:
                pass
        self._temp_config_path = None
