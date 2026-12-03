#!/bin/bash
TRAY_CONF="/etc/wireguard/wg-tray.conf"
TRUSTED_SSIDS_FILE="/etc/wireguard/trusted-ssids.conf"
CAPTIVE_TIMEOUT_FILE="/etc/wireguard/captive-timeout.conf"
WG_CONF="/etc/wireguard/wg0.conf"
MANUAL_STOP_FILE="/run/wg0-manual-stop"
TRUSTED_FALLBACK_FILE="/run/wg0-trusted-fallback"
CAPTIVE_PID_FILE="/run/wg0-captive-wait.pid"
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
WG_GW=$(read_conf_value "WG_GW" "")
ALLOW_MANUAL_STOP=$(read_conf_value "ALLOW_MANUAL_STOP" "0")
GRACE_SECONDS=300
TRUSTED_CONNECT_TIMEOUT=20
TRUSTED_DROP_FAILS=3
LAST_NET_STATE=""
GRACE_START=0
KILLSWITCH_ACTIVE=0
PPP_IPV4_BLOCK=0
PPP_IPV6_BLOCK=0
AT_HOME=0
WG_EVER_UP=0
WG_FAIL_COUNT=0
CURRENT_SSID=""

get_captive_timeout() {
  local val=300
  if [ -f "$CAPTIVE_TIMEOUT_FILE" ]; then
    local cfg
    cfg=$(tr -dc '0-9' < "$CAPTIVE_TIMEOUT_FILE" 2>/dev/null || true)
    if [ -n "$cfg" ] && [ "$cfg" -ge 60 ] && [ "$cfg" -le 3600 ]; then
      val="$cfg"
    fi
  fi
  echo "$val"
}

is_trusted_ssid() {
  [ -n "$CURRENT_SSID" ] || return 1
  [ -f "$TRUSTED_SSIDS_FILE" ] || return 1
  tr -d '\r' < "$TRUSTED_SSIDS_FILE" | grep -v '^[[:space:]]*\(#\|$\)' | grep -Fxq -- "$CURRENT_SSID"
}

is_captive_waiting() {
  [ -f "$CAPTIVE_PID_FILE" ] || return 1
  local pid
  pid=$(cat "$CAPTIVE_PID_FILE" 2>/dev/null || true)
  [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null
}

apply_killswitch() {
  if [ "$KILLSWITCH_ACTIVE" -eq 0 ]; then
    iptables -C OUTPUT -m mark --mark 0xca6c -j ACCEPT 2>/dev/null || \
      iptables -I OUTPUT 1 -m mark --mark 0xca6c -j ACCEPT
    iptables -C OUTPUT ! -o wg0 -m addrtype ! --dst-type LOCAL -j REJECT 2>/dev/null || \
      iptables -A OUTPUT ! -o wg0 -m addrtype ! --dst-type LOCAL -j REJECT
    KILLSWITCH_ACTIVE=1
  fi
}

allow_dns_probe() {
  iptables -C OUTPUT -p udp --dport 53 -j ACCEPT 2>/dev/null || \
    iptables -I OUTPUT 1 -p udp --dport 53 -j ACCEPT
  iptables -C OUTPUT -p tcp --dport 53 -j ACCEPT 2>/dev/null || \
    iptables -I OUTPUT 1 -p tcp --dport 53 -j ACCEPT
}

remove_dns_probe() {
  while iptables -D OUTPUT -p udp --dport 53 -j ACCEPT 2>/dev/null; do :; done
  while iptables -D OUTPUT -p tcp --dport 53 -j ACCEPT 2>/dev/null; do :; done
}

refresh_wg_endpoint() {
  [ -f "$WG_CONF" ] || return 0
  local peer_key endpoint
  peer_key=$(awk -F= '/^[[:space:]]*PublicKey[[:space:]]*=/{gsub(/[[:space:]]/,"",$2); print $2; exit}' "$WG_CONF")
  endpoint=$(awk -F= '/^[[:space:]]*Endpoint[[:space:]]*=/{gsub(/[[:space:]]/,"",$2); print $2; exit}' "$WG_CONF")
  if [ -n "$peer_key" ] && [ -n "$endpoint" ]; then
    wg set wg0 peer "$peer_key" endpoint "$endpoint" 2>/dev/null || true
  fi
}

remove_killswitch() {
  remove_dns_probe
  while iptables -D OUTPUT ! -o wg0 -m addrtype ! --dst-type LOCAL -j REJECT 2>/dev/null; do :; done
  while iptables -D OUTPUT -m mark --mark 0xca6c -j ACCEPT 2>/dev/null; do :; done
  KILLSWITCH_ACTIVE=0
}

ppp_has_family() {
  local family="$1"
  local iface="ppp0"
  ip -"$family" addr show dev "$iface" scope global 2>/dev/null | grep -q "inet" && \
    ip -"$family" route show dev "$iface" 2>/dev/null | grep -q .
}

apply_ppp_ipv4_block() {
  if [ "$PPP_IPV4_BLOCK" -eq 0 ]; then
    iptables -C OUTPUT ! -o lo -m addrtype ! --dst-type LOCAL -d 0.0.0.0/0 -j REJECT 2>/dev/null || \
      iptables -I OUTPUT 1 ! -o lo -m addrtype ! --dst-type LOCAL -d 0.0.0.0/0 -j REJECT
    PPP_IPV4_BLOCK=1
  fi
}

remove_ppp_ipv4_block() {
  while iptables -D OUTPUT ! -o lo -m addrtype ! --dst-type LOCAL -d 0.0.0.0/0 -j REJECT 2>/dev/null; do :; done
  PPP_IPV4_BLOCK=0
}

apply_ppp_ipv6_block() {
  if [ "$PPP_IPV6_BLOCK" -eq 0 ]; then
    ip6tables -C OUTPUT ! -o lo -m addrtype ! --dst-type LOCAL -d ::/0 -j REJECT 2>/dev/null || \
      ip6tables -I OUTPUT 1 ! -o lo -m addrtype ! --dst-type LOCAL -d ::/0 -j REJECT
    PPP_IPV6_BLOCK=1
  fi
}

remove_ppp_ipv6_block() {
  while ip6tables -D OUTPUT ! -o lo -m addrtype ! --dst-type LOCAL -d ::/0 -j REJECT 2>/dev/null; do :; done
  PPP_IPV6_BLOCK=0
}

stop_wg0_open_network() {
  remove_killswitch
  systemctl stop wg-quick@wg0 2>/dev/null || true
  ip link del wg0 2>/dev/null || true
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

while true; do
  # Mantém exceção para interface ppp+ do openfortivpn quando ativa
  for IFACE in $(ls /sys/class/net/ | grep -E '^ppp[0-9]+$'); do
    iptables -C OUTPUT -o "$IFACE" -j ACCEPT 2>/dev/null || \
      iptables -I OUTPUT 1 -o "$IFACE" -j ACCEPT
  done

  # Se a OpenFortiVPN (ppp0) estiver ativa, pausa wg0 e bloqueia família IP (4/6) sem rota/IP na VPN
  if ip link show ppp0 >/dev/null 2>&1; then
    remove_killswitch
    if systemctl is-active --quiet wg-quick@wg0 || ip link show wg0 >/dev/null 2>&1; then
      logger -t vpn-watchdog "ppp0 ativo; pausando wg0 enquanto FortiVPN estiver conectada."
      systemctl stop wg-quick@wg0 2>/dev/null || true
      ip link del wg0 2>/dev/null || true
    fi
    if ppp_has_family 4; then
      [ "$PPP_IPV4_BLOCK" -eq 1 ] && remove_ppp_ipv4_block
    else
      apply_ppp_ipv4_block
    fi
    if ppp_has_family 6; then
      [ "$PPP_IPV6_BLOCK" -eq 1 ] && remove_ppp_ipv6_block
    else
      apply_ppp_ipv6_block
    fi
    sleep 2
    continue
  fi
  [ "$PPP_IPV4_BLOCK" -eq 1 ] && remove_ppp_ipv4_block
  [ "$PPP_IPV6_BLOCK" -eq 1 ] && remove_ppp_ipv6_block

  # Detecta interface/gateway físico padrão (ignorando wg0 e túneis FortiVPN/ppp)
  DEFAULT_ROUTE=$(ip -4 route show default | grep -Ev "dev (wg|ppp|tun|fct)" | head -n1)
  DEFAULT_GW=$(echo "$DEFAULT_ROUTE" | awk '{print $3}')
  PHYS_IFACE=$(echo "$DEFAULT_ROUTE" | awk '{print $5}')
  CURRENT_SSID=$(/usr/sbin/iwgetid -r 2>/dev/null || true)
  NET_STATE="${DEFAULT_ROUTE}|${CURRENT_SSID}"
  NOW=$(date +%s)
  GRACE_SECONDS=$(get_captive_timeout)

  # Sempre que houver troca de rede física ou SSID (ou na inicialização)
  if [ -n "$DEFAULT_ROUTE" ] && [ -n "$PHYS_IFACE" ] && [ "$NET_STATE" != "$LAST_NET_STATE" ]; then
    # Nova rede/SSID limpa flags de parada para tentar conectar o wg0 por padrão
    rm -f "$MANUAL_STOP_FILE" "$TRUSTED_FALLBACK_FILE"
    WG_EVER_UP=0
    WG_FAIL_COUNT=0
    [ "$GRACE_START" -eq 0 ] && GRACE_START=$NOW
    if is_captive_waiting; then
      remove_killswitch
    else
      stop_wg0_open_network
    fi

    VPN_IP=""
    if [ -n "$VPN_HOST" ]; then
      VPN_IP=$(getent ahostsv4 "$VPN_HOST" | awk '{print $1; exit}')
    fi
    if [ -n "$VPN_IP" ] && [ "$DEFAULT_GW" = "$VPN_IP" ]; then
      LAST_NET_STATE="$NET_STATE"
      GRACE_START=$NOW
      AT_HOME=1
      printf '1\n' > "$AT_HOME_FILE" && chmod 644 "$AT_HOME_FILE" 2>/dev/null || true
      logger -t vpn-watchdog "Gateway padrão (${DEFAULT_GW}) coincide com ${VPN_HOST}; mantendo wg0 desativado."
    elif [ -n "$VPN_HOST" ]; then
      PUBLIC_IP=$(get_public_ip "$PHYS_IFACE" || true)

      if [ -n "$VPN_IP" ] && [ -n "$PUBLIC_IP" ]; then
        LAST_NET_STATE="$NET_STATE"
        GRACE_START=$NOW

        if [ "$VPN_IP" = "$PUBLIC_IP" ]; then
          AT_HOME=1
          printf '1\n' > "$AT_HOME_FILE" && chmod 644 "$AT_HOME_FILE" 2>/dev/null || true
          logger -t vpn-watchdog "IP público (${PUBLIC_IP}) coincide com ${VPN_HOST}; mantendo wg0 desativado."
        else
          AT_HOME=0
          rm -f "$AT_HOME_FILE"
          if ! is_captive_waiting; then
            systemctl start wg-quick@wg0 2>/dev/null || true
          fi
        fi
      else
        # Rede/DNS ainda não prontos: tenta novamente no próximo ciclo
        sleep 3
        continue
      fi
    else
      LAST_NET_STATE="$NET_STATE"
      GRACE_START=$NOW
      AT_HOME=0
      rm -f "$AT_HOME_FILE"
      if ! is_captive_waiting; then
        systemctl start wg-quick@wg0 2>/dev/null || true
      fi
    fi
  fi

  # Se parada manual estiver permitida e ativa, mantém wg0 desligado
  ALLOW_MANUAL_STOP=$(read_conf_value "ALLOW_MANUAL_STOP" "0")
  if [ "$ALLOW_MANUAL_STOP" = "1" ] && [ -f "$MANUAL_STOP_FILE" ]; then
    stop_wg0_open_network
    sleep 3
    continue
  elif [ "$ALLOW_MANUAL_STOP" != "1" ]; then
    rm -f "$MANUAL_STOP_FILE"
  fi
  if [ -f "$TRUSTED_FALLBACK_FILE" ]; then
    if is_trusted_ssid; then
      stop_wg0_open_network
      sleep 3
      continue
    else
      rm -f "$TRUSTED_FALLBACK_FILE"
      GRACE_START=$NOW
      WG_EVER_UP=0
      WG_FAIL_COUNT=0
    fi
  fi

  # Se estiver na mesma rede da VPN, mantém wg0 desligado e rede aberta
  if [ "$AT_HOME" -eq 1 ]; then
    if systemctl is-active --quiet wg-quick@wg0 || ip link show wg0 >/dev/null 2>&1; then
      stop_wg0_open_network
    fi
    sleep 5
    continue
  fi

  # Aguarda caso wg0-captive-wait.sh esteja na janela de login de portal cativo
  if is_captive_waiting; then
    [ "$KILLSWITCH_ACTIVE" -eq 1 ] && remove_killswitch
    sleep 3
    continue
  fi

  # Por padrão sempre tenta manter wg0 ativo
  if ! systemctl is-active --quiet wg-quick@wg0; then
    systemctl start wg-quick@wg0 2>/dev/null || true
  elif ! ip link show wg0 >/dev/null 2>&1; then
    systemctl restart wg-quick@wg0 2>/dev/null || true
  fi

  WG_HEALTHY=0
  if [ -n "$WG_GW" ]; then
    if ping -c 1 -W 2 "$WG_GW" >/dev/null 2>&1; then
      WG_HEALTHY=1
    fi
  elif ip link show wg0 >/dev/null 2>&1; then
    WG_HEALTHY=1
  fi

  if [ "$WG_HEALTHY" -eq 1 ]; then
    WG_EVER_UP=1
    WG_FAIL_COUNT=0
    remove_dns_probe
    apply_killswitch
  else
    WG_FAIL_COUNT=$((WG_FAIL_COUNT + 1))

    if is_trusted_ssid; then
      if { [ "$WG_EVER_UP" -eq 1 ] && [ "$WG_FAIL_COUNT" -ge "$TRUSTED_DROP_FAILS" ]; } || \
         { [ "$WG_EVER_UP" -eq 0 ] && [ $((NOW - GRACE_START)) -ge "$TRUSTED_CONNECT_TIMEOUT" ]; }; then
        logger -t vpn-watchdog "Conexão wg0 falhou/caiu em SSID confiável (${CURRENT_SSID}); liberando navegação normal."
        echo "$CURRENT_SSID" > "$TRUSTED_FALLBACK_FILE"
        stop_wg0_open_network
      fi
    elif [ $((NOW - GRACE_START)) -ge "$GRACE_SECONDS" ]; then
      apply_killswitch
      allow_dns_probe
      if [ $((WG_FAIL_COUNT % 5)) -eq 0 ]; then
        refresh_wg_endpoint
      fi
    fi
  fi

  sleep 3
done
