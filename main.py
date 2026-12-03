#!/usr/bin/env python3
"""Entry point for OpenFortiVPN + WireGuard System Tray Manager."""

from __future__ import annotations

import argparse
import os
import sys

from PyQt5.QtNetwork import QLocalServer, QLocalSocket
from PyQt5.QtWidgets import QApplication

from config_manager import ConfigManager
from ui_main import MainWindow
from vpn_manager import VpnManager

SERVER_NAME = f"openfortivpn-wg-tray-instance-{os.getuid()}"


def main() -> int:
    parser = argparse.ArgumentParser(description="OpenFortiVPN + WireGuard Tray")
    parser.add_argument(
        "--minimized",
        action="store_true",
        help="Iniciar minimizado na bandeja do sistema",
    )
    args = parser.parse_args()

    app = QApplication(sys.argv)
    app.setApplicationName("OpenFortiVPN Manager")
    app.setDesktopFileName("openfortivpn-tray")
    app.setQuitOnLastWindowClosed(False)

    # Single-instance check: if already running, ask it to show its window
    probe = QLocalSocket()
    probe.connectToServer(SERVER_NAME)
    if probe.waitForConnected(300):
        probe.write(b"SHOW\n")
        probe.flush()
        probe.waitForBytesWritten(300)
        probe.disconnectFromServer()
        return 0

    QLocalServer.removeServer(SERVER_NAME)
    server = QLocalServer(app)
    server.listen(SERVER_NAME)

    config_manager = ConfigManager()
    vpn_manager = VpnManager()
    window = MainWindow(config_manager, vpn_manager)
    app.setWindowIcon(window.windowIcon())

    def on_new_connection() -> None:
        conn = server.nextPendingConnection()
        if conn:
            conn.readyRead.connect(lambda: window.show_and_raise())
            window.show_and_raise()

    server.newConnection.connect(on_new_connection)

    if not args.minimized:
        window.show_and_raise()

    return app.exec_()


if __name__ == "__main__":
    sys.exit(main())
