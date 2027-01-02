#!/usr/bin/env python3
"""Generate Android Enterprise QR provisioning artifacts on startup and exec nginx."""

from __future__ import annotations

import base64
import datetime as dt
import hashlib
import html
import json
import os
import subprocess
import sys
from pathlib import Path
from typing import Any

WEB_ROOT = Path("/usr/share/nginx/html")
DEFAULT_APK_PATH = Path("/data/app-release.apk")
DEFAULT_COMPONENT = "com.captiveguard.vpn/com.captiveguard.vpn.admin.CaptiveGuardDeviceAdminReceiver"


def env_bool(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None or not raw.strip():
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def compute_hashes(apk_path: Path) -> tuple[str, str, int, str]:
    hasher = hashlib.sha256()
    size = 0
    with apk_path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            hasher.update(chunk)
            size += len(chunk)
    digest = hasher.digest()
    b64url = base64.urlsafe_b64encode(digest).decode("ascii").rstrip("=")
    hex_digest = digest.hex()
    mtime = dt.datetime.fromtimestamp(apk_path.stat().st_mtime, tz=dt.timezone.utc).strftime(
        "%Y-%m-%d %H:%M UTC"
    )
    return b64url, hex_digest, size, mtime


def format_size(num_bytes: int) -> str:
    value = float(num_bytes)
    for unit in ("B", "KB", "MB", "GB"):
        if value < 1024.0 or unit == "GB":
            return f"{value:.2f} {unit}" if unit != "B" else f"{int(value)} B"
        value /= 1024.0
    return f"{num_bytes} B"


def build_payload(
    checksum_value: str,
    download_url: str,
    *,
    checksum_type: str = "package",
) -> dict[str, Any]:
    component = os.environ.get("PROVISIONING_COMPONENT", DEFAULT_COMPONENT).strip() or DEFAULT_COMPONENT
    leave_system_apps = env_bool("PROVISIONING_LEAVE_SYSTEM_APPS", True)

    if checksum_type == "signature":
        checksum_key = "android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM"
    elif checksum_type == "package":
        checksum_key = "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM"
    else:
        raise ValueError(f"Unsupported PROVISIONING_CHECKSUM_TYPE={checksum_type!r} (expected 'package' or 'signature')")

    payload: dict[str, Any] = {
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME": component,
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": download_url,
        checksum_key: checksum_value,
        "android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED": leave_system_apps,
    }

    wifi_ssid = os.environ.get("PROVISIONING_WIFI_SSID", "").strip()
    if wifi_ssid:
        sec_type = os.environ.get("PROVISIONING_WIFI_SECURITY_TYPE", "WPA").strip().upper() or "WPA"
        payload["android.app.extra.PROVISIONING_WIFI_SSID"] = wifi_ssid
        payload["android.app.extra.PROVISIONING_WIFI_SECURITY_TYPE"] = sec_type
        if env_bool("PROVISIONING_WIFI_HIDDEN", False):
            payload["android.app.extra.PROVISIONING_WIFI_HIDDEN"] = True
        wifi_pass = os.environ.get("PROVISIONING_WIFI_PASSWORD", "")
        if sec_type != "NONE" and wifi_pass:
            payload["android.app.extra.PROVISIONING_WIFI_PASSWORD"] = wifi_pass

    extras: dict[str, Any] = {}
    vpn_host = os.environ.get("PROVISIONING_VPN_HOST", "").strip()
    if vpn_host:
        extras["vpn_host"] = vpn_host
    wg_gw = os.environ.get("PROVISIONING_WG_GW", "").strip()
    if wg_gw:
        extras["wg_gw"] = wg_gw
    trusted_ssids = os.environ.get("PROVISIONING_TRUSTED_SSIDS", "").strip()
    if trusted_ssids:
        extras["trusted_ssids"] = "\n".join(
            item.strip() for item in trusted_ssids.replace(",", "\n").splitlines() if item.strip()
        )
    captive_timeout = os.environ.get("PROVISIONING_CAPTIVE_TIMEOUT", "").strip()
    if captive_timeout:
        extras["captive_timeout_seconds"] = int(captive_timeout)
    if os.environ.get("PROVISIONING_ALLOW_MANUAL_STOP", "").strip():
        extras["allow_manual_stop"] = env_bool("PROVISIONING_ALLOW_MANUAL_STOP", False)

    if extras:
        payload["android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE"] = extras

    return payload


def render_html(
    *,
    download_url: str,
    checksum_b64url: str,
    checksum_hex: str,
    size_str: str,
    mtime: str,
    component: str,
    pretty_json: str,
    is_http: bool,
) -> str:
    warning_html = ""
    if is_http:
        warning_html = (
            '<div class="warn">'
            "<strong>Atenção (HTTP local):</strong> este servidor está configurado com "
            "<code>http://</code> para teste na rede local. No Android Enterprise, o assistente "
            "de setup pode exigir <strong>HTTPS válido</strong> — se necessário, publique este "
            "container atrás de um proxy reverso TLS e defina <code>PROVISIONING_BASE_URL=https://...</code>."
            "</div>"
        )

    esc_url = html.escape(download_url, quote=True)
    esc_b64 = html.escape(checksum_b64url)
    esc_hex = html.escape(checksum_hex)
    esc_size = html.escape(size_str)
    esc_mtime = html.escape(mtime)
    esc_component = html.escape(component)
    esc_json = html.escape(pretty_json)

    return f"""<!doctype html>
<html lang="pt-BR">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>CaptiveGuard — Provisionamento Device Owner</title>
  <style>
    :root {{
      --bg: #0f172a;
      --card: #1e293b;
      --border: #334155;
      --text: #f1f5f9;
      --muted: #94a3b8;
      --accent: #38bdf8;
      --accent-dark: #0284c7;
      --warn-bg: #451a03;
      --warn-border: #d97706;
      --warn-text: #fde68a;
    }}
    * {{ box-sizing: border-box; }}
    body {{
      margin: 0;
      padding: 24px 16px 48px;
      font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
      background: var(--bg);
      color: var(--text);
      line-height: 1.5;
    }}
    .wrap {{
      max-width: 920px;
      margin: 0 auto;
    }}
    header {{
      margin-bottom: 20px;
    }}
    h1 {{
      margin: 0 0 6px;
      font-size: 1.65rem;
    }}
    .subtitle {{
      margin: 0;
      color: var(--muted);
      font-size: 0.95rem;
    }}
    .warn {{
      margin-bottom: 20px;
      padding: 12px 16px;
      background: var(--warn-bg);
      border: 1px solid var(--warn-border);
      border-radius: 10px;
      color: var(--warn-text);
      font-size: 0.9rem;
    }}
    .grid {{
      display: grid;
      grid-template-columns: minmax(280px, 360px) 1fr;
      gap: 20px;
      align-items: start;
    }}
    @media (max-width: 760px) {{
      .grid {{ grid-template-columns: 1fr; }}
    }}
    .card {{
      background: var(--card);
      border: 1px solid var(--border);
      border-radius: 14px;
      padding: 20px;
    }}
    .qr-box {{
      background: #ffffff;
      border-radius: 12px;
      padding: 14px;
      display: flex;
      align-items: center;
      justify-content: center;
      margin-bottom: 16px;
    }}
    .qr-box img {{
      width: 100%;
      max-width: 320px;
      height: auto;
      display: block;
    }}
    .btn-primary {{
      display: block;
      width: 100%;
      text-align: center;
      background: var(--accent-dark);
      color: #ffffff;
      text-decoration: none;
      font-weight: 600;
      padding: 12px 16px;
      border-radius: 10px;
      margin-bottom: 10px;
    }}
    .btn-primary:hover {{
      background: var(--accent);
      color: #0f172a;
    }}
    .links {{
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      justify-content: center;
    }}
    .btn-sec {{
      display: inline-block;
      padding: 6px 12px;
      border-radius: 8px;
      border: 1px solid var(--border);
      color: var(--text);
      text-decoration: none;
      font-size: 0.85rem;
      background: transparent;
      cursor: pointer;
    }}
    .btn-sec:hover {{
      border-color: var(--accent);
      color: var(--accent);
    }}
    h2 {{
      margin: 0 0 12px;
      font-size: 1.1rem;
    }}
    ol {{
      margin: 0 0 18px;
      padding-left: 20px;
      color: var(--text);
      font-size: 0.93rem;
    }}
    li {{ margin-bottom: 6px; }}
    dl {{
      margin: 0;
      display: grid;
      grid-template-columns: 170px 1fr;
      gap: 8px 12px;
      font-size: 0.86rem;
    }}
    @media (max-width: 560px) {{
      dl {{ grid-template-columns: 1fr; gap: 2px; }}
      dd {{ margin-bottom: 10px; }}
    }}
    dt {{ color: var(--muted); }}
    dd {{
      margin: 0;
      word-break: break-all;
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    }}
    .json-head {{
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-bottom: 8px;
    }}
    pre {{
      margin: 0;
      padding: 14px;
      background: #0b1220;
      border: 1px solid var(--border);
      border-radius: 10px;
      overflow-x: auto;
      font-size: 0.82rem;
      line-height: 1.45;
    }}
    .full {{ margin-top: 20px; }}
  </style>
</head>
<body>
  <div class="wrap">
    <header>
      <h1>CaptiveGuard — Provisionamento Device Owner</h1>
      <p class="subtitle">Escaneie o QR Code na tela inicial de um aparelho restaurado para provisionar via Android Enterprise (Fully Managed Device).</p>
    </header>

    {warning_html}

    <div class="grid">
      <section class="card">
        <div class="qr-box">
          <img src="/provisioning-qr.svg" alt="QR Code de provisionamento CaptiveGuard">
        </div>
        <a class="btn-primary" href="/app-release.apk" download="captiveguard-release.apk">
          Baixar APK (app-release.apk)
        </a>
        <div class="links">
          <a class="btn-sec" href="/provisioning-qr.svg" download>QR SVG</a>
          <a class="btn-sec" href="/provisioning-qr.png" download>QR PNG</a>
          <a class="btn-sec" href="/provisioning-qr.json" download>JSON</a>
        </div>
      </section>

      <section class="card">
        <h2>Passo a passo (setup inicial)</h2>
        <ol>
          <li>Com o aparelho novo ou restaurado de fábrica, toque <strong>6 vezes</strong> na tela de boas-vindas para abrir o leitor de QR Code.</li>
          <li>Conecte ao Wi-Fi que alcança este servidor e escaneie o QR Code ao lado.</li>
          <li>Não ative Opções de Desenvolvedor nem Depuração USB.</li>
          <li>Conclua o assistente — o app aplicará o modo <em>Fully Managed Device</em> com Acessibilidade desligada por padrão.</li>
          <li>Adicione a conta pessoal do Google somente depois de finalizar o setup.</li>
        </ol>

        <h2>Metadados do APK</h2>
        <dl>
          <dt>URL no QR Code</dt>
          <dd>{esc_url}</dd>
          <dt>Checksum (Base64url)</dt>
          <dd>{esc_b64}</dd>
          <dt>SHA-256 (hex)</dt>
          <dd>{esc_hex}</dd>
          <dt>Tamanho</dt>
          <dd>{esc_size}</dd>
          <dt>Atualizado em</dt>
          <dd>{esc_mtime}</dd>
          <dt>Componente</dt>
          <dd>{esc_component}</dd>
        </dl>
      </section>
    </div>

    <section class="card full">
      <div class="json-head">
        <h2 style="margin:0;">Payload JSON</h2>
        <button class="btn-sec" type="button" id="copyBtn">Copiar JSON</button>
      </div>
      <pre id="payloadJson">{esc_json}</pre>
    </section>
  </div>
  <script>
    document.getElementById("copyBtn").addEventListener("click", async function () {{
      const text = document.getElementById("payloadJson").textContent;
      try {{
        await navigator.clipboard.writeText(text);
        this.textContent = "Copiado!";
        setTimeout(() => (this.textContent = "Copiar JSON"), 2000);
      }} catch (_) {{
        this.textContent = "Falha ao copiar";
      }}
    }});
  </script>
</body>
</html>
"""


def main() -> int:
    apk_path = Path(os.environ.get("APK_PATH", str(DEFAULT_APK_PATH)))
    if not apk_path.is_file() or apk_path.stat().st_size == 0:
        print(f"ERROR: APK file missing or empty at {apk_path}", file=sys.stderr)
        return 1

    base_url = os.environ.get("PROVISIONING_BASE_URL", "").strip().rstrip("/")
    allow_http = env_bool("PROVISIONING_ALLOW_HTTP", True)
    if not base_url:
        print("ERROR: PROVISIONING_BASE_URL is required (e.g. http://192.168.1.241:8088)", file=sys.stderr)
        return 1
    if base_url.startswith("https://"):
        is_http = False
    elif base_url.startswith("http://") and allow_http:
        is_http = True
    else:
        print(
            f"ERROR: Invalid PROVISIONING_BASE_URL={base_url!r} (PROVISIONING_ALLOW_HTTP={allow_http})",
            file=sys.stderr,
        )
        return 1

    download_url = f"{base_url}/app-release.apk"
    checksum_b64url, checksum_hex, apk_size, mtime = compute_hashes(apk_path)
    checksum_type = os.environ.get("PROVISIONING_CHECKSUM_TYPE", "package").strip().lower() or "package"
    if checksum_type == "signature":
        sig_checksum = os.environ.get("PROVISIONING_SIGNATURE_CHECKSUM", "").strip()
        if not sig_checksum:
            print(
                "ERROR: PROVISIONING_SIGNATURE_CHECKSUM is required when PROVISIONING_CHECKSUM_TYPE=signature",
                file=sys.stderr,
            )
            return 1
        selected_checksum = sig_checksum
    elif checksum_type == "package":
        selected_checksum = checksum_b64url
    else:
        print(
            f"ERROR: Invalid PROVISIONING_CHECKSUM_TYPE={checksum_type!r} (expected 'package' or 'signature')",
            file=sys.stderr,
        )
        return 1

    payload = build_payload(selected_checksum, download_url, checksum_type=checksum_type)
    compact_json = json.dumps(payload, separators=(",", ":"), ensure_ascii=False)
    pretty_json = json.dumps(payload, indent=2, ensure_ascii=False)

    WEB_ROOT.mkdir(parents=True, exist_ok=True)
    (WEB_ROOT / "provisioning-qr.json").write_text(compact_json + "\n", encoding="utf-8")

    subprocess.run(
        ["qrencode", "-l", "M", "-m", "4", "-t", "SVG", "-o", str(WEB_ROOT / "provisioning-qr.svg")],
        input=compact_json.encode("utf-8"),
        check=True,
    )
    subprocess.run(
        ["qrencode", "-l", "M", "-s", "8", "-m", "4", "-t", "PNG", "-o", str(WEB_ROOT / "provisioning-qr.png")],
        input=compact_json.encode("utf-8"),
        check=True,
    )

    component = payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME"]
    page = render_html(
        download_url=download_url,
        checksum_b64url=checksum_b64url,
        checksum_hex=checksum_hex,
        size_str=format_size(apk_size),
        mtime=mtime,
        component=component,
        pretty_json=pretty_json,
        is_http=is_http,
    )
    (WEB_ROOT / "index.html").write_text(page, encoding="utf-8")

    print(f"CaptiveGuard provisioning server ready: {base_url}/")
    print(f"APK download URL: {download_url} ({format_size(apk_size)})")
    print(f"SHA-256 b64url:   {checksum_b64url}")
    sys.stdout.flush()

    os.execvp("nginx", ["nginx", "-g", "daemon off;"])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
