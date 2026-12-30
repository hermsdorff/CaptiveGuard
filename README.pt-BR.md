# CaptiveGuard (OpenFortiVPN + WireGuard Manager)

> [Read in English](README.md)

Gerenciador gráfico em PyQt5 (com ícone na bandeja do sistema) e conjunto de scripts de sistema para coexistência entre **WireGuard (`wg0`)** e **OpenFortiVPN**, com controle de redes confiáveis, tratamento de portal cativo e separação de privilégios.

---

## Como o Sistema Funciona

### 1. WireGuard (`wg0`), Kill Switch e Redes Confiáveis
- **Comportamento padrão:** ao conectar em qualquer rede, o sistema sempre tenta subir o `wg0` com Kill Switch (`iptables`/`ip6tables` no `wg0.conf` e no `vpn-watchdog.sh`).
- **Portal cativo (Wi-Fi novo):** o dispatcher `/etc/NetworkManager/dispatcher.d/90-wg0-captive-portal` executa `/usr/local/sbin/wg0-captive-wait.sh`, liberando acesso temporário (padrão **300s**, configurável via `/etc/wireguard/captive-timeout.conf`) para login em portais cativos enquanto aguarda o handshake do `wg0`. O `vpn-watchdog.sh` respeita `/run/wg0-captive-wait.pid` durante essa janela.
- **SSIDs confiáveis (`/etc/wireguard/trusted-ssids.conf`):**
  - O `wg0` continua tentando conectar normalmente por padrão.
  - Se o `wg0` **falhar ao conectar** (20s no `vpn-watchdog.sh` ou timeout do `wg0-captive-wait.sh`) ou **cair** (3 falhas seguidas de verificação de saúde), é ativado o fallback automático (`/run/wg0-trusted-fallback`), desligando o `wg0` e removendo o Kill Switch para permitir navegação normal.
  - Ao sair do SSID confiável ou trocar de rede, as flags de fallback são limpas e o `wg0` volta a ser exigido automaticamente.
- **Modo corporativo vs. pessoal (`/etc/wireguard/wg-tray.conf`):**
  - `ALLOW_MANUAL_STOP=0` *(padrão, modo corporativo/restrito)*: a desativação manual do WireGuard pela interface Qt ou via `wg-control.sh stop` é **bloqueada** mesmo em SSIDs confiáveis; o gatilho de liberação é exclusivamente a falha/queda automática.
  - `ALLOW_MANUAL_STOP=1` *(modo pessoal/flexível)*: habilita o botão **Desconectar** e a ação na bandeja para parar o `wg0` manualmente.

```mermaid
flowchart TD
    A["Rede conectada (dispatcher do NetworkManager)"] --> B["wg0-captive-wait.sh: libera Kill Switch temporariamente"]
    B --> C{"Mesma rede de VPN_HOST?"}
    C -- Sim --> D["Mantém wg0 desativado (/run/wg0-at-home)"]
    C -- Não --> E["Aguarda handshake do wg0 (janela de portal cativo)"]
    E --> F{"Handshake OK?"}
    F -- Sim --> G["Inicia wg-quick@wg0 + aplica Kill Switch"]
    F -- Não --> H{"SSID confiável?"}
    H -- Sim --> I["Fallback confiável: para wg0 e remove Kill Switch"]
    H -- Não --> G

    G --> J["vpn-watchdog.sh: checagem de saúde (ping WG_GW ou link wg0)"]
    J -- Saudável --> G
    J -- "3 falhas / timeout" --> H

    K["Usuário clica Desconectar / wg-control.sh stop"] --> L{"ALLOW_MANUAL_STOP = 1?"}
    L -- Não --> M["Bloqueado por política de segurança"]
    L -- Sim --> N["Para wg0 e remove Kill Switch (/run/wg0-manual-stop)"]
```

### 2. Interface Qt (FortiClient VPN + WireGuard)
- **Barra de status superior:** exibe continuamente o estado do `WireGuard` e do `FortiVPN`.
- **Aba `FortiClient VPN`:** gerenciamento de perfis (salvos por usuário em `~/.config/openfortivpn-tray/`), opções de split-tunnel/coexistência com `wg0`, conexão via `pkexec` (`/opt/openfortivpn-tray/vpn_runner.py`) e log em tempo real.
- **Aba `WireGuard`:** botões **Conectar** e **Desconectar** (conforme `ALLOW_MANUAL_STOP`), indicador de confiança da rede, parâmetros atuais (SSID, interface física, IP local, gateway padrão, IP `wg0`, DNS) e visualização/edição (via admin) dos SSIDs confiáveis e timeout de portal cativo.
- **Interface bilíngue (EN / PT-BR):** detecta automaticamente o idioma do sistema (`LANG` / `LC_ALL`, com inglês como padrão) e permite alternar diretamente pelo seletor no topo da janela ou via `OPENFORTIVPN_TRAY_LANG=en|pt_BR`.

---

## Caso de Uso: OpenWrt + AdGuard Home + WireGuard (Rede Filtrada Always-On)

Este projeto foi validado em um cenário real com **OpenWrt + AdGuard Home + WireGuard** para manter filtragem de conteúdo via DNS tanto na rede local quanto em deslocamento:

* **No roteador (OpenWrt):**
  * **AdGuard Home** rodando diretamente no roteador para filtragem e políticas de DNS.
  * **DNS masquerade / redirecionamento no firewall** forçando todas as consultas DNS da rede para o AdGuard Home.
  * **Servidor WireGuard** no próprio roteador, garantindo que notebooks com este gerenciador mantenham a mesma política fora da rede local.
  * **Bloqueio de DNS criptografado** e **bloqueio de registros DNS `HTTPS`/`SVCB` (`recordtype = 65`)** para evitar *Encrypted Client Hello* (ECH) e forçar o handshake com domínio visível/aberto.
* **No cliente Linux (este projeto):**
  1. **Filtragem contínua sem travar em Wi-Fi público:** apontar o `DNS` do `wg0.conf` para o AdGuard Home com um Kill Switch rígido em `iptables` normalmente impede o login em portais cativos (hotéis, aeroportos, cafés). Aqui, `90-wg0-captive-portal` e `wg0-captive-wait.sh` abrem uma janela temporária até o handshake do WireGuard completar, reaplicando em seguida o Kill Switch e o DNS via AdGuard Home.
  2. **Coexistência com OpenFortiVPN corporativa:** manter `--set-routes=1` com `--set-dns=0` e `--half-internet-routes=0` no perfil FortiClient permite acessar as sub-redes corporativas pelo `ppp0` sem perder a filtragem de DNS do AdGuard Home nem o túnel `wg0`.
  3. **Bypass na rede local (`VPN_HOST`):** quando o dispositivo está fisicamente na LAN do roteador OpenWrt, a detecção via `VPN_HOST` mantém o `wg0` desativado automaticamente, pois o roteador já aplica as mesmas regras localmente.
* **Limitações assumidas (escopo / hardware do roteador):**
  * Não utiliza proxy de SNI (o hardware do roteador não comportaria).
  * Não bloqueia conexões diretas por IP que não passaram por consulta prévia no AdGuard Home.
  * Mesmo com esses limites conscientes, o conjunto entrega uma rede leve, prática e razoavelmente segura para evitar acesso a conteúdo impróprio.

---

### 3. Segurança e Separação de Privilégios
- **Polkit (`/etc/polkit-1/rules.d/49-openfortivpn-wg-tray.rules`):** permite a usuários em sessão gráfica local ativa executar sem senha apenas:
  - `/opt/openfortivpn-tray/vpn_runner.py` (conectar/desconectar FortiClient VPN)
  - `/usr/local/sbin/wg-control.sh` (`start`, e `stop` apenas quando `ALLOW_MANUAL_STOP=1`)
- **Usuário administrador dedicado (`wgadmin`):** criado opcionalmente para administrar `/etc/wireguard/*` e atualizações globais. Usuários comuns/devs recebem apenas uma whitelist de gerenciamento de pacotes em `/etc/sudoers.d/90-dev-packages` (`apt`, `apt-get`, `dpkg`, `snap`, `flatpak`, etc.), sem `sudo` irrestrito para alterar ou parar o WireGuard.

---

## Capturas de Tela

| Aba WireGuard e Parâmetros de Rede | Aba FortiClient / OpenFortiVPN | Ícone na Bandeja e Menu de Contexto |
| :---: | :---: | :---: |
| ![Aba WireGuard](docs/screenshots/wireguard-tab.jpg) | ![Aba FortiClient VPN](docs/screenshots/forticlient-tab.png) | ![Menu da bandeja](docs/screenshots/tray-menu.jpg) |

---

## Estrutura do Projeto

- `main.py`, `ui_main.py`, `vpn_manager.py`, `vpn_runner.py`, `config_manager.py`: aplicação PyQt5 e auxiliar de execução do OpenFortiVPN.
- `install.sh`: instalador do app e dos scripts/serviços de sistema.
- `setup-wg-admin.sh`: script pós-criação do usuário admin para aplicar instalação global, permissões e whitelist de dev no `sudoers`.
- `system/`: arquivos instalados no sistema (`/usr/local/sbin/`, `/etc/NetworkManager/dispatcher.d/`, `/etc/systemd/system/`, `/etc/polkit-1/rules.d/`, `/etc/wireguard/`).
- `android/`: cliente Android nativo em Kotlin + Jetpack Compose (`com.captiveguard.vpn`) com as mesmas regras de negócio da versão desktop, suporte a Device Owner (VPN Always-On, Kill Switch Lockdown e bloqueio contra desativação manual), sincronização JSON por conta Google direto do OpenWrt com interface somente leitura e monitoramento/desinstalação de apps 18+ via Google Play. Veja [android/README.md](android/README.md).
- `openwrt/`: endpoint HTTPS JSON leve (`uhttpd` CGI) e scripts auxiliares para servir políticas e peers WireGuard por conta Google diretamente no roteador OpenWrt. Veja [openwrt/README.md](openwrt/README.md).
- `tests/`: testes unitários (`config_manager`).

---

## Configuração

1. **WireGuard (`/etc/wireguard/wg0.conf`):**
   - Deve pertencer a `root:root` com permissão `600`.
   - O diretório `/etc/wireguard` deve ter permissão `711` (ou `755`) para que o app Qt consiga ler `trusted-ssids.conf` e `wg-tray.conf` mantendo `wg0.conf` protegido.
2. **Política e parâmetros (`/etc/wireguard/wg-tray.conf`):**
   - `ALLOW_MANUAL_STOP`: `0` (corporativo, padrão) ou `1` (permite parada manual).
   - `VPN_HOST`: hostname ou IP opcional do gateway VPN na rede corporativa; quando o gateway físico ou IP público coincide com esse host, o `wg0` permanece desativado.
   - `WG_GW`: IP opcional do gateway do túnel WireGuard para checagem por `ping` no `vpn-watchdog.sh`; deixe vazio para verificar apenas o estado da interface `wg0`.
3. **SSIDs confiáveis (`/etc/wireguard/trusted-ssids.conf`):**
   - Um SSID por linha (linhas vazias e iniciadas com `#` são ignoradas), permissão `644 root:root`.
   - O `install.sh` preserva os arquivos existentes em `/etc/wireguard/` durante atualizações.
4. **Perfis FortiClient VPN:**
   - Configurados diretamente na aba **FortiClient VPN** da interface gráfica.

---

## Instalação

### Instalação global (app + scripts de sistema)
```bash
sudo ./install.sh --global
```
- Instala o app em `/opt/openfortivpn-tray`, atalhos em `/usr/local/share/applications` e `/etc/xdg/autostart`.
- Instala os scripts em `/usr/local/sbin/`, dispatcher do NetworkManager, units do `systemd`, regra do Polkit, `trusted-ssids.conf` e `wg-tray.conf` (se não existirem).

### Apenas scripts de sistema
```bash
sudo ./install.sh --system-scripts
```

### Apenas atalho local do usuário
```bash
./install.sh --autostart
```

### Configuração com usuário admin separado (`wgadmin`)
1. Crie o usuário administrador:
   ```bash
   sudo adduser wgadmin
   ```
2. Aplique a configuração completa:
   ```bash
   sudo ./setup-wg-admin.sh --admin-user wgadmin
   ```
3. Reinicie a sessão dos usuários alterados e reabra o app na bandeja.

---

## Atualização

Após configurar o usuário `wgadmin`, execute atualizações do app e dos scripts como administrador:

```bash
su - wgadmin -c "sudo /caminho/do/projeto/install.sh --global"
```

- `/etc/wireguard/wg0.conf`, `/etc/wireguard/wg-tray.conf` e `/etc/wireguard/trusted-ssids.conf` já existentes no sistema são preservados.

---

## Testes

```bash
python3 -m unittest discover -s tests
```

---

## Licença

Este projeto é distribuído sob a licença **GNU General Public License v3.0 (GPLv3)** — consulte o arquivo [LICENSE](LICENSE).
