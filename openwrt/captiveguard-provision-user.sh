#!/bin/sh
# One-command WireGuard peer + CaptiveGuard JSON profile provisioner for OpenWrt (BusyBox-safe).
# Usage: /etc/captiveguard/provision-user.sh [--force] <google-email> [description] [optional-ipv4]
set -eu

umask 077

usage() {
    cat <<'EOF'
Usage:
  provision-user.sh [--force] <google-email> [description] [optional-ipv4]

Creates:
  1. A dedicated WireGuard keypair (PrivateKey/PublicKey) + PresharedKey
  2. A new wg0 peer in OpenWrt UCI (auto-allocating the next free /32 IPv4)
  3. /etc/captiveguard/profiles/<email>.json (mode 600) combining defaults.json + peer config

Examples:
  /etc/captiveguard/provision-user.sh maria@gmail.com
  /etc/captiveguard/provision-user.sh maria@gmail.com "Celular-Maria"
  /etc/captiveguard/provision-user.sh --force maria@gmail.com "Celular-Maria" 10.10.10.15
EOF
}

FORCE=0
if [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
    usage
    exit 0
fi
if [ "${1:-}" = "--force" ]; then
    FORCE=1
    shift
fi

if [ "$#" -lt 1 ]; then
    usage >&2
    exit 1
fi

RAW_EMAIL="$1"
DESC="${2:-}"
REQUESTED_IP="${3:-}"
BASE_DIR="/etc/captiveguard"
DEFAULTS_FILE="$BASE_DIR/defaults.json"
PROFILES_DIR="$BASE_DIR/profiles"
ADD_USER_SCRIPT="$BASE_DIR/add-user.sh"

EMAIL="$(printf '%s' "$RAW_EMAIL" | tr 'A-Z' 'a-z' | tr -d '\r\n' | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')"
if ! printf '%s\n' "$EMAIL" | grep -Eq '^[a-z0-9._+-]+@[a-z0-9.-]+\.[a-z]{2,}$'; then
    echo "Error: invalid Google email '$RAW_EMAIL'" >&2
    exit 1
fi

if [ -z "$DESC" ]; then
    DESC="Android-$EMAIL"
fi

PROFILE_PATH="$PROFILES_DIR/${EMAIL}.json"
if [ -f "$PROFILE_PATH" ] && [ "$FORCE" -ne 1 ]; then
    echo "Error: profile already exists: $PROFILE_PATH (pass --force to overwrite)" >&2
    exit 1
fi

if [ ! -x "$ADD_USER_SCRIPT" ]; then
    echo "Error: helper script not found or not executable: $ADD_USER_SCRIPT" >&2
    exit 1
fi

for cmd in wg uci ifup; do
    if ! command -v "$cmd" >/dev/null 2>&1; then
        echo "Error: required command not found: $cmd" >&2
        exit 1
    fi
done

SERVER_CIDR="$(uci -q get network.wg0.addresses 2>/dev/null | awk '{print $1}' || true)"
if [ -z "$SERVER_CIDR" ]; then
    echo "Error: network.wg0.addresses is not configured in UCI" >&2
    exit 1
fi
SERVER_IP="$(printf '%s' "$SERVER_CIDR" | cut -d/ -f1)"
SUBNET_PREFIX="$(printf '%s' "$SERVER_IP" | awk -F. '{print $1"."$2"."$3}')"
WG_PORT="$(uci -q get network.wg0.listen_port 2>/dev/null || echo 51820)"
[ -n "$WG_PORT" ] || WG_PORT="51820"

SERVER_PUB="$(wg show wg0 public-key 2>/dev/null | tr -d '\r\n' || true)"
if [ -z "$SERVER_PUB" ]; then
    SERVER_PRIV="$(uci -q get network.wg0.private_key 2>/dev/null || true)"
    if [ -n "$SERVER_PRIV" ]; then
        SERVER_PUB="$(printf '%s' "$SERVER_PRIV" | wg pubkey)"
    fi
fi
if [ -z "$SERVER_PUB" ]; then
    echo "Error: could not determine wg0 server public key" >&2
    exit 1
fi

# Read vpn_host from defaults.json (fallback to vpn.codicesistemas.com.br)
ENDPOINT_HOST="vpn.codicesistemas.com.br"
if [ -f "$DEFAULTS_FILE" ]; then
    PARSED_HOST="$(awk -F'"' '/"vpn_host"[[:space:]]*:/ { print $4; exit }' "$DEFAULTS_FILE" || true)"
    if [ -n "$PARSED_HOST" ]; then
        ENDPOINT_HOST="$PARSED_HOST"
    fi
fi

# Collect already-allocated IPv4 addresses on wg0 peers + server IP
USED_IPS=" $(uci show network 2>/dev/null | grep -E "wireguard_wg0.*\.allowed_ips=" | sed "s/.*=//; s/'//g; s/\/32//g" | tr '\n' ' ') $SERVER_IP "

if [ -n "$REQUESTED_IP" ]; then
    CLIENT_IP="$(printf '%s' "$REQUESTED_IP" | cut -d/ -f1 | tr -d '[:space:]')"
    if ! printf '%s\n' "$CLIENT_IP" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$'; then
        echo "Error: invalid IPv4 address '$REQUESTED_IP'" >&2
        exit 1
    fi
    case "$USED_IPS" in
        *" $CLIENT_IP "*)
            echo "Error: IP address $CLIENT_IP is already in use on wg0" >&2
            exit 1
            ;;
    esac
else
    CLIENT_IP=""
    i=2
    while [ "$i" -le 254 ]; do
        CANDIDATE="${SUBNET_PREFIX}.${i}"
        case "$USED_IPS" in
            *" $CANDIDATE "*) ;;
            *)
                CLIENT_IP="$CANDIDATE"
                break
                ;;
        esac
        i=$((i + 1))
    done
    if [ -z "$CLIENT_IP" ]; then
        echo "Error: no free IPv4 addresses left in ${SUBNET_PREFIX}.2-254" >&2
        exit 1
    fi
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

PRIV="$(wg genkey)"
PUB="$(printf '%s' "$PRIV" | wg pubkey)"
PSK="$(wg genpsk)"

# Register new peer on OpenWrt wg0
uci add network wireguard_wg0 >/dev/null
uci set network.@wireguard_wg0[-1].description="$DESC"
uci set network.@wireguard_wg0[-1].public_key="$PUB"
uci set network.@wireguard_wg0[-1].preshared_key="$PSK"
uci add_list network.@wireguard_wg0[-1].allowed_ips="${CLIENT_IP}/32"
uci set network.@wireguard_wg0[-1].route_allowed_ips='1'
uci commit network
ifup wg0

# Build temporary client WireGuard config and generate per-account JSON profile
cat > "$TMP/peer.conf" <<EOF
[Interface]
PrivateKey = $PRIV
Address = ${CLIENT_IP}/32
DNS = ${SERVER_IP}

[Peer]
PublicKey = ${SERVER_PUB}
PresharedKey = ${PSK}
Endpoint = ${ENDPOINT_HOST}:${WG_PORT}
AllowedIPs = 0.0.0.0/0, ::/0
PersistentKeepalive = 25
EOF

"$ADD_USER_SCRIPT" "$EMAIL" "$TMP/peer.conf" "$BASE_DIR"

echo ""
echo "=== Provisioned User ==="
echo "Email:       $EMAIL"
echo "Description: $DESC"
echo "Tunnel IP:   ${CLIENT_IP}/32"
echo "Endpoint:    ${ENDPOINT_HOST}:${WG_PORT}"
echo "Client Pub:  $PUB"
echo "Profile:     $PROFILE_PATH (mode 600)"
