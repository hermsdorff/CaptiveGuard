"""Profile and configuration management for OpenFortiVPN Tray."""

from __future__ import annotations

import json
import os
import stat
import uuid
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import List, Optional


DEFAULT_CONFIG_DIR = Path.home() / ".config" / "openfortivpn-tray"
DEFAULT_PROFILES_FILE = DEFAULT_CONFIG_DIR / "profiles.json"


@dataclass
class VpnProfile:
    """Represents a single OpenFortiVPN connection profile."""

    name: str
    host: str
    port: int = 443
    username: str = ""
    password: str = ""
    realm: str = ""
    trusted_cert: str = ""
    insecure_ssl: bool = False
    pppd_accept_remote: bool = False
    set_routes: bool = True
    half_internet_routes: bool = False
    set_dns: bool = False
    custom_routes: str = ""
    bypass_wg_for_gateway: bool = True
    id: str = field(default_factory=lambda: str(uuid.uuid4()))

    def to_openfortivpn_config(self) -> str:
        """Render an openfortivpn-compatible configuration string."""
        lines = [
            f"host = {self.host.strip()}",
            f"port = {int(self.port)}",
        ]
        if self.username.strip():
            lines.append(f"username = {self.username.strip()}")
        if self.password:
            lines.append(f"password = {self.password}")
        if self.realm.strip():
            lines.append(f"realm = {self.realm.strip()}")
        if self.trusted_cert.strip():
            lines.append(f"trusted-cert = {self.trusted_cert.strip()}")
        if self.insecure_ssl:
            lines.append("insecure-ssl = 1")
        if self.pppd_accept_remote:
            lines.append("pppd-accept-remote = 1")

        # When custom routes are used without server routes, disable set-routes
        use_server_routes = 1 if self.set_routes else 0
        lines.append(f"set-routes = {use_server_routes}")
        lines.append(f"half-internet-routes = {1 if self.half_internet_routes else 0}")
        lines.append(f"set-dns = {1 if self.set_dns else 0}")
        return "\n".join(lines) + "\n"

    def parsed_custom_routes(self) -> List[str]:
        """Return a cleaned list of CIDR/host routes from custom_routes."""
        routes: List[str] = []
        for raw in self.custom_routes.replace(";", ",").replace("\n", ",").split(","):
            item = raw.strip()
            if item:
                routes.append(item)
        return routes


class ConfigManager:
    """Loads and saves VPN profiles with restrictive file permissions."""

    def __init__(self, profiles_path: Optional[Path] = None) -> None:
        self.profiles_path = profiles_path or DEFAULT_PROFILES_FILE
        self.profiles: List[VpnProfile] = []
        self.last_profile_id: Optional[str] = None
        self.load()

    def load(self) -> None:
        """Load profiles from disk, creating an empty store if missing."""
        if not self.profiles_path.exists():
            self.profiles = []
            self.last_profile_id = None
            return

        with self.profiles_path.open("r", encoding="utf-8") as fh:
            data = json.load(fh)

        raw_profiles = data.get("profiles", [])
        self.profiles = [VpnProfile(**item) for item in raw_profiles]
        self.last_profile_id = data.get("last_profile_id")

    def save(self) -> None:
        """Persist profiles to disk with 0700 directory and 0600 file mode."""
        self.profiles_path.parent.mkdir(parents=True, exist_ok=True)
        os.chmod(self.profiles_path.parent, stat.S_IRWXU)

        payload = {
            "last_profile_id": self.last_profile_id,
            "profiles": [asdict(p) for p in self.profiles],
        }
        tmp_path = self.profiles_path.with_suffix(".tmp")
        with tmp_path.open("w", encoding="utf-8") as fh:
            json.dump(payload, fh, indent=2, ensure_ascii=False)
        os.chmod(tmp_path, stat.S_IRUSR | stat.S_IWUSR)
        tmp_path.replace(self.profiles_path)

    def get_by_id(self, profile_id: Optional[str]) -> Optional[VpnProfile]:
        """Find a profile by its unique ID."""
        if not profile_id:
            return None
        for profile in self.profiles:
            if profile.id == profile_id:
                return profile
        return None

    def upsert(self, profile: VpnProfile) -> None:
        """Insert or update a profile and save."""
        for idx, existing in enumerate(self.profiles):
            if existing.id == profile.id:
                self.profiles[idx] = profile
                self.save()
                return
        self.profiles.append(profile)
        self.save()

    def delete(self, profile_id: str) -> bool:
        """Delete a profile by ID and save."""
        before = len(self.profiles)
        self.profiles = [p for p in self.profiles if p.id != profile_id]
        if len(self.profiles) == before:
            return False
        if self.last_profile_id == profile_id:
            self.last_profile_id = self.profiles[0].id if self.profiles else None
        self.save()
        return True
