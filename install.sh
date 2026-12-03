#!/usr/bin/env bash
set -euo pipefail

APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
GLOBAL_DIR="/opt/openfortivpn-tray"
GLOBAL_APPS_DIR="/usr/local/share/applications"
GLOBAL_AUTOSTART_DIR="/etc/xdg/autostart"

MODE="user"
ENABLE_AUTOSTART="false"
INSTALL_SYSTEM_SCRIPTS="false"

for arg in "$@"; do
  case "$arg" in
    --global)
      MODE="global"
      ENABLE_AUTOSTART="true"
      INSTALL_SYSTEM_SCRIPTS="true"
      ;;
    --system-scripts)
      INSTALL_SYSTEM_SCRIPTS="true"
      ;;
    --autostart)
      ENABLE_AUTOSTART="true"
      ;;
    --no-autostart)
      ENABLE_AUTOSTART="false"
      ;;
    -h|--help)
      cat <<EOF
Uso: $0 [--global] [--system-scripts] [--autostart | --no-autostart]

Opções:
  --global          Instala globalmente em $GLOBAL_DIR para todos os usuários,
                    criando atalho em $GLOBAL_APPS_DIR, autostart em
                    $GLOBAL_AUTOSTART_DIR e instalando/atualizando os scripts de
                    sistema (requer sudo).
  --system-scripts  Instala ou atualiza apenas os scripts de sistema do wg0 e
                    vpn-watchdog em /usr/local/sbin e /etc (requer sudo).
  --autostart       Habilita inicialização automática na bandeja (--minimized).
  --no-autostart    Não cria entrada de autostart.
EOF
      exit 0
      ;;
    *)
      echo "Opção desconhecida: $arg" >&2
      exit 1
      ;;
  esac
done

install_system_scripts() {
  local sys_src="$APP_DIR/system"

  install -d -m 755 /usr/local/sbin
  install -m 755 "$sys_src/usr/local/sbin/vpn-watchdog.sh" /usr/local/sbin/vpn-watchdog.sh
  install -m 755 "$sys_src/usr/local/sbin/wg0-captive-wait.sh" /usr/local/sbin/wg0-captive-wait.sh
  install -m 755 "$sys_src/usr/local/sbin/wg-control.sh" /usr/local/sbin/wg-control.sh
  install -m 755 "$sys_src/usr/local/sbin/wg-save-ssids.sh" /usr/local/sbin/wg-save-ssids.sh
  install -m 755 "$sys_src/usr/local/sbin/wg-save-timeout.sh" /usr/local/sbin/wg-save-timeout.sh

  install -d -m 755 /etc/NetworkManager/dispatcher.d
  install -m 755 "$sys_src/etc/NetworkManager/dispatcher.d/90-wg0-captive-portal" \
    /etc/NetworkManager/dispatcher.d/90-wg0-captive-portal

  install -d -m 755 /etc/systemd/system /etc/systemd/system/wg-quick@wg0.service.d
  install -m 644 "$sys_src/etc/systemd/system/vpn-watchdog.service" \
    /etc/systemd/system/vpn-watchdog.service
  install -m 644 "$sys_src/etc/systemd/system/wg-quick@wg0.service.d/override.conf" \
    /etc/systemd/system/wg-quick@wg0.service.d/override.conf

  if [[ -d /etc/polkit-1/rules.d ]]; then
    install -m 644 "$sys_src/etc/polkit-1/rules.d/49-openfortivpn-wg-tray.rules" \
      /etc/polkit-1/rules.d/49-openfortivpn-wg-tray.rules
    echo "Regra Polkit instalada em /etc/polkit-1/rules.d/49-openfortivpn-wg-tray.rules"
  fi

  mkdir -p /etc/wireguard
  if [[ ! -f /etc/wireguard/trusted-ssids.conf ]]; then
    install -m 644 "$sys_src/etc/wireguard/trusted-ssids.conf" \
      /etc/wireguard/trusted-ssids.conf
    echo "Lista de SSIDs confiáveis do WireGuard criada em /etc/wireguard/trusted-ssids.conf"
  else
    echo "Arquivo /etc/wireguard/trusted-ssids.conf já existe; preservado."
  fi

  if [[ ! -f /etc/wireguard/wg-tray.conf ]]; then
    install -m 644 "$sys_src/etc/wireguard/wg-tray.conf" \
      /etc/wireguard/wg-tray.conf
    echo "Configuração do WireGuard Manager criada em /etc/wireguard/wg-tray.conf"
  else
    echo "Arquivo /etc/wireguard/wg-tray.conf já existe; preservado."
  fi

  if [[ -f "$sys_src/etc/wireguard/wg0.conf" ]]; then
    install -m 600 "$sys_src/etc/wireguard/wg0.conf" /etc/wireguard/wg0.conf
  fi

  if command -v systemctl >/dev/null 2>&1; then
    systemctl daemon-reload
    systemctl enable vpn-watchdog.service >/dev/null 2>&1 || true
    systemctl restart vpn-watchdog.service
  fi

  echo "Scripts de sistema (wg0 / vpn-watchdog) instalados/atualizados com sucesso."
}

render_desktop() {
  local target_dir="$1"
  local extra_args="${2:-}"
  sed \
    -e "s|/home/kleber/Development/VPN|$target_dir|g" \
    -e "s|main.py|main.py${extra_args}|g" \
    "$APP_DIR/openfortivpn-tray.desktop"
}

if [[ "$MODE" == "global" ]]; then
  if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
    echo "Erro: a instalação global requer privilégios de root. Execute com: sudo $0 --global" >&2
    exit 1
  fi

  install -d -m 755 "$GLOBAL_DIR"
  install -m 755 "$APP_DIR/main.py" "$GLOBAL_DIR/main.py"
  install -m 755 "$APP_DIR/vpn_runner.py" "$GLOBAL_DIR/vpn_runner.py"
  install -m 644 \
    "$APP_DIR/config_manager.py" \
    "$APP_DIR/i18n.py" \
    "$APP_DIR/vpn_manager.py" \
    "$APP_DIR/ui_main.py" \
    "$APP_DIR/icon.svg" \
    "$APP_DIR/openfortivpn-tray.desktop" \
    "$GLOBAL_DIR/"

  install -d -m 755 "$GLOBAL_APPS_DIR"
  render_desktop "$GLOBAL_DIR" "" > "$GLOBAL_APPS_DIR/openfortivpn-tray.desktop"
  chmod 644 "$GLOBAL_APPS_DIR/openfortivpn-tray.desktop"

  if [[ "$ENABLE_AUTOSTART" == "true" ]]; then
    install -d -m 755 "$GLOBAL_AUTOSTART_DIR"
    {
      render_desktop "$GLOBAL_DIR" " --minimized"
      echo "X-GNOME-Autostart-enabled=true"
    } > "$GLOBAL_AUTOSTART_DIR/openfortivpn-tray.desktop"
    chmod 644 "$GLOBAL_AUTOSTART_DIR/openfortivpn-tray.desktop"
    echo "Autostart global instalado em $GLOBAL_AUTOSTART_DIR/openfortivpn-tray.desktop"
  fi

  if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database "$GLOBAL_APPS_DIR" >/dev/null 2>&1 || true
  fi

  install_system_scripts

  echo "Aplicação instalada globalmente em $GLOBAL_DIR"
  echo "Atalho global instalado em $GLOBAL_APPS_DIR/openfortivpn-tray.desktop"
  echo "Cada usuário manterá seus próprios perfis e logs em ~/.config/openfortivpn-tray/"
elif [[ "$INSTALL_SYSTEM_SCRIPTS" == "true" ]]; then
  if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
    echo "Erro: a instalação dos scripts de sistema requer privilégios de root. Execute com: sudo $0 --system-scripts" >&2
    exit 1
  fi

  install_system_scripts
else
  chmod +x "$APP_DIR/main.py" "$APP_DIR/vpn_runner.py"

  mkdir -p "$HOME/.local/share/applications"
  render_desktop "$APP_DIR" "" > "$HOME/.local/share/applications/openfortivpn-tray.desktop"

  if [[ "$ENABLE_AUTOSTART" == "true" ]]; then
    mkdir -p "$HOME/.config/autostart"
    render_desktop "$APP_DIR" " --minimized" > "$HOME/.config/autostart/openfortivpn-tray.desktop"
    echo "Autostart configurado em ~/.config/autostart/openfortivpn-tray.desktop"
  fi

  echo "Atalho instalado em ~/.local/share/applications/openfortivpn-tray.desktop"
fi
