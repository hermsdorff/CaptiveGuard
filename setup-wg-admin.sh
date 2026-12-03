#!/usr/bin/env bash
set -euo pipefail

APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ADMIN_USER="wgadmin"
REVOKE_USERS=()
DEV_USERS=()

usage() {
  cat <<EOF
Uso: sudo $0 [--admin-user USUARIO] [--dev-user USUARIO]... [--revoke-sudo USUARIO]...

Aplica as configurações de segurança do WireGuard/OpenFortiVPN após a criação
do usuário administrador:
  1. Garante que USUARIO admin exista e esteja no grupo sudo.
  2. Executa install.sh --global (app, scripts, systemd, Polkit e trusted-ssids).
  3. Ajusta permissões de /etc/wireguard (711), wg0.conf (600) e trusted-ssids.conf (644).
  4. Remove cópia local de system/etc/wireguard/wg0.conf do projeto (se já instalado).
  5. Configura whitelist de dev em /etc/sudoers.d/90-dev-packages (para --dev-user)
     e remove do grupo sudo os usuários em --dev-user e --revoke-sudo.

Opções:
  --admin-user USUARIO   Usuário administrador do WireGuard (padrão: wgadmin)
  --dev-user USUARIO     Remove de sudo irrestrito e libera apenas gerenciamento
                         de pacotes/ferramentas de dev (apt, dpkg, snap, flatpak, etc.).
                         Se omitido (e sem --revoke-sudo), aplica automaticamente a
                         todos os usuários atuais do grupo sudo (exceto --admin-user).
  --revoke-sudo USUARIO  Remove USUARIO do grupo sudo sem whitelist (pode repetir)
  -h, --help             Mostra esta ajuda
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --admin-user)
      [[ $# -ge 2 ]] || { echo "Erro: --admin-user requer um valor." >&2; exit 1; }
      ADMIN_USER="$2"
      shift 2
      ;;
    --dev-user)
      [[ $# -ge 2 ]] || { echo "Erro: --dev-user requer um valor." >&2; exit 1; }
      DEV_USERS+=("$2")
      shift 2
      ;;
    --revoke-sudo)
      [[ $# -ge 2 ]] || { echo "Erro: --revoke-sudo requer um valor." >&2; exit 1; }
      REVOKE_USERS+=("$2")
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Opção desconhecida: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

if [[ "${EUID:-$(id -u)}" -ne 0 ]]; then
  echo "Erro: execute com privilégios de root (sudo $0 ...)." >&2
  exit 1
fi

if ! id "$ADMIN_USER" >/dev/null 2>&1; then
  echo "Erro: usuário '$ADMIN_USER' não existe. Crie antes com: sudo adduser $ADMIN_USER" >&2
  exit 1
fi

echo "[1/6] Garantindo '$ADMIN_USER' no grupo sudo..."
usermod -aG sudo "$ADMIN_USER"

echo "[2/6] Instalando/atualizando aplicação e scripts globais..."
"$APP_DIR/install.sh" --global

echo "[3/6] Ajustando permissões em /etc/wireguard..."
chmod 711 /etc/wireguard
[[ -f /etc/wireguard/wg0.conf ]] && chmod 600 /etc/wireguard/wg0.conf
[[ -f /etc/wireguard/trusted-ssids.conf ]] && chmod 644 /etc/wireguard/trusted-ssids.conf

echo "[4/6] Limpando cópia sensível de wg0.conf da pasta do projeto..."
if [[ -s /etc/wireguard/wg0.conf && -f "$APP_DIR/system/etc/wireguard/wg0.conf" ]]; then
  rm -f "$APP_DIR/system/etc/wireguard/wg0.conf"
  echo "Removido $APP_DIR/system/etc/wireguard/wg0.conf (mantido em /etc/wireguard/wg0.conf)."
fi

echo "[5/6] Configurando whitelist de dev no sudoers..."
if [[ ${#DEV_USERS[@]} -eq 0 && ${#REVOKE_USERS[@]} -eq 0 ]]; then
  SUDO_MEMBERS=$(getent group sudo | awk -F: '{print $4}')
  IFS=',' read -r -a _CURRENT_SUDO <<< "$SUDO_MEMBERS"
  for u in "${_CURRENT_SUDO[@]}"; do
    [[ -n "$u" && "$u" != "$ADMIN_USER" ]] && DEV_USERS+=("$u")
  done
fi

SUDOERS_FILE="/etc/sudoers.d/90-dev-packages"
if [[ ${#DEV_USERS[@]} -gt 0 ]]; then
  VALID_DEV_USERS=()
  for u in "${DEV_USERS[@]}"; do
    if [[ "$u" == "$ADMIN_USER" ]]; then
      echo "Aviso: ignorando '$ADMIN_USER' na whitelist restrita."
      continue
    fi
    if id "$u" >/dev/null 2>&1; then
      VALID_DEV_USERS+=("$u")
    else
      echo "Aviso: usuário '$u' não existe; ignorado." >&2
    fi
  done

  if [[ ${#VALID_DEV_USERS[@]} -gt 0 ]]; then
    TMP_SUDOERS="$(mktemp)"
    USER_LIST="$(IFS=,; echo "${VALID_DEV_USERS[*]}")"
    cat > "$TMP_SUDOERS" <<EOF
# Whitelist de gerenciamento de pacotes e ferramentas de desenvolvimento.
# Impede alteração/parada direta do WireGuard sem o usuário administrador.
User_Alias DEV_PKG_USERS = ${USER_LIST}
Cmnd_Alias DEV_PKG_CMDS = \\
  /usr/bin/apt, /usr/sbin/apt, \\
  /usr/bin/apt-get, /usr/sbin/apt-get, \\
  /usr/bin/apt-cache, \\
  /usr/bin/dpkg, /usr/sbin/dpkg-reconfigure, \\
  /usr/bin/snap, /usr/bin/flatpak, \\
  /usr/bin/add-apt-repository, /usr/bin/update-alternatives, \\
  /usr/sbin/ldconfig, \\
  /usr/bin/systemctl start docker, /usr/bin/systemctl stop docker, /usr/bin/systemctl restart docker

DEV_PKG_USERS ALL=(root) DEV_PKG_CMDS
EOF
    if visudo -cf "$TMP_SUDOERS" >/dev/null; then
      install -m 440 "$TMP_SUDOERS" "$SUDOERS_FILE"
      rm -f "$TMP_SUDOERS"
      echo "Whitelist instalada em $SUDOERS_FILE para: $USER_LIST"
    else
      rm -f "$TMP_SUDOERS"
      echo "Erro: falha na validação do sudoers via visudo." >&2
      exit 1
    fi

    if [[ -d /etc/polkit-1/rules.d ]]; then
      DEV_JS_ARRAY=$(printf '"%s",' "${VALID_DEV_USERS[@]}")
      DEV_JS_ARRAY="[${DEV_JS_ARRAY%,}]"
      cat > /etc/polkit-1/rules.d/48-dev-packagekit.rules <<EOF
/* Permite que usuários dev instalem/atualizem/removam pacotes no KDE Discover,
 * PackageKit, Snapd e Flatpak autenticando com a própria senha em vez da senha do wgadmin.
 */
polkit.addRule(function(action, subject) {
    var devUsers = ${DEV_JS_ARRAY};
    if (subject.local && subject.active && devUsers.indexOf(subject.user) !== -1) {
        if (action.id === "org.freedesktop.packagekit.system-sources-refresh" ||
            action.id === "org.freedesktop.packagekit.system-update" ||
            action.id === "org.freedesktop.packagekit.package-install" ||
            action.id === "org.freedesktop.packagekit.package-reinstall" ||
            action.id === "org.freedesktop.packagekit.package-remove" ||
            action.id === "org.freedesktop.packagekit.package-downgrade" ||
            action.id === "org.freedesktop.packagekit.package-eula-accept" ||
            action.id === "org.freedesktop.packagekit.trigger-offline-update" ||
            action.id === "org.freedesktop.packagekit.trigger-offline-upgrade" ||
            action.id === "org.freedesktop.packagekit.clear-offline-update" ||
            action.id === "org.freedesktop.packagekit.upgrade-system" ||
            action.id === "org.freedesktop.packagekit.repair-system" ||
            action.id === "org.freedesktop.packagekit.system-trust-signing-key" ||
            action.id === "io.snapcraft.snapd.manage" ||
            action.id === "io.snapcraft.snapd.manage-configuration" ||
            action.id === "io.snapcraft.snapd.manage-interfaces" ||
            action.id === "io.snapcraft.snapd.login" ||
            action.id === "org.kde.discover.libsnapclient.login" ||
            action.id === "org.freedesktop.Flatpak.app-install" ||
            action.id === "org.freedesktop.Flatpak.app-uninstall" ||
            action.id === "org.freedesktop.Flatpak.app-update" ||
            action.id === "org.freedesktop.Flatpak.appstream-update" ||
            action.id === "org.freedesktop.Flatpak.runtime-install" ||
            action.id === "org.freedesktop.Flatpak.runtime-uninstall" ||
            action.id === "org.freedesktop.Flatpak.runtime-update" ||
            action.id === "org.freedesktop.Flatpak.install-bundle" ||
            action.id === "org.freedesktop.Flatpak.metadata-update") {
            return polkit.Result.AUTH_SELF_KEEP;
        }
    }
});
EOF
      chmod 644 /etc/polkit-1/rules.d/48-dev-packagekit.rules
      echo "Regra Polkit para KDE Discover/PackageKit instalada em /etc/polkit-1/rules.d/48-dev-packagekit.rules"
    fi
  fi
fi

echo "[6/6] Revogando sudo irrestrito dos usuários comuns..."
if ! id -nG "$ADMIN_USER" | tr ' ' '\n' | grep -Fxq "sudo"; then
  echo "Erro: '$ADMIN_USER' não está no grupo sudo; abortando revogação por segurança." >&2
  exit 1
fi

ALL_REVOKE=("${DEV_USERS[@]}" "${REVOKE_USERS[@]}")
for u in "${ALL_REVOKE[@]}"; do
  if [[ "$u" == "$ADMIN_USER" ]]; then
    continue
  fi
  if id "$u" >/dev/null 2>&1 && id -nG "$u" | tr ' ' '\n' | grep -Fxq "sudo"; then
    gpasswd -d "$u" sudo
  fi
done

echo ""
echo "Configuração concluída!"
echo "- Admin do WireGuard: $ADMIN_USER"
echo "- Reinicie a sessão dos usuários alterados e reabra o app na bandeja."
