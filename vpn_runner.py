#!/usr/bin/env python3
"""Root helper executed via pkexec to run openfortivpn alongside WireGuard.

Reads commands from stdin (specifically 'QUIT' or EOF) to cleanly terminate
openfortivpn and remove any temporary routes without requiring a second
authentication prompt.
"""

from __future__ import annotations

import argparse
import os
import re
import signal
import socket
import subprocess
import sys
import threading
import time
from typing import List, Optional, Tuple


def _find_physical_default_route() -> Optional[Tuple[str, str]]:
    """Return (gateway_ip, interface) from main routing table, ignoring wg/ppp."""
    try:
        out = subprocess.check_output(
            ["ip", "-4", "route", "show", "table", "main", "default"],
            text=True,
            stderr=subprocess.DEVNULL,
        )
    except subprocess.SubprocessError:
        return None

    for line in out.splitlines():
        parts = line.split()
        if "via" in parts and "dev" in parts:
            gw = parts[parts.index("via") + 1]
            dev = parts[parts.index("dev") + 1]
            if not dev.startswith(("wg", "ppp", "tun")):
                return gw, dev
    return None


def _resolve_host_ip(host: str) -> Optional[str]:
    """Resolve hostname or return IPv4 address."""
    try:
        return socket.gethostbyname(host)
    except OSError:
        return None


def _add_gateway_bypass(host: str) -> Optional[List[str]]:
    """Add a /32 route for the VPN gateway via the physical default gateway."""
    ip = _resolve_host_ip(host)
    phys = _find_physical_default_route()
    if not ip or not phys:
        return None
    gw, dev = phys
    cmd = ["ip", "route", "replace", f"{ip}/32", "via", gw, "dev", dev]
    try:
        subprocess.check_call(cmd, stderr=subprocess.DEVNULL)
        print(f"[runner] Rota de bypass adicionada: {ip}/32 via {gw} dev {dev}", flush=True)
        return [f"{ip}/32", "via", gw, "dev", dev]
    except subprocess.SubprocessError as exc:
        print(f"[runner] Aviso: falha ao adicionar rota de bypass: {exc}", flush=True)
        return None


def _wait_for_ppp_and_add_routes(
    routes: List[str], stop_event: threading.Event
) -> None:
    """Wait for a ppp interface to appear with an IPv4 address and add routes."""
    if not routes:
        return

    iface: Optional[str] = None
    for _ in range(60):
        if stop_event.is_set():
            return
        try:
            out = subprocess.check_output(
                ["ip", "-4", "-o", "addr", "show"],
                text=True,
                stderr=subprocess.DEVNULL,
            )
            for line in out.splitlines():
                match = re.match(r"^\d+:\s+(ppp\d+)\s+", line)
                if match:
                    iface = match.group(1)
                    break
        except subprocess.SubprocessError:
            pass
        if iface:
            break
        time.sleep(0.5)

    if not iface:
        print("[runner] Aviso: interface ppp não detectada para rotas personalizadas.", flush=True)
        return

    for route in routes:
        try:
            subprocess.check_call(
                ["ip", "route", "replace", route, "dev", iface],
                stderr=subprocess.STDOUT,
            )
            print(f"[runner] Rota adicionada: {route} dev {iface}", flush=True)
        except subprocess.SubprocessError as exc:
            print(f"[runner] Falha ao adicionar rota {route}: {exc}", flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description="OpenFortiVPN root runner")
    parser.add_argument("--config", required=True, help="Path to openfortivpn config file")
    parser.add_argument("--host", default="", help="VPN gateway host for optional WG bypass")
    parser.add_argument("--bypass-wg", action="store_true", help="Bypass WireGuard for VPN gateway")
    parser.add_argument("--custom-route", action="append", default=[], help="Custom CIDR route via ppp")
    args = parser.parse_args()

    bypass_route_spec: Optional[List[str]] = None
    if args.bypass_wg and args.host:
        bypass_route_spec = _add_gateway_bypass(args.host)

    stop_event = threading.Event()
    proc = subprocess.Popen(
        ["/usr/bin/openfortivpn", "-c", args.config],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        bufsize=1,
    )

    def terminate_vpn() -> None:
        stop_event.set()
        if proc.poll() is None:
            proc.send_signal(signal.SIGTERM)
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()

    def watch_stdin() -> None:
        try:
            for line in sys.stdin:
                if line.strip().upper() == "QUIT":
                    break
        except Exception:
            pass
        terminate_vpn()

    stdin_thread = threading.Thread(target=watch_stdin, daemon=True)
    stdin_thread.start()

    if args.custom_route:
        route_thread = threading.Thread(
            target=_wait_for_ppp_and_add_routes,
            args=(args.custom_route, stop_event),
            daemon=True,
        )
        route_thread.start()

    def handle_signal(signum: int, _frame: object) -> None:
        terminate_vpn()

    signal.signal(signal.SIGTERM, handle_signal)
    signal.signal(signal.SIGINT, handle_signal)

    try:
        if proc.stdout is not None:
            for line in proc.stdout:
                print(line, end="", flush=True)
        return proc.wait()
    finally:
        stop_event.set()
        if bypass_route_spec:
            try:
                subprocess.call(
                    ["ip", "route", "del", *bypass_route_spec],
                    stderr=subprocess.DEVNULL,
                )
                print("[runner] Rota de bypass removida.", flush=True)
            except subprocess.SubprocessError:
                pass
        if os.path.exists(args.config):
            try:
                os.remove(args.config)
            except OSError:
                pass


if __name__ == "__main__":
    sys.exit(main())
