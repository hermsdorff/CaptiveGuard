#!/bin/bash
set -u

PID_FILE="/run/wg0-captive-wait.pid"
STATUS_FILE="/run/wg0-captive-status"
TRAY_CONF="/etc/wireguard/wg-tray.conf"
WG_CONF="/etc/wireguard/wg0.conf"
TRUSTED_SSIDS_FILE="/etc/wireguard/trusted-ssids.conf"
CAPTIVE_TIMEOUT_FILE="/etc/wireguard/captive-timeout.conf"
TRUSTED_FALLBACK_FILE="/run/wg0-trusted-fallback"
AT_HOME_FILE="/run/wg0-at-home"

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

VPN_HOST=$(read_conf_value "VPN_HOST" "")
TIMEOUT=300
if [ -f "$CAPTIVE_TIMEOUT_FILE" ]; then
  CFG_TIMEOUT=$(tr -dc '0-9' < "$CAPTIVE_TIMEOUT_FILE" 2>/dev/null || true)
  if [ -n "$CFG_TIMEOUT" ] && [ "$CFG_TIMEOUT" -ge 60 ] && [ "$CFG_TIMEOUT" -le 3600 ]; then
    TIMEOUT="$CFG_TIMEOUT"
  fi
fi
INTERVAL=2
CURRENT_SSID=""

is_trusted_ssid() {
  CURRENT_SSID=$(/usr/sbin/iwgetid -r 2>/dev/null || true)
  [ -n "$CURRENT_SSID" ] || return 1
  [ -f "$TRUSTED_SSIDS_FILE" ] || return 1
  tr -d '\r' < "$TRUSTED_SSIDS_FILE" | grep -v '^[[:space:]]*\(#\|$\)' | grep -Fxq -- "$CURRENT_SSID"
}

get_public_ip() {
  local iface="$1"
  local ip=""
  for url in "https://api.ipify.org" "https://ifconfig.me/ip"; do
    ip=$(curl -4 -s --max-time 3 --interface "$iface" "$url" 2>/dev/null | tr -d '[:space:]')
    if [[ "$ip" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
      echo "$ip"
      return 0
    fi
  done
  return 1
}

is_same_vpn_network() {
  [ -n "$VPN_HOST" ] || return 1
  local default_route default_gw phys_iface vpn_ip public_ip
  default_route=$(ip -4 route show default | grep -Ev "dev (wg|ppp|tun|fct)" | head -n1)
  default_gw=$(echo "$default_route" | awk '{print $3}')
  phys_iface=$(echo "$default_route" | awk '{print $5}')
  [ -n "$phys_iface" ] || return 1

  vpn_ip=$(getent ahostsv4 "$VPN_HOST" | awk '{print $1; exit}')
  [ -n "$vpn_ip" ] || return 1

  if [ "$default_gw" = "$vpn_ip" ]; then
    return 0
  fi

  public_ip=$(get_public_ip "$phys_iface" || true)
  [ -n "$public_ip" ] && [ "$public_ip" = "$vpn_ip" ]
}

# Garante apenas uma instância rodando por vez
if [ -f "$PID_FILE" ]; then
  OLD_PID=$(cat "$PID_FILE" 2>/dev/null || true)
  if [ -n "$OLD_PID" ] && kill -0 "$OLD_PID" 2>/dev/null; then
    kill "$OLD_PID" 2>/dev/null || true
    sleep 0.5
  fi
fi
echo $$ > "$PID_FILE"

cleanup() {
  rm -f "$PID_FILE" "$STATUS_FILE"
}
trap cleanup EXIT

write_status() {
  local elapsed="$1"
  local tmp_status="${STATUS_FILE}.tmp"
  printf 'ACTIVE=1\nELAPSED=%s\nTIMEOUT=%s\n' "$elapsed" "$TIMEOUT" > "$tmp_status"
  chmod 644 "$tmp_status" 2>/dev/null || true
  mv -f "$tmp_status" "$STATUS_FILE"
}

remove_killswitch() {
  while iptables -D OUTPUT ! -o wg0 -m addrtype ! --dst-type LOCAL -j REJECT 2>/dev/null; do :; done
  while iptables -D OUTPUT -m mark --mark 0xca6c -j ACCEPT 2>/dev/null; do :; done
}

# Se a OpenFortiVPN (ppp0) estiver ativa, não mexe no wg0
if ip link show ppp0 >/dev/null 2>&1; then
  logger -t wg0-captive "ppp0 ativo; ignorando wg0."
  exit 0
fi

rm -f "$TRUSTED_FALLBACK_FILE" "$AT_HOME_FILE"
logger -t wg0-captive "Rede conectada. Liberando acesso temporário (até ${TIMEOUT}s) até o handshake da VPN..."

# Para o wg-quick@wg0 e remove Kill Switch, rota 0.0.0.0/0 e DNS da VPN
remove_killswitch
systemctl stop wg-quick@wg0 2>/dev/null || true
ip link del wg0 2>/dev/null || true

# Se estiver na mesma rede de VPN_HOST, não ativa o WireGuard
if is_same_vpn_network; then
  printf '1\n' > "$AT_HOME_FILE" && chmod 644 "$AT_HOME_FILE" 2>/dev/null || true
  logger -t wg0-captive "Mesma rede de ${VPN_HOST} detectada; mantendo wg0 desativado."
  exit 0
fi

# Extrai Peer e Endpoint do wg0.conf para tentar handshake sem sequestrar a rota padrão
PEER_KEY=$(awk -F= '/^[[:space:]]*PublicKey[[:space:]]*=/{gsub(/[[:space:]]/,"",$2); print $2; exit}' "$WG_CONF")
ENDPOINT=$(awk -F= '/^[[:space:]]*Endpoint[[:space:]]*=/{gsub(/[[:space:]]/,"",$2); print $2; exit}' "$WG_CONF")

if [ -z "$PEER_KEY" ] || [ -z "$ENDPOINT" ]; then
  logger -t wg0-captive "Não foi possível ler PublicKey/Endpoint. Ativando wg-quick@wg0 imediatamente."
  systemctl start wg-quick@wg0
  exit 0
fi

# Sobe interface WireGuard mínima (sem rotas, sem DNS, sem PostUp/Kill Switch)
setup_temp_wg0() {
  ip link add wg0 type wireguard 2>/dev/null || return 1
  wg setconf wg0 <(wg-quick strip "$WG_CONF") 2>/dev/null || { ip link del wg0 2>/dev/null || true; return 1; }
  wg set wg0 peer "$PEER_KEY" persistent-keepalive 2 2>/dev/null || true
  ip link set wg0 up 2>/dev/null || true
}

setup_temp_wg0 || true

ELAPSED=0
CONNECTED=0
write_status "$ELAPSED"

while [ "$ELAPSED" -lt "$TIMEOUT" ]; do
  write_status "$ELAPSED"
  # Se a OpenFortiVPN conectou durante a espera, aborta sem subir wg0
  if ip link show ppp0 >/dev/null 2>&1; then
    logger -t wg0-captive "ppp0 detectado durante espera; abortando wg0."
    ip link del wg0 2>/dev/null || true
    exit 0
  fi

  # Garante que a interface temporária wg0 exista (auto-recuperação caso seja removida)
  if ! ip link show wg0 >/dev/null 2>&1; then
    setup_temp_wg0 || true
  fi

  # Verifica se houve handshake bem-sucedido (timestamp > 0)
  HS=$(wg show wg0 latest-handshakes 2>/dev/null | awk '{print $2}' | head -n1)
  if [ -n "$HS" ] && [ "$HS" -gt 0 ]; then
    CONNECTED=1
    break
  fi

  # A cada 10s re-aplica o endpoint (útil se o Endpoint for domínio e o DNS só funcionar após login no portal)
  if [ $((ELAPSED % 10)) -eq 0 ] && [ "$ELAPSED" -gt 0 ]; then
    wg set wg0 peer "$PEER_KEY" endpoint "$ENDPOINT" persistent-keepalive 2 2>/dev/null || true
  fi

  sleep "$INTERVAL"
  ELAPSED=$((ELAPSED + INTERVAL))
done

if [ "$CONNECTED" -eq 1 ]; then
  if is_same_vpn_network; then
    printf '1\n' > "$AT_HOME_FILE" && chmod 644 "$AT_HOME_FILE" 2>/dev/null || true
    logger -t wg0-captive "Mesma rede de ${VPN_HOST} confirmada após handshake; removendo wg0 temporário."
    ip link del wg0 2>/dev/null || true
    exit 0
  fi
  logger -t wg0-captive "Handshake da VPN OK em ${ELAPSED}s! Ativando wg-quick@wg0 e bloqueios."
  # O ExecStartPre do override.conf já remove o wg0 de teste antes de subir o wg-quick@wg0 completo
  systemctl start wg-quick@wg0
elif is_trusted_ssid; then
  logger -t wg0-captive "Tempo limite de ${TIMEOUT}s sem handshake em SSID confiável (${CURRENT_SSID}); liberando navegação normal."
  ip link del wg0 2>/dev/null || true
  echo "$CURRENT_SSID" > "$TRUSTED_FALLBACK_FILE"
else
  logger -t wg0-captive "Tempo limite de ${TIMEOUT}s atingido sem handshake. Ativando wg-quick@wg0 e bloqueios."
  systemctl start wg-quick@wg0
fi
