#!/bin/sh
# Installs the CaptiveGuard HTTPS JSON config API on an OpenWrt router using uhttpd.
# Security model: listens ONLY on internal LAN + WireGuard (wg0) IPs — NEVER exposed on WAN.
# Strictly additive: does NOT touch existing dnsmasq, AdGuard Home, or nftables rules.
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
BASE_DIR="/etc/captiveguard"
PROFILES_DIR="$BASE_DIR/profiles"
TOKEN_FILE="$BASE_DIR/api-token"
WWW_DIR="/www/captiveguard"
CGI_DST="$WWW_DIR/cgi-bin/captiveguard-config"
PORT="${CAPTIVEGUARD_API_PORT:-8443}"
HOST="${CAPTIVEGUARD_DOMAIN:-vpn.codicesistemas.com.br}"
CERT_FILE="${CAPTIVEGUARD_CERT:-$BASE_DIR/api.crt}"
KEY_FILE="${CAPTIVEGUARD_KEY:-$BASE_DIR/api.key}"

# Determine internal-only listen IPs (LAN + WireGuard wg0)
LISTEN_IPS="${CAPTIVEGUARD_LISTEN_IPS:-}"
if [ -z "$LISTEN_IPS" ]; then
    LAN_IP=""
    WG_IP=""
    if command -v uci >/dev/null 2>&1; then
        LAN_IP="$(uci -q get network.lan.ipaddr 2>/dev/null | awk '{print $1}' | cut -d/ -f1 || true)"
        WG_IP="$(uci -q get network.wg0.addresses 2>/dev/null | awk '{print $1}' | cut -d/ -f1 || true)"
    fi
    if [ -z "$WG_IP" ] && command -v ip >/dev/null 2>&1; then
        WG_IP="$(ip -4 -o addr show dev wg0 2>/dev/null | awk '{print $4}' | cut -d/ -f1 | head -n1 || true)"
    fi
    for candidate in $WG_IP $LAN_IP; do
        case " $LISTEN_IPS " in
            *" $candidate "*) ;;
            *) LISTEN_IPS="${LISTEN_IPS:+$LISTEN_IPS }$candidate" ;;
        esac
    done
fi

if [ -z "$LISTEN_IPS" ]; then
    LISTEN_IPS="10.10.10.1"
fi

PRIMARY_IP="$(printf '%s\n' "$LISTEN_IPS" | awk '{print $1}')"

# Build Subject Alternative Name list for self-signed cert
SAN="DNS:${HOST}"
for ip in $LISTEN_IPS; do
    SAN="${SAN},IP:${ip}"
done

mkdir -p "$PROFILES_DIR" "$WWW_DIR/cgi-bin"
chmod 700 "$BASE_DIR" "$PROFILES_DIR"

# Install CGI script and persistent user helper script
cp "$SCRIPT_DIR/www/cgi-bin/captiveguard-config" "$CGI_DST"
chmod 755 "$CGI_DST"
if [ -f "$SCRIPT_DIR/captiveguard-add-user.sh" ]; then
    cp "$SCRIPT_DIR/captiveguard-add-user.sh" "$BASE_DIR/add-user.sh"
    chmod 700 "$BASE_DIR/add-user.sh"
fi
if [ -f "$SCRIPT_DIR/captiveguard-provision-user.sh" ]; then
    cp "$SCRIPT_DIR/captiveguard-provision-user.sh" "$BASE_DIR/provision-user.sh"
    chmod 700 "$BASE_DIR/provision-user.sh"
fi

# Generate Bearer token if not already present
if [ ! -f "$TOKEN_FILE" ]; then
    if command -v openssl >/dev/null 2>&1; then
        openssl rand -hex 32 > "$TOKEN_FILE"
    else
        head -c 32 /dev/urandom | hexdump -v -e '/1 "%02x"' > "$TOKEN_FILE"
        echo "" >> "$TOKEN_FILE"
    fi
    chmod 600 "$TOKEN_FILE"
    echo "Generated new API token in $TOKEN_FILE"
fi

# Copy example defaults if missing
if [ ! -f "$BASE_DIR/defaults.json" ] && [ -f "$SCRIPT_DIR/etc/captiveguard/defaults.json.example" ]; then
    cp "$SCRIPT_DIR/etc/captiveguard/defaults.json.example" "$BASE_DIR/defaults.json"
    chmod 600 "$BASE_DIR/defaults.json"
    echo "Created $BASE_DIR/defaults.json from example — edit as needed."
fi

# Generate self-signed cert only if no cert/key is already present
if [ ! -f "$CERT_FILE" ] || [ ! -f "$KEY_FILE" ]; then
    if command -v openssl >/dev/null 2>&1; then
        openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
            -keyout "$KEY_FILE" -out "$CERT_FILE" -days 3650 \
            -subj "/CN=${PRIMARY_IP}" -addext "subjectAltName=${SAN}" >/dev/null 2>&1 || \
        openssl req -x509 -newkey rsa:2048 -nodes \
            -keyout "$KEY_FILE" -out "$CERT_FILE" -days 3650 \
            -subj "/CN=${PRIMARY_IP}"
        chmod 600 "$KEY_FILE"
        chmod 644 "$CERT_FILE"
        echo "Generated self-signed TLS certificate at $CERT_FILE (SAN=${SAN})"
    elif command -v px5g >/dev/null 2>&1; then
        px5g selfsigned -der -days 3650 -newkey ec -pkeyopt ec_paramgen_curve:P-256 \
            -keyout "$KEY_FILE" -out "$CERT_FILE" \
            -subj "/CN=${PRIMARY_IP}" >/dev/null 2>&1
        chmod 600 "$KEY_FILE"
        chmod 644 "$CERT_FILE"
        echo "Generated self-signed TLS certificate via px5g at $CERT_FILE"
    else
        echo "WARNING: neither openssl nor px5g found. Provide CERT_FILE and KEY_FILE manually." >&2
    fi
fi

# Configure dedicated HTTPS-only uhttpd instance bound strictly to internal IPs
if command -v uci >/dev/null 2>&1; then
    uci -q delete uhttpd.captiveguard_api || true
    uci set uhttpd.captiveguard_api=uhttpd
    for ip in $LISTEN_IPS; do
        uci add_list uhttpd.captiveguard_api.listen_https="${ip}:${PORT}"
    done
    uci set uhttpd.captiveguard_api.home="$WWW_DIR"
    uci set uhttpd.captiveguard_api.cgi_prefix="/cgi-bin"
    uci set uhttpd.captiveguard_api.cert="$CERT_FILE"
    uci set uhttpd.captiveguard_api.key="$KEY_FILE"
    uci set uhttpd.captiveguard_api.redirect_https="0"
    uci set uhttpd.captiveguard_api.no_dirlists="1"
    uci set uhttpd.captiveguard_api.script_timeout="30"
    uci set uhttpd.captiveguard_api.network_timeout="30"
    uci commit uhttpd
    /etc/init.d/uhttpd restart
    echo "Configured uhttpd.captiveguard_api (HTTPS internal-only) on: ${LISTEN_IPS} (port ${PORT})."
fi

echo ""
echo "=== Android Build / MDM Values ==="
echo "captiveguard.cloudConfigUrl=https://${PRIMARY_IP}:${PORT}/cgi-bin/captiveguard-config"
echo "captiveguard.cloudApiToken=$(tr -d '\r\n' < "$TOKEN_FILE")"
if [ -f "$CERT_FILE" ] && command -v openssl >/dev/null 2>&1; then
    FP="$(openssl x509 -in "$CERT_FILE" -noout -fingerprint -sha256 | sed 's/.*=//; s/://g')"
    echo "captiveguard.cloudCertSha256=${FP}"
fi

echo ""
echo "=== Security Note (WAN stays CLOSED) ==="
echo "Port ${PORT} is NOT bound to WAN and should remain blocked from the public internet."
echo "If your WireGuard firewall zone does not already allow input to the router, add:"
echo "  uci add firewall rule"
echo "  uci set firewall.@rule[-1].name='Allow-CaptiveGuard-Config-From-WG'"
echo "  uci set firewall.@rule[-1].src='wg'   # or 'wireguard', matching your zone name"
echo "  uci set firewall.@rule[-1].proto='tcp'"
echo "  uci set firewall.@rule[-1].dest_port='${PORT}'"
echo "  uci set firewall.@rule[-1].target='ACCEPT'"
echo "  uci commit firewall && /etc/init.d/firewall reload"
