"""Unit tests for config_manager."""

from __future__ import annotations

import stat
import tempfile
import unittest
from pathlib import Path

from config_manager import ConfigManager, VpnProfile


class TestConfigManager(unittest.TestCase):
    def test_openfortivpn_config_wireguard_safe_defaults(self) -> None:
        profile = VpnProfile(
            name="Trabalho",
            host="vpn.exemplo.com",
            port=8443,
            username="kleber",
            password="secret",
        )
        cfg = profile.to_openfortivpn_config()
        self.assertIn("host = vpn.exemplo.com", cfg)
        self.assertIn("port = 8443", cfg)
        self.assertIn("username = kleber", cfg)
        self.assertIn("password = secret", cfg)
        self.assertIn("set-routes = 1", cfg)
        self.assertIn("half-internet-routes = 0", cfg)
        self.assertIn("set-dns = 0", cfg)
        self.assertNotIn("insecure-ssl", cfg)
        self.assertNotIn("pppd-accept-remote", cfg)

    def test_insecure_ssl_option(self) -> None:
        profile = VpnProfile(name="Vencido", host="vpn.exemplo.com", insecure_ssl=True)
        self.assertIn("insecure-ssl = 1", profile.to_openfortivpn_config())

    def test_pppd_accept_remote_option(self) -> None:
        profile = VpnProfile(
            name="Salvia", host="vpn.exemplo.com", pppd_accept_remote=True
        )
        self.assertIn("pppd-accept-remote = 1", profile.to_openfortivpn_config())

    def test_parsed_custom_routes(self) -> None:
        profile = VpnProfile(
            name="Teste",
            host="vpn.local",
            custom_routes="10.0.0.0/8, 192.168.50.0/24; 172.16.1.10/32\n",
        )
        self.assertEqual(
            profile.parsed_custom_routes(),
            ["10.0.0.0/8", "192.168.50.0/24", "172.16.1.10/32"],
        )

    def test_save_load_delete_and_permissions(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            path = Path(tmpdir) / "cfg" / "profiles.json"
            mgr = ConfigManager(profiles_path=path)
            p1 = VpnProfile(name="P1", host="a.com", port=443, username="u", password="p")
            mgr.upsert(p1)
            mgr.last_profile_id = p1.id
            mgr.save()

            mode = stat.S_IMODE(path.stat().st_mode)
            self.assertEqual(mode, 0o600)

            mgr2 = ConfigManager(profiles_path=path)
            self.assertEqual(len(mgr2.profiles), 1)
            self.assertEqual(mgr2.profiles[0].host, "a.com")
            self.assertEqual(mgr2.last_profile_id, p1.id)

            self.assertTrue(mgr2.delete(p1.id))
            self.assertEqual(len(mgr2.profiles), 0)


if __name__ == "__main__":
    unittest.main()
