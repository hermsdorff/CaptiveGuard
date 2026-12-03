"""Lightweight bilingual (EN / PT-BR) translation helper for the Qt UI."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Mapping, Optional

from config_manager import DEFAULT_CONFIG_DIR

SUPPORTED_LANGUAGES = ("en", "pt_BR")
LANG_PREF_PATH = DEFAULT_CONFIG_DIR / "ui_lang"

TRANSLATIONS: dict[str, dict[str, str]] = {
    "en": {
        "window_title": "CaptiveGuard — OpenFortiVPN + WireGuard Manager",
        "app_title": "CaptiveGuard",
        "lang_label": "Language:",
        "wg_checking": "WireGuard: checking...",
        "wg_active": "WireGuard: Active ({interfaces})",
        "wg_inactive": "WireGuard: Inactive",
        "forti_status": "FortiVPN: {status}{suffix}",
        "tray_status": "Status: {status}{suffix}",
        "tray_tooltip": "OpenFortiVPN: {status}{suffix}",
        "tray_tooltip_captive": "OpenFortiVPN: {status}{suffix} | Waiting WireGuard/Portal ({elapsed}s / {timeout}s)",
        "state_disconnected": "Disconnected",
        "state_connecting": "Connecting...",
        "state_connected": "Connected",
        "state_error": "Error",
        "state_unknown": "Unknown",
        "tab_forti": "FortiClient VPN",
        "tab_wg": "WireGuard",
        "saved_connections": "Saved Connections",
        "btn_new": "New",
        "btn_edit": "Edit",
        "btn_duplicate": "Duplicate",
        "btn_delete": "Delete",
        "btn_connect": "Connect",
        "btn_disconnect": "Disconnect",
        "btn_cancel": "Cancel",
        "btn_save_profile": "Save Profile",
        "btn_show": "Show",
        "btn_hide": "Hide",
        "btn_use_detected": "Use detected",
        "btn_trust_cert": "Trust certificate",
        "btn_expand": "Expand",
        "btn_collapse": "Collapse",
        "btn_add_current_ssid": "Add current SSID",
        "btn_reload": "Reload",
        "btn_save_ssids": "Save SSIDs (Admin)",
        "btn_save_timeout": "Save Timeout (Admin)",
        "empty_title": "No VPN selected",
        "empty_hint": 'Click a VPN in the list on the left to view details and connect, or click "New" to add a connection.',
        "cert_detected_banner": "Server certificate detected.",
        "lbl_user": "User:",
        "lbl_ssl_ppp": "SSL/PPP Options:",
        "lbl_split_wg": "WG Split-Tunnel:",
        "lbl_extra_routes": "Extra Routes:",
        "not_informed": "Not set",
        "default_unset": "Default (not set)",
        "not_configured": "Not configured",
        "opt_insecure_ssl": "Ignore SSL error",
        "opt_pppd_accept_remote": "Accept PPP remote IP",
        "opt_default": "Default",
        "opt_server_routes": "Server routes",
        "opt_half_internet": "Half-internet routes",
        "opt_set_dns": "Change DNS",
        "opt_bypass_gw": "Bypass WireGuard for gateway",
        "opt_none_active": "No active options",
        "new_connection": "New Connection",
        "copy_suffix": "(copy)",
        "form_title": "FortiClient / OpenFortiVPN Connection Parameters",
        "form_name": "Name:",
        "form_host": "URL / Host:",
        "form_port": "Port:",
        "form_username": "User:",
        "form_password": "Password:",
        "form_realm": "Realm:",
        "form_trusted_cert": "Trusted Cert:",
        "form_extra_routes": "Extra routes (CIDR):",
        "ph_name": "e.g. Company - Production",
        "ph_host": "e.g. vpn.example.com",
        "ph_username": "Login / Username",
        "ph_password": "Password (optional if prompted later)",
        "ph_realm": "Optional (leave blank if unused)",
        "ph_trusted_cert": "Certificate SHA256 (auto-filled if needed)",
        "ph_extra_routes": "e.g. 10.20.0.0/16, 192.168.100.0/24",
        "chk_insecure_ssl": "Ignore expired / invalid SSL certificate (insecure-ssl)",
        "chk_pppd_remote": "Accept remote IP from PPP server (--pppd-accept-remote=1)",
        "split_section_title": "WireGuard Coexistence (Split-Tunnel)",
        "chk_set_routes": "Accept routes pushed by FortiVPN server (--set-routes=1)",
        "chk_half_internet": "Override default internet traffic (--half-internet-routes=1) — NOT recommended with WireGuard",
        "chk_set_dns": "Allow FortiVPN to change system DNS (--set-dns=1)",
        "chk_bypass_wg": "Route FortiVPN gateway IP outside WireGuard (via physical gateway)",
        "log_title": "Connection Log",
        "net_checking": "Network: checking...",
        "net_params_title": "Network and WireGuard Parameters",
        "lbl_current_ssid": "Current SSID:",
        "lbl_network_trust": "Network trust:",
        "lbl_phys_iface": "Physical interface:",
        "lbl_local_ip": "Local IP:",
        "lbl_default_gw": "Default gateway:",
        "lbl_wg_ip": "WireGuard IP (wg0):",
        "lbl_active_dns": "Active DNS:",
        "lbl_captive_timeout": "Captive portal timeout (before blocking):",
        "ssids_title": "Trusted SSIDs (/etc/wireguard/trusted-ssids.conf)",
        "ssids_desc": "By default, WireGuard always attempts to connect. On trusted SSIDs, internet access is automatically released if the VPN fails or drops. Saving changes requires administrator privileges.",
        "ph_ssids": "One SSID per line (lines starting with # are comments)",
        "tray_open": "Open Settings",
        "tray_quit": "Quit",
        "tray_wg_start": "Start WireGuard",
        "tray_wg_stop": "Stop WireGuard",
        "tray_wg_stop_locked": "Stop WireGuard (locked)",
        "tray_minimized_msg": "The application remains running in the system tray.",
        "dlg_delete_title": "Delete Profile",
        "dlg_delete_msg": "Delete profile '{name}'?",
        "dlg_incomplete_title": "Incomplete Data",
        "dlg_incomplete_host": "Please enter the VPN server URL / Host.",
        "dlg_select_vpn_title": "Select VPN",
        "dlg_select_vpn_msg": "Select a VPN from the list to connect.",
        "dlg_ssids_title": "Trusted SSIDs",
        "dlg_timeout_title": "Captive Portal Timeout",
        "log_profile_saved": "[app] Profile '{name}' saved.",
        "log_cert_detected": "[app] Certificate detected ({cert}...). Click 'Trust certificate' to save.",
        "cert_detected_short": "Certificate detected ({cert}...). Do you want to trust it?",
        "log_cert_saved": "[app] Certificate saved to profile '{name}'.",
        "no_wifi": "No Wi-Fi (wired or disconnected)",
        "corp_net_badge": "Corporate Network (VPN Local)",
        "corp_net_trust": "Corporate Network (VPN Local) — WireGuard tunnel unnecessary and kept disabled",
        "trusted_net_badge": "Trusted Network ({ssid})",
        "trusted_net_trust_locked": "Trusted — automatic fallback allowed on failure/drop (manual stop locked)",
        "trusted_net_trust_open": "Trusted — automatic fallback and manual stop allowed",
        "untrusted_net_badge": "Untrusted Network ({ssid})",
        "untrusted_net_no_wifi": "Untrusted Network (no Wi-Fi)",
        "untrusted_net_trust": "Untrusted — tunnel required and traffic blocked after timeout",
        "tip_wg_connect": "Connect WireGuard (wg0)",
        "tip_wg_already_connected": "WireGuard is already connected",
        "tip_wg_disconnect": "Disconnect WireGuard (wg0)",
        "tip_wg_already_disconnected": "WireGuard is already disconnected",
        "tip_wg_disconnect_locked": "Manual disconnect disabled by security policy (automatic fallback on trusted SSIDs only)",
    },
    "pt_BR": {
        "window_title": "CaptiveGuard — OpenFortiVPN + WireGuard Manager",
        "app_title": "CaptiveGuard",
        "lang_label": "Idioma:",
        "wg_checking": "WireGuard: verificando...",
        "wg_active": "WireGuard: Ativo ({interfaces})",
        "wg_inactive": "WireGuard: Inativo",
        "forti_status": "FortiVPN: {status}{suffix}",
        "tray_status": "Status: {status}{suffix}",
        "tray_tooltip": "OpenFortiVPN: {status}{suffix}",
        "tray_tooltip_captive": "OpenFortiVPN: {status}{suffix} | Aguardando WireGuard/Portal ({elapsed}s / {timeout}s)",
        "state_disconnected": "Desconectado",
        "state_connecting": "Conectando...",
        "state_connected": "Conectado",
        "state_error": "Erro",
        "state_unknown": "Desconhecido",
        "tab_forti": "FortiClient VPN",
        "tab_wg": "WireGuard",
        "saved_connections": "Conexões Salvas",
        "btn_new": "Nova",
        "btn_edit": "Editar",
        "btn_duplicate": "Duplicar",
        "btn_delete": "Excluir",
        "btn_connect": "Conectar",
        "btn_disconnect": "Desconectar",
        "btn_cancel": "Cancelar",
        "btn_save_profile": "Salvar Perfil",
        "btn_show": "Mostrar",
        "btn_hide": "Ocultar",
        "btn_use_detected": "Usar detectado",
        "btn_trust_cert": "Confiar no certificado",
        "btn_expand": "Expandir",
        "btn_collapse": "Recolher",
        "btn_add_current_ssid": "Adicionar SSID atual",
        "btn_reload": "Recarregar",
        "btn_save_ssids": "Salvar SSIDs (Admin)",
        "btn_save_timeout": "Salvar Tempo (Admin)",
        "empty_title": "Nenhuma VPN selecionada",
        "empty_hint": 'Clique em uma VPN na lista ao lado para visualizar os detalhes e conectar, ou clique em "Nova" para cadastrar uma conexão.',
        "cert_detected_banner": "Certificado do servidor detectado.",
        "lbl_user": "Usuário:",
        "lbl_ssl_ppp": "Opções SSL/PPP:",
        "lbl_split_wg": "Split-Tunnel WG:",
        "lbl_extra_routes": "Rotas extras:",
        "not_informed": "Não informado",
        "default_unset": "Padrão (não definido)",
        "not_configured": "Não configurado",
        "opt_insecure_ssl": "Ignorar erro SSL",
        "opt_pppd_accept_remote": "Aceitar IP remoto PPP",
        "opt_default": "Padrão",
        "opt_server_routes": "Rotas do servidor",
        "opt_half_internet": "Half-internet routes",
        "opt_set_dns": "Alterar DNS",
        "opt_bypass_gw": "Bypass WireGuard para gateway",
        "opt_none_active": "Nenhuma opção ativa",
        "new_connection": "Nova Conexão",
        "copy_suffix": "(cópia)",
        "form_title": "Parâmetros da Conexão FortiClient / OpenFortiVPN",
        "form_name": "Nome:",
        "form_host": "URL / Host:",
        "form_port": "Porta:",
        "form_username": "Usuário:",
        "form_password": "Senha:",
        "form_realm": "Realm:",
        "form_trusted_cert": "Trusted Cert:",
        "form_extra_routes": "Rotas extras (CIDR):",
        "ph_name": "Ex: Empresa - Produção",
        "ph_host": "Ex: vpn.empresa.com.br",
        "ph_username": "Login / Usuário",
        "ph_password": "Senha (opcional se quiser digitar depois)",
        "ph_realm": "Opcional (deixe vazio se não usar)",
        "ph_trusted_cert": "SHA256 do certificado (preenchido se necessário)",
        "ph_extra_routes": "Ex: 10.20.0.0/16, 192.168.100.0/24",
        "chk_insecure_ssl": "Ignorar erro de certificado SSL / vencido (insecure-ssl)",
        "chk_pppd_remote": "Aceitar IP remoto do servidor PPP (--pppd-accept-remote=1)",
        "split_section_title": "Coexistência com WireGuard (Split-Tunnel)",
        "chk_set_routes": "Aceitar rotas enviadas pelo servidor FortiVPN (--set-routes=1)",
        "chk_half_internet": "Sobrescrever tráfego padrão de internet (--half-internet-routes=1) — NÃO recomendado com WireGuard",
        "chk_set_dns": "Permitir que o FortiVPN altere o DNS do sistema (--set-dns=1)",
        "chk_bypass_wg": "Rotear IP do gateway FortiVPN fora do WireGuard (via gateway físico)",
        "log_title": "Log da Conexão",
        "net_checking": "Rede: verificando...",
        "net_params_title": "Parâmetros da Rede e WireGuard",
        "lbl_current_ssid": "SSID atual:",
        "lbl_network_trust": "Confiança da rede:",
        "lbl_phys_iface": "Interface física:",
        "lbl_local_ip": "IP local:",
        "lbl_default_gw": "Gateway padrão:",
        "lbl_wg_ip": "IP WireGuard (wg0):",
        "lbl_active_dns": "DNS ativo:",
        "lbl_captive_timeout": "Tempo para portal cativo (antes do bloqueio):",
        "ssids_title": "SSIDs Confiáveis (/etc/wireguard/trusted-ssids.conf)",
        "ssids_desc": "Por padrão, o WireGuard sempre tenta conectar. Em SSIDs confiáveis, o acesso à internet é liberado automaticamente se a VPN cair ou não conseguir conectar. Salvar alterações exige senha de administrador.",
        "ph_ssids": "Um SSID por linha (linhas com # são comentários)",
        "tray_open": "Abrir Configuração",
        "tray_quit": "Sair",
        "tray_wg_start": "Iniciar WireGuard",
        "tray_wg_stop": "Parar WireGuard",
        "tray_wg_stop_locked": "Parar WireGuard (bloqueado)",
        "tray_minimized_msg": "O programa continua ativo na bandeja do sistema.",
        "dlg_delete_title": "Excluir Perfil",
        "dlg_delete_msg": "Deseja excluir o perfil '{name}'?",
        "dlg_incomplete_title": "Dados incompletos",
        "dlg_incomplete_host": "Informe a URL / Host do servidor VPN.",
        "dlg_select_vpn_title": "Selecionar VPN",
        "dlg_select_vpn_msg": "Selecione uma VPN na lista para conectar.",
        "dlg_ssids_title": "SSIDs Confiáveis",
        "dlg_timeout_title": "Tempo de Portal Cativo",
        "log_profile_saved": "[app] Perfil '{name}' salvo.",
        "log_cert_detected": "[app] Certificado detectado ({cert}...). Clique em 'Confiar no certificado' para salvar.",
        "cert_detected_short": "Certificado detectado ({cert}...). Deseja adicioná-lo como confiável?",
        "log_cert_saved": "[app] Certificado salvo no perfil '{name}'.",
        "no_wifi": "Sem Wi-Fi (cabo ou desconectado)",
        "corp_net_badge": "Rede da Empresa (Local da VPN)",
        "corp_net_trust": "Rede da Empresa (Local da VPN) — túnel WireGuard desnecessário e mantido desativado",
        "trusted_net_badge": "Rede Confiável ({ssid})",
        "trusted_net_trust_locked": "Confiável — fallback automático permitido em falha/queda (desconexão manual bloqueada)",
        "trusted_net_trust_open": "Confiável — fallback automático e parada manual permitidos",
        "untrusted_net_badge": "Rede Não Confiável ({ssid})",
        "untrusted_net_no_wifi": "Rede Não Confiável (sem Wi-Fi)",
        "untrusted_net_trust": "Não confiável — túnel obrigatório e bloqueio após o tempo limite",
        "tip_wg_connect": "Conectar WireGuard (wg0)",
        "tip_wg_already_connected": "WireGuard já está conectado",
        "tip_wg_disconnect": "Desconectar WireGuard (wg0)",
        "tip_wg_already_disconnected": "WireGuard já está desconectado",
        "tip_wg_disconnect_locked": "Desconexão manual desabilitada por segurança (apenas fallback automático em SSID confiável)",
    },
}


def normalize_language(raw: Optional[str]) -> str:
    """Normalize a locale string to 'pt_BR' or 'en'."""
    if not raw:
        return "en"
    cleaned = raw.strip().lower().replace("-", "_")
    if cleaned.startswith("pt"):
        return "pt_BR"
    return "en"


def detect_language(
    env: Optional[Mapping[str, str]] = None,
    pref_path: Path = LANG_PREF_PATH,
) -> str:
    """Detect language from environment override, saved user preference, or system locale."""
    source = env if env is not None else os.environ
    explicit = source.get("OPENFORTIVPN_TRAY_LANG")
    if explicit:
        return normalize_language(explicit)

    if pref_path.exists():
        try:
            saved = pref_path.read_text(encoding="utf-8", errors="replace").strip()
            if saved:
                return normalize_language(saved)
        except OSError:
            pass

    for var in ("LC_ALL", "LC_MESSAGES", "LANG"):
        val = source.get(var)
        if val:
            return normalize_language(val)
    return "en"


_current_language: str = detect_language()


def get_language() -> str:
    """Return the active UI language ('en' or 'pt_BR')."""
    return _current_language


def set_language(lang: str, persist: bool = False, pref_path: Path = LANG_PREF_PATH) -> str:
    """Set the active UI language and optionally persist it."""
    global _current_language
    _current_language = normalize_language(lang)
    if persist:
        try:
            pref_path.parent.mkdir(parents=True, exist_ok=True)
            pref_path.write_text(_current_language + "\n", encoding="utf-8")
        except OSError:
            pass
    return _current_language


def tr(key: str, **kwargs: object) -> str:
    """Translate key using the active language, falling back to English."""
    lang_map = TRANSLATIONS.get(_current_language, TRANSLATIONS["en"])
    template = lang_map.get(key) or TRANSLATIONS["en"].get(key) or key
    if kwargs:
        return template.format(**kwargs)
    return template
