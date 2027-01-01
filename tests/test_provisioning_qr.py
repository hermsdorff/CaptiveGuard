import importlib.util
import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT_PATH = Path(__file__).resolve().parent.parent / "android" / "scripts" / "generate_provisioning_qr.py"
SPEC = importlib.util.spec_from_file_location("generate_provisioning_qr", SCRIPT_PATH)
assert SPEC is not None and SPEC.loader is not None
qr_mod = importlib.util.module_from_spec(SPEC)
sys.modules["generate_provisioning_qr"] = qr_mod
SPEC.loader.exec_module(qr_mod)


class ProvisioningQrScriptTest(unittest.TestCase):
    def test_package_checksum_is_unpadded_urlsafe_base64(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "test.apk"
            apk.write_bytes(b"captiveguard-release-apk")
            expected = qr_mod.sha256_urlsafe_b64(b"captiveguard-release-apk")
            actual = qr_mod.compute_package_checksum(apk)
            self.assertEqual(expected, actual)
            self.assertNotIn("=", actual)
            self.assertNotIn("+", actual)
            self.assertNotIn("/", actual)

    def test_parses_active_rotated_signer_sha256(self):
        sample_output = """
Signer (minSdkVersion=33, maxSdkVersion=2147483647) certificate DN: CN=CaptiveGuard Release
Signer (minSdkVersion=33, maxSdkVersion=2147483647) certificate SHA-256 digest: d599b3555b17f72347ceb737d4b1033affb463cb2d0523b4712f6a7889f4910f
Signer (minSdkVersion=24, maxSdkVersion=32) certificate DN: C=US, O=Android, CN=Android Debug
Signer (minSdkVersion=24, maxSdkVersion=32) certificate SHA-256 digest: 7b949b76ddb0a2ee6b76e7a01150469d15f45439b0141dd0af881ce050f45747
"""
        hex_digest = qr_mod.parse_active_signer_sha256_hex(sample_output)
        self.assertEqual(
            "d599b3555b17f72347ceb737d4b1033affb463cb2d0523b4712f6a7889f4910f",
            hex_digest,
        )
        encoded = qr_mod.hex_digest_to_urlsafe_b64(hex_digest)
        self.assertEqual("1ZmzVVsX9yNHzrc31LEDOv-0Y8stBSO0cS9qeIn0kQ8", encoded)

    def test_builds_payload_with_required_keys_and_enforces_https(self):
        checksum = qr_mod.sha256_urlsafe_b64(b"apk")
        payload = qr_mod.build_provisioning_payload(
            component=qr_mod.DEFAULT_COMPONENT,
            download_url="https://example.com/app-release.apk",
            checksum=checksum,
            checksum_type="package",
            leave_all_system_apps_enabled=True,
            admin_extras={"vpn_host": "vpn.example.com", "trusted_ssids": "Office"},
        )
        self.assertEqual(
            qr_mod.DEFAULT_COMPONENT,
            payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME"],
        )
        self.assertEqual(
            "https://example.com/app-release.apk",
            payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION"],
        )
        self.assertEqual(
            checksum,
            payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM"],
        )
        self.assertTrue(payload["android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED"])
        self.assertEqual(
            {"vpn_host": "vpn.example.com", "trusted_ssids": "Office"},
            payload["android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE"],
        )

        with self.assertRaises(ValueError):
            qr_mod.build_provisioning_payload(
                component=qr_mod.DEFAULT_COMPONENT,
                download_url="http://example.com/app-release.apk",
                checksum=checksum,
            )

        ok_http = qr_mod.build_provisioning_payload(
            component=qr_mod.DEFAULT_COMPONENT,
            download_url="http://192.168.1.10/app-release.apk",
            checksum=checksum,
            allow_http=True,
        )
        self.assertEqual(
            "http://192.168.1.10/app-release.apk",
            ok_http["android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION"],
        )

    def test_rejects_secret_keys_in_admin_extras(self):
        checksum = qr_mod.sha256_urlsafe_b64(b"apk")
        for forbidden in ("wg_config", "private_key", "cloud_api_token", "api_token", "admin_pin", "wifi_password"):
            with self.subTest(key=forbidden):
                with self.assertRaises(ValueError):
                    qr_mod.build_provisioning_payload(
                        component=qr_mod.DEFAULT_COMPONENT,
                        download_url="https://example.com/app-release.apk",
                        checksum=checksum,
                        admin_extras={forbidden: "SECRET"},
                    )

    def test_writes_json_svg_and_png_artifacts(self):
        checksum = qr_mod.sha256_urlsafe_b64(b"apk")
        payload = qr_mod.build_provisioning_payload(
            component=qr_mod.DEFAULT_COMPONENT,
            download_url="https://example.com/captiveguard/app-release.apk",
            checksum=checksum,
        )
        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp) / "qr"
            outputs = qr_mod.write_provisioning_artifacts(payload, out_dir, print_terminal=False)

            json_text = outputs["json"].read_text(encoding="utf-8").strip()
            self.assertEqual(payload, json.loads(json_text))
            self.assertIn("<svg", outputs["svg"].read_text(encoding="utf-8"))
            png_bytes = outputs["png"].read_bytes()
            self.assertTrue(png_bytes.startswith(b"\x89PNG\r\n\x1a\n"))


if __name__ == "__main__":
    unittest.main()
