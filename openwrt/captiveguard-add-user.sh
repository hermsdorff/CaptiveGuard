#!/bin/sh
# Generates /etc/captiveguard/profiles/<email>.json from defaults.json + a WireGuard peer .conf.
# Usage: ./captiveguard-add-user.sh <google-email> <wireguard-peer.conf> [base-dir]
set -eu

if [ "$#" -lt 2 ]; then
    echo "Usage: $0 <google-email> <wireguard-peer.conf> [base-dir]" >&2
    exit 1
fi

RAW_EMAIL="$1"
WG_CONF="$2"
BASE_DIR="${3:-/etc/captiveguard}"
DEFAULTS_FILE="$BASE_DIR/defaults.json"
PROFILES_DIR="$BASE_DIR/profiles"

EMAIL="$(printf '%s' "$RAW_EMAIL" | tr 'A-Z' 'a-z' | tr -d '\r\n' | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')"
if ! printf '%s\n' "$EMAIL" | grep -Eq '^[a-z0-9._+-]+@[a-z0-9.-]+\.[a-z]{2,}$'; then
    echo "Error: invalid email address '$RAW_EMAIL'" >&2
    exit 1
fi

if [ ! -f "$WG_CONF" ]; then
    echo "Error: WireGuard config file not found: $WG_CONF" >&2
    exit 1
fi

mkdir -p "$PROFILES_DIR"
chmod 700 "$PROFILES_DIR"

# Strip Linux-only wg-quick lines and JSON-escape the remaining config into one string.
ESCAPED_WG="$(awk '
  {
    sub(/\r$/, "")
    low = tolower($0)
    if (low ~ /^[[:space:]]*(postup|preup|postdown|predown|saveconfig|table)[[:space:]]*=/) next
    gsub(/\\/, "\\\\")
    gsub(/"/, "\\\"")
    gsub(/\t/, "\\t")
    lines = lines (n++ ? "\\n" : "") $0
  }
  END { printf "%s", lines }
' "$WG_CONF")"

if [ -f "$DEFAULTS_FILE" ]; then
    DEFAULTS_BODY="$(awk '
      {
        sub(/\r$/, "")
        body = body (n++ ? "\n" : "") $0
      }
      END {
        sub(/^[[:space:]]*\{[[:space:]]*/, "", body)
        sub(/[[:space:]]*\}[[:space:]]*$/, "", body)
        printf "%s", body
      }
    ' "$DEFAULTS_FILE")"
else
    DEFAULTS_BODY='"schema_version": 1,
  "vpn_host": "vpn.codicesistemas.com.br",
  "wg_gw": "10.10.10.1",
  "allow_manual_stop": false,
  "captive_timeout_seconds": 300,
  "trusted_ssids": [],
  "adult_app_guard_enabled": true,
  "play_store_country": "BR",
  "play_store_language": "pt_BR",
  "block_mature_17_plus": false,
  "allowlisted_packages": [],
  "disallow_safe_boot": true,
  "disallow_modify_accounts": false,
  "sync_interval_seconds": 900,
  "ui_read_only": true'
fi

OUT_FILE="$PROFILES_DIR/${EMAIL}.json"
TMP_FILE="${OUT_FILE}.tmp"

{
    printf '{\n'
    printf '  "account_email": "%s",\n' "$EMAIL"
    if [ -n "$DEFAULTS_BODY" ]; then
        printf '  %s,\n' "$DEFAULTS_BODY"
    fi
    printf '  "wireguard": {\n'
    printf '    "config_raw": "%s"\n' "$ESCAPED_WG"
    printf '  }\n'
    printf '}\n'
} > "$TMP_FILE"

chmod 600 "$TMP_FILE"
mv -f "$TMP_FILE" "$OUT_FILE"
echo "Created $OUT_FILE (mode 600)"
