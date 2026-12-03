#!/bin/bash
set -euo pipefail

TRUSTED_SSIDS_FILE="/etc/wireguard/trusted-ssids.conf"
SRC_FILE="${1:-}"

if [ -z "$SRC_FILE" ] || [ ! -f "$SRC_FILE" ]; then
  echo "Uso: $0 <arquivo-temporario>" >&2
  exit 1
fi

mkdir -p /etc/wireguard
TMP_OUT="$(mktemp)"
tr -d '\r' < "$SRC_FILE" > "$TMP_OUT"
# Garante quebra de linha final
if [ -s "$TMP_OUT" ] && [ "$(tail -c1 "$TMP_OUT" | wc -l)" -eq 0 ]; then
  echo "" >> "$TMP_OUT"
fi

install -m 644 "$TMP_OUT" "$TRUSTED_SSIDS_FILE"
rm -f "$TMP_OUT"
logger -t wg-save-ssids "Lista de SSIDs confiáveis atualizada em $TRUSTED_SSIDS_FILE."
