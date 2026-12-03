#!/bin/bash
set -euo pipefail

TRAY_CONF="/etc/wireguard/wg-tray.conf"
TRUSTED_SSIDS_FILE="/etc/wireguard/trusted-ssids.conf"
MANUAL_STOP_FILE="/run/wg0-manual-stop"
TRUSTED_FALLBACK_FILE="/run/wg0-trusted-fallback"
CAPTIVE_PID_FILE="/run/wg0-captive-wait.pid"

read_conf_value() {
  local key="$1"
  local default_val="$2"
  if [ -f "$TRAY_CONF" ]; then
    local val
    val=$(awk -F= -v k="$key" '
      /^[[:space:]]*(#|$)/ { next }
      {
        gsub(/^[[:space:]]+|[[:space:]]+$/, "", $1)
        if ($1 == k) {
          sub(/^[^=]*=/, "", $0)
          gsub(/^[[:space:]]+|[[:space:]]+$/, "", $0)
          gsub(/^["'\'']|["'\'']$/, "", $0)
          print $0
          exit
        }
      }
    ' "$TRAY_CONF" 2>/dev/null || true)
    if [ -n "$val" ]; then
      echo "$val"
      return 0
    fi
  fi
  echo "$default_val"
}

ALLOW_MANUAL_STOP=$(read_conf_value "ALLOW_MANUAL_STOP" "0")

get_current_ssid() {
  /usr/sbin/iwgetid -r 2>/dev/null || true
}

is_trusted_ssid() {
  local ssid="$1"
  [ -n "$ssid" ] || return 1
  [ -f "$TRUSTED_SSIDS_FILE" ] || return 1
  tr -d '\r' < "$TRUSTED_SSIDS_FILE" | grep -v '^[[:space:]]*\(#\|$\)' | grep -Fxq -- "$ssid"
}

remove_killswitch() {
  while iptables -D OUTPUT ! -o wg0 -m addrtype ! --dst-type LOCAL -j REJECT 2>/dev/null; do :; done
  while iptables -D OUTPUT -m mark --mark 0xca6c -j ACCEPT 2>/dev/null; do :; done
}

ACTION="${1:-}"

case "$ACTION" in
  stop)
    if [ "$ALLOW_MANUAL_STOP" != "1" ]; then
      echo "Erro: parada manual do WireGuard está desabilitada por política de segurança." >&2
      logger -t wg-control "Tentativa de parada manual do WireGuard bloqueada por política de segurança."
      exit 1
    fi
    printf '1\n' > "$MANUAL_STOP_FILE"
    chmod 644 "$MANUAL_STOP_FILE" 2>/dev/null || true
    remove_killswitch
    systemctl stop wg-quick@wg0 2>/dev/null || true
    ip link del wg0 2>/dev/null || true
    logger -t wg-control "WireGuard parado manualmente."
    ;;
  start)
    rm -f "$MANUAL_STOP_FILE" "$TRUSTED_FALLBACK_FILE"
    systemctl start wg-quick@wg0
    logger -t wg-control "WireGuard iniciado manualmente."
    ;;
  *)
    echo "Uso: $0 {start|stop}" >&2
    exit 1
    ;;
esac
