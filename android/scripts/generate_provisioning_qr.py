#!/usr/bin/env python3
"""Generate Android Enterprise QR Code provisioning payload and images for CaptiveGuard.

Computes URL-safe Base64 (unpadded) SHA-256 checksums from the signed release APK,
builds the compact Android Enterprise provisioning JSON payload (without embedding
WireGuard private keys, API tokens, or other long-lived secrets), and renders
SVG/PNG/optional terminal QR codes using libqrencode (with qrencode/qrcode fallbacks).
"""

from __future__ import annotations

import argparse
import base64
import ctypes
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

DEFAULT_COMPONENT = "com.captiveguard.vpn/com.captiveguard.vpn.admin.CaptiveGuardDeviceAdminReceiver"
DEFAULT_APK_PATH = Path("android/app/build/outputs/apk/deviceOwner/release/app-deviceOwner-release.apk")
DEFAULT_OUT_DIR = Path("android/build/provisioning")

FORBIDDEN_EXACT_KEYS = frozenset({
    "wg_config",
    "wireguard",
    "private_key",
    "preshared_key",
    "cloud_api_token",
    "api_token",
    "token",
    "admin_pin",
    "password",
    "wifi_password",
})
FORBIDDEN_SUBSTRINGS = ("secret", "token", "password", "private_key", "preshared_key")

ALLOWLISTED_EXTRA_KEYS = frozenset({
    "vpn_host",
    "wg_gw",
    "trusted_ssids",
    "captive_timeout_seconds",
    "allow_manual_stop",
    "adult_app_guard_enabled",
    "play_store_country",
    "play_store_language",
    "block_mature_17_plus",
    "disallow_safe_boot",
    "disallow_modify_accounts",
    "ui_read_only",
})


def sha256_urlsafe_b64(raw_bytes: bytes) -> str:
    """Return unpadded URL-safe Base64 encoding of SHA-256 digest."""
    digest = hashlib.sha256(raw_bytes).digest()
    return base64.urlsafe_b64encode(digest).decode("ascii").rstrip("=")


def hex_digest_to_urlsafe_b64(hex_digest: str) -> str:
    cleaned = hex_digest.replace(":", "").replace(" ", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", cleaned):
        raise ValueError(f"Expected 64-char SHA-256 hex digest, got: {hex_digest!r}")
    return base64.urlsafe_b64encode(bytes.fromhex(cleaned)).decode("ascii").rstrip("=")


def compute_package_checksum(apk_path: Path) -> str:
    hasher = hashlib.sha256()
    with apk_path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            hasher.update(chunk)
    return base64.urlsafe_b64encode(hasher.digest()).decode("ascii").rstrip("=")


def parse_active_signer_sha256_hex(apksigner_output: str) -> str:
    """Extract active signer's SHA-256 certificate digest from `apksigner verify --print-certs`.

    For v3.1 rotated APKs, multiple signers appear with `minSdkVersion=N`; selects the
    signer with the highest `minSdkVersion`. Falls back to the first SHA-256 cert digest.
    """
    rotated_pattern = re.compile(
        r"Signer \(minSdkVersion=(\d+),.*?\)\s+certificate SHA-256 digest:\s*([0-9a-fA-F:]+)"
    )
    rotated_matches = [(int(sdk), digest) for sdk, digest in rotated_pattern.findall(apksigner_output)]
    if rotated_matches:
        rotated_matches.sort(key=lambda item: item[0], reverse=True)
        return rotated_matches[0][1].replace(":", "").lower()

    fallback = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", apksigner_output)
    if fallback:
        return fallback.group(1).replace(":", "").lower()

    raise ValueError("Could not find certificate SHA-256 digest in apksigner output")


def find_sdk_tool(name: str) -> Path | None:
    which = shutil.which(name)
    if which:
        return Path(which)

    sdk_roots = [
        os.environ.get("ANDROID_HOME"),
        os.environ.get("ANDROID_SDK_ROOT"),
        str(Path.home() / "Android" / "Sdk"),
    ]
    for root in sdk_roots:
        if not root:
            continue
        build_tools = Path(root) / "build-tools"
        if not build_tools.is_dir():
            continue
        versions = sorted(build_tools.iterdir(), key=lambda p: p.name, reverse=True)
        for ver_dir in versions:
            candidate = ver_dir / name
            if candidate.is_file() and os.access(candidate, os.X_OK):
                return candidate
    return None


def verify_apk_and_get_signature_checksum(apk_path: Path, allow_debuggable: bool) -> str | None:
    aapt2 = find_sdk_tool("aapt2")
    if aapt2 is not None and not allow_debuggable:
        badging = subprocess.run(
            [str(aapt2), "dump", "badging", str(apk_path)],
            check=True,
            capture_output=True,
            text=True,
        )
        if re.search(r"\bapplication-debuggable\b", badging.stdout):
            raise ValueError("Refusing debuggable APK; build a release APK or pass --allow-debuggable")

    apksigner = find_sdk_tool("apksigner")
    if apksigner is None:
        return None

    verify = subprocess.run(
        [str(apksigner), "verify", "--print-certs", str(apk_path)],
        capture_output=True,
        text=True,
    )
    if verify.returncode != 0:
        raise ValueError(f"APK signature verification failed:\n{verify.stdout}\n{verify.stderr}")

    hex_digest = parse_active_signer_sha256_hex(verify.stdout)
    return hex_digest_to_urlsafe_b64(hex_digest)


def is_forbidden_secret_key(key: str) -> bool:
    normalized = key.strip().lower()
    if normalized in FORBIDDEN_EXACT_KEYS:
        return True
    return any(sub in normalized for sub in FORBIDDEN_SUBSTRINGS)


def validate_admin_extras(extras: dict[str, Any]) -> dict[str, Any]:
    validated: dict[str, Any] = {}
    for key, value in extras.items():
        clean_key = key.strip().lower()
        if is_forbidden_secret_key(clean_key):
            raise ValueError(f"Secret key is forbidden in QR provisioning payload: {key}")
        if clean_key not in ALLOWLISTED_EXTRA_KEYS:
            raise ValueError(f"Unsupported admin extra key for QR provisioning: {key}")
        validated[clean_key] = value
    return validated


def build_provisioning_payload(
    *,
    component: str,
    download_url: str,
    checksum: str,
    checksum_type: str = "package",
    leave_all_system_apps_enabled: bool = True,
    skip_encryption: bool = False,
    allow_http: bool = False,
    wifi_ssid: str | None = None,
    wifi_security_type: str = "WPA",
    wifi_password: str | None = None,
    wifi_hidden: bool = False,
    admin_extras: dict[str, Any] | None = None,
) -> dict[str, Any]:
    url = download_url.strip()
    if url.startswith("https://"):
        pass
    elif url.startswith("http://") and allow_http:
        pass
    else:
        raise ValueError(f"Download URL must use https:// (got: {url!r}); use --allow-http only for local lab tests")

    if checksum_type == "package":
        checksum_key = "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM"
    elif checksum_type == "signature":
        checksum_key = "android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM"
    else:
        raise ValueError(f"Unsupported checksum_type: {checksum_type}")

    payload: dict[str, Any] = {
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME": component,
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": url,
        checksum_key: checksum,
        "android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED": bool(leave_all_system_apps_enabled),
    }

    if skip_encryption:
        payload["android.app.extra.PROVISIONING_SKIP_ENCRYPTION"] = True

    if wifi_ssid:
        payload["android.app.extra.PROVISIONING_WIFI_SSID"] = wifi_ssid
        payload["android.app.extra.PROVISIONING_WIFI_SECURITY_TYPE"] = wifi_security_type
        if wifi_hidden:
            payload["android.app.extra.PROVISIONING_WIFI_HIDDEN"] = True
        if wifi_security_type != "NONE" and wifi_password:
            payload["android.app.extra.PROVISIONING_WIFI_PASSWORD"] = wifi_password

    if admin_extras:
        payload["android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE"] = validate_admin_extras(admin_extras)

    return payload


def encode_qr_matrix(data: str) -> list[list[bool]]:
    """Encode string into a boolean QR matrix (True = dark module) using libqrencode.so.4."""
    raw = data.encode("utf-8")
    try:
        lib = ctypes.CDLL("libqrencode.so.4")

        class _QRcode(ctypes.Structure):
            _fields_ = [
                ("version", ctypes.c_int),
                ("width", ctypes.c_int),
                ("data", ctypes.POINTER(ctypes.c_ubyte)),
            ]

        lib.QRcode_encodeString.argtypes = [
            ctypes.c_char_p,
            ctypes.c_int,
            ctypes.c_int,
            ctypes.c_int,
            ctypes.c_int,
        ]
        lib.QRcode_encodeString.restype = ctypes.POINTER(_QRcode)
        lib.QRcode_free.argtypes = [ctypes.POINTER(_QRcode)]

        # QR_ECLEVEL_M = 1, QR_MODE_8 = 2, case_sensitive = 1
        qr = lib.QRcode_encodeString(raw, 0, 1, 2, 1)
        if not qr:
            raise RuntimeError("libqrencode failed to encode provisioning payload")
        try:
            width = qr.contents.width
            buf = qr.contents.data
            return [
                [bool(buf[r * width + c] & 1) for c in range(width)]
                for r in range(width)
            ]
        finally:
            lib.QRcode_free(qr)
    except OSError:
        try:
            import qrcode  # type: ignore
        except ImportError as exc:
            raise RuntimeError(
                "No QR library available (expected libqrencode.so.4 or Python package 'qrcode')"
            ) from exc
        qr_obj = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_M, border=0)
        qr_obj.add_data(data)
        qr_obj.make(fit=True)
        return qr_obj.get_matrix()


def render_qr_svg(matrix: list[list[bool]], *, border: int = 4, module_px: int = 8) -> str:
    width = len(matrix)
    total = (width + border * 2) * module_px
    rects: list[str] = []
    for r, row in enumerate(matrix):
        for c, dark in enumerate(row):
            if dark:
                x = (c + border) * module_px
                y = (r + border) * module_px
                rects.append(f'<rect x="{x}" y="{y}" width="{module_px}" height="{module_px}"/>')
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {total} {total}" '
        f'width="{total}" height="{total}" shape-rendering="crispEdges">'
        f'<rect width="100%" height="100%" fill="#ffffff"/>'
        f'<g fill="#000000">{"".join(rects)}</g>'
        f"</svg>\n"
    )


def write_qr_png(matrix: list[list[bool]], out_path: Path, *, border: int = 4, module_px: int = 8) -> None:
    try:
        from PIL import Image
    except ImportError as exc:
        raise RuntimeError("Pillow ('PIL') is required to write PNG QR images") from exc

    width = len(matrix)
    size = (width + border * 2) * module_px
    img = Image.new("1", (size, size), 1)
    pixels = img.load()
    for r, row in enumerate(matrix):
        y0 = (r + border) * module_px
        for c, dark in enumerate(row):
            if not dark:
                continue
            x0 = (c + border) * module_px
            for dy in range(module_px):
                for dx in range(module_px):
                    pixels[x0 + dx, y0 + dy] = 0
    img.save(out_path, format="PNG")


def render_qr_terminal(matrix: list[list[bool]], *, border: int = 2) -> str:
    width = len(matrix)
    padded: list[list[bool]] = [[False] * (width + border * 2) for _ in range(border)]
    for row in matrix:
        padded.append([False] * border + row + [False] * border)
    padded.extend([[False] * (width + border * 2) for _ in range(border)])

    lines: list[str] = []
    for r in range(0, len(padded), 2):
        top = padded[r]
        bottom = padded[r + 1] if r + 1 < len(padded) else [False] * len(top)
        chars: list[str] = []
        for t, b in zip(top, bottom):
            if t and b:
                chars.append("█")
            elif t:
                chars.append("▀")
            elif b:
                chars.append("▄")
            else:
                chars.append(" ")
        lines.append("".join(chars))
    return "\n".join(lines) + "\n"


def write_provisioning_artifacts(
    payload: dict[str, Any],
    out_dir: Path,
    *,
    print_terminal: bool = False,
) -> dict[str, Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    compact_json = json.dumps(payload, separators=(",", ":"), ensure_ascii=False)

    json_path = out_dir / "provisioning-qr.json"
    svg_path = out_dir / "provisioning-qr.svg"
    png_path = out_dir / "provisioning-qr.png"

    json_path.write_text(compact_json + "\n", encoding="utf-8")
    matrix = encode_qr_matrix(compact_json)
    svg_path.write_text(render_qr_svg(matrix), encoding="utf-8")
    write_qr_png(matrix, png_path)

    if print_terminal:
        sys.stdout.write(render_qr_terminal(matrix))

    return {"json": json_path, "svg": svg_path, "png": png_path}


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate Android Enterprise Fully Managed QR provisioning artifacts for CaptiveGuard."
    )
    parser.add_argument("--apk", type=Path, default=DEFAULT_APK_PATH, help="Signed release APK path")
    parser.add_argument("--url", required=True, help="Direct HTTPS URL to the APK accessible during setup")
    parser.add_argument(
        "--checksum-type",
        choices=("package", "signature"),
        default="package",
        help="Use APK SHA-256 package checksum (default) or signing cert SHA-256 signature checksum",
    )
    parser.add_argument("--component", default=DEFAULT_COMPONENT, help="DeviceAdminReceiver component name")
    parser.add_argument(
        "--no-leave-system-apps",
        action="store_true",
        help="Set PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED=false",
    )
    parser.add_argument("--skip-encryption", action="store_true", help="Include PROVISIONING_SKIP_ENCRYPTION=true")
    parser.add_argument("--allow-http", action="store_true", help="Allow http:// URLs for local lab testing only")
    parser.add_argument("--allow-debuggable", action="store_true", help="Permit debuggable APKs (lab only)")

    parser.add_argument("--wifi-ssid", help="Optional temporary setup Wi-Fi SSID")
    parser.add_argument("--wifi-security-type", choices=("WPA", "WEP", "NONE"), default="WPA")
    parser.add_argument("--wifi-hidden", action="store_true")
    parser.add_argument(
        "--wifi-password-stdin",
        action="store_true",
        help="Read setup Wi-Fi password from stdin (avoid embedding long-lived secrets in QR codes)",
    )

    parser.add_argument("--vpn-host", help="Non-secret VPN host extra (optional)")
    parser.add_argument("--wg-gw", help="Non-secret WireGuard gateway IP extra (optional)")
    parser.add_argument("--trusted-ssid", action="append", default=[], help="Non-secret trusted SSID (repeatable)")
    parser.add_argument("--captive-timeout", type=int, help="Captive portal grace timeout in seconds (60-3600)")
    parser.add_argument(
        "--allow-manual-stop",
        action="store_true",
        help="Include allow_manual_stop=true in non-secret admin extras",
    )
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR, help="Output directory for JSON/SVG/PNG")
    parser.add_argument("--no-terminal-qr", action="store_true", help="Do not print Unicode QR to stdout")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if not args.apk.is_file():
        print(f"ERROR: APK not found: {args.apk}", file=sys.stderr)
        return 1

    package_checksum = compute_package_checksum(args.apk)
    signature_checksum = verify_apk_and_get_signature_checksum(args.apk, args.allow_debuggable)

    if args.checksum_type == "signature":
        if not signature_checksum:
            print("ERROR: apksigner is required for --checksum-type signature", file=sys.stderr)
            return 1
        selected_checksum = signature_checksum
    else:
        selected_checksum = package_checksum

    wifi_password: str | None = None
    if args.wifi_password_stdin:
        wifi_password = sys.stdin.readline().rstrip("\r\n")
        if wifi_password:
            print(
                "WARNING: Setup Wi-Fi credentials will be embedded in the QR code; "
                "use a temporary/guest network rather than a long-lived secret.",
                file=sys.stderr,
            )

    extras: dict[str, Any] = {}
    if args.vpn_host:
        extras["vpn_host"] = args.vpn_host.strip()
    if args.wg_gw:
        extras["wg_gw"] = args.wg_gw.strip()
    if args.trusted_ssid:
        extras["trusted_ssids"] = "\n".join(s.strip() for s in args.trusted_ssid if s.strip())
    if args.captive_timeout is not None:
        extras["captive_timeout_seconds"] = args.captive_timeout
    if args.allow_manual_stop:
        extras["allow_manual_stop"] = True

    payload = build_provisioning_payload(
        component=args.component,
        download_url=args.url,
        checksum=selected_checksum,
        checksum_type=args.checksum_type,
        leave_all_system_apps_enabled=not args.no_leave_system_apps,
        skip_encryption=args.skip_encryption,
        allow_http=args.allow_http,
        wifi_ssid=args.wifi_ssid,
        wifi_security_type=args.wifi_security_type,
        wifi_password=wifi_password,
        wifi_hidden=args.wifi_hidden,
        admin_extras=extras or None,
    )

    outputs = write_provisioning_artifacts(
        payload,
        args.out_dir,
        print_terminal=not args.no_terminal_qr,
    )

    print(f"Package checksum (SHA-256 b64url):   {package_checksum}")
    if signature_checksum:
        print(f"Signature checksum (SHA-256 b64url): {signature_checksum}")
    print(f"JSON: {outputs['json']}")
    print(f"SVG:  {outputs['svg']}")
    print(f"PNG:  {outputs['png']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
