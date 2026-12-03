#!/bin/bash
set -euo pipefail

CAPTIVE_TIMEOUT_FILE="/etc/wireguard/captive-timeout.conf"
SECONDS_VAL="${1:-}"

if ! [[ "$SECONDS_VAL" =~ ^[0-9]+$ ]] || [ "$SECONDS_VAL" -lt 60 ] || [ "$SECONDS_VAL" -gt 3600 ]; then
  echo "Uso: $0 <segundos entre 60 e 3600>" >&2
  exit 1
fi

mkdir -p /etc/wireguard
TMP_OUT="$(mktemp)"
printf '%s\n' "$SECONDS_VAL" > "$TMP_OUT"
install -m 644 "$TMP_OUT" "$CAPTIVE_TIMEOUT_FILE"
rm -f "$TMP_OUT"
logger -t wg-save-timeout "Tempo limite de portal cativo atualizado para ${SECONDS_VAL}s."
