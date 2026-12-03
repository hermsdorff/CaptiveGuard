"""PyQt5 Main Window and System Tray application for OpenFortiVPN + WireGuard."""

from __future__ import annotations

from typing import Optional

from PyQt5.QtCore import QRect, Qt
from PyQt5.QtGui import QColor, QCloseEvent, QIcon, QPainter, QPainterPath, QPen, QPixmap
from PyQt5.QtWidgets import (
    QAction,
    QApplication,
    QCheckBox,
    QComboBox,
    QFormLayout,
    QFrame,
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMainWindow,
    QMenu,
    QMessageBox,
    QPlainTextEdit,
    QPushButton,
    QScrollArea,
    QSpinBox,
    QSplitter,
    QStackedWidget,
    QSystemTrayIcon,
    QTabWidget,
    QToolButton,
    QVBoxLayout,
    QWidget,
)

from config_manager import ConfigManager, VpnProfile
from i18n import get_language, set_language, tr
from vpn_manager import VpnManager, VpnState


MATERIAL3_STYLESHEET = """
QMainWindow, QWidget#centralRoot {
    background-color: #F7F9FC;
    color: #1F1F1F;
    font-family: "Inter", "Roboto", "Noto Sans", "Segoe UI", sans-serif;
    font-size: 13px;
}

QLabel {
    color: #1F1F1F;
    background: transparent;
}

QLabel#pageTitle {
    font-size: 18px;
    font-weight: 600;
    color: #1F1F1F;
}

QLabel#sectionTitle {
    font-size: 14px;
    font-weight: 600;
    color: #0B57D0;
}

QLabel#mutedLabel {
    color: #5E5E5E;
    font-size: 12px;
}

QLabel#detailKey {
    color: #444746;
    font-weight: 600;
    font-size: 12px;
}

QLabel#detailValue {
    color: #1F1F1F;
    font-size: 13px;
}

QFrame#m3Card {
    background-color: #FFFFFF;
    border: 1px solid #E0E3E7;
    border-radius: 16px;
}

QFrame#m3SurfaceCard {
    background-color: #EFF3F9;
    border: 1px solid #DFE4EC;
    border-radius: 16px;
}

QFrame#m3Banner {
    background-color: #FFF4E5;
    border: 1px solid #F5C278;
    border-radius: 12px;
}

QTabWidget::pane {
    border: none;
    background: transparent;
    margin-top: 8px;
}

QTabBar::tab {
    background: transparent;
    color: #444746;
    font-weight: 600;
    font-size: 13px;
    padding: 10px 22px;
    min-width: 120px;
    border: none;
    border-bottom: 3px solid transparent;
    margin-right: 6px;
}

QTabBar::tab:hover {
    color: #0B57D0;
    background-color: #E8EEF7;
    border-top-left-radius: 10px;
    border-top-right-radius: 10px;
}

QTabBar::tab:selected {
    color: #0B57D0;
    border-bottom: 3px solid #0B57D0;
}

QListWidget {
    background-color: transparent;
    border: none;
    outline: none;
    padding: 2px;
}

QListWidget::item {
    background-color: transparent;
    color: #1F1F1F;
    padding: 10px 14px;
    margin: 2px 0px;
    border-radius: 20px;
}

QListWidget::item:hover:!selected {
    background-color: #E3E9F2;
}

QListWidget::item:selected {
    background-color: #D3E3FD;
    color: #041E49;
    font-weight: 600;
}

QLineEdit, QSpinBox, QPlainTextEdit {
    background-color: #FFFFFF;
    color: #1F1F1F;
    border: 1px solid #C4C6D0;
    border-radius: 10px;
    padding: 7px 12px;
    selection-background-color: #D3E3FD;
    selection-color: #041E49;
}

QLineEdit:focus, QSpinBox:focus, QPlainTextEdit:focus {
    border: 2px solid #0B57D0;
    padding: 6px 11px;
}

QLineEdit:disabled, QSpinBox:disabled, QPlainTextEdit:disabled {
    background-color: #F1F3F4;
    color: #80868B;
}

QPlainTextEdit#logView {
    background-color: #F8FAFD;
    border: 1px solid #E0E3E7;
    border-radius: 12px;
    font-family: "JetBrains Mono", "Fira Code", "Consolas", monospace;
    font-size: 12px;
    padding: 8px;
}

QCheckBox {
    spacing: 8px;
    color: #1F1F1F;
    padding: 2px 0px;
}

QCheckBox::indicator {
    width: 18px;
    height: 18px;
    border-radius: 4px;
    border: 2px solid #74777F;
    background: #FFFFFF;
}

QCheckBox::indicator:checked {
    background-color: #0B57D0;
    border-color: #0B57D0;
}

QPushButton, QToolButton {
    background-color: #E8EEF7;
    color: #041E49;
    border: none;
    border-radius: 18px;
    padding: 8px 16px;
    font-weight: 600;
    font-size: 13px;
}

QPushButton:hover, QToolButton:hover {
    background-color: #D8E2F3;
}

QPushButton:pressed, QToolButton:pressed {
    background-color: #C7D6EE;
}

QPushButton:disabled, QToolButton:disabled {
    background-color: #E3E5E8;
    color: #9AA0A6;
}

QPushButton[variant="primary"] {
    background-color: #0B57D0;
    color: #FFFFFF;
}
QPushButton[variant="primary"]:hover {
    background-color: #0842A0;
}
QPushButton[variant="primary"]:disabled {
    background-color: #E3E5E8;
    color: #9AA0A6;
}

QPushButton[variant="success"] {
    background-color: #146C2E;
    color: #FFFFFF;
}
QPushButton[variant="success"]:hover {
    background-color: #0F5223;
}
QPushButton[variant="success"]:disabled {
    background-color: #E3E5E8;
    color: #9AA0A6;
}

QPushButton[variant="danger"] {
    background-color: #B3261E;
    color: #FFFFFF;
}
QPushButton[variant="danger"]:hover {
    background-color: #8C1D18;
}
QPushButton[variant="danger"]:disabled {
    background-color: #E3E5E8;
    color: #9AA0A6;
}

QPushButton[variant="tonal"] {
    background-color: #D3E3FD;
    color: #041E49;
}
QPushButton[variant="tonal"]:hover {
    background-color: #C2D7FA;
}
QPushButton[variant="tonal"]:disabled {
    background-color: #E3E5E8;
    color: #9AA0A6;
}

QPushButton[variant="outlined"] {
    background-color: transparent;
    color: #0B57D0;
    border: 1px solid #74777F;
}
QPushButton[variant="outlined"]:hover {
    background-color: #EEF3FC;
}
QPushButton[variant="outlined"]:disabled {
    background-color: transparent;
    color: #9AA0A6;
    border-color: #D2D5DA;
}

QPushButton[variant="danger-outlined"] {
    background-color: transparent;
    color: #B3261E;
    border: 1px solid #E0B4B2;
}
QPushButton[variant="danger-outlined"]:hover {
    background-color: #FCEEEE;
}
QPushButton[variant="danger-outlined"]:disabled {
    background-color: transparent;
    color: #9AA0A6;
    border-color: #D2D5DA;
}

QSplitter::handle {
    background-color: transparent;
    width: 10px;
}

QScrollArea {
    background: transparent;
    border: none;
}

QScrollBar:vertical {
    background: transparent;
    width: 8px;
    margin: 4px 0px;
}

QScrollBar::handle:vertical {
    background: #C4C6D0;
    border-radius: 4px;
    min-height: 24px;
}

QScrollBar::handle:vertical:hover {
    background: #8E9199;
}

QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical {
    height: 0px;
}
"""


def _badge_style(bg: str, fg: str) -> str:
    return (
        f"padding: 5px 14px; border-radius: 14px; "
        f"background-color: {bg}; color: {fg}; font-weight: 600; font-size: 12px;"
    )


def create_status_icon(
    color_hex: str,
    inner_text: str = "F",
    ring_progress: Optional[float] = None,
) -> QIcon:
    """Render a crisp shield status icon in memory for the system tray."""
    pixmap = QPixmap(64, 64)
    pixmap.fill(Qt.transparent)
    painter = QPainter(pixmap)
    painter.setRenderHint(QPainter.Antialiasing)

    if ring_progress is not None:
        progress = max(0.0, min(1.0, float(ring_progress)))
        ring_rect = QRect(4, 4, 56, 56)
        painter.setPen(QPen(QColor(220, 53, 69, 60), 5, Qt.SolidLine, Qt.RoundCap))
        painter.setBrush(Qt.NoBrush)
        painter.drawArc(ring_rect, 0, 360 * 16)

        if progress > 0.0:
            painter.setPen(QPen(QColor("#dc3545"), 5, Qt.SolidLine, Qt.RoundCap))
            span = -int(round(progress * 360 * 16))
            painter.drawArc(ring_rect, 90 * 16, span)

        painter.save()
        painter.translate(10, 10)
        painter.scale(44.0 / 64.0, 44.0 / 64.0)

    shield = QPainterPath()
    shield.moveTo(32, 4)
    shield.lineTo(56, 12)
    shield.lineTo(56, 28)
    shield.cubicTo(56, 44, 42, 55, 32, 60)
    shield.cubicTo(22, 55, 8, 44, 8, 28)
    shield.lineTo(8, 12)
    shield.closeSubpath()

    painter.setBrush(QColor(color_hex))
    painter.setPen(QPen(QColor("#1e1e1e"), 3, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
    painter.drawPath(shield)

    painter.setPen(QColor("#ffffff"))
    font = painter.font()
    font.setBold(True)
    font.setPixelSize(30)
    painter.setFont(font)
    painter.drawText(QRect(0, 4, 64, 52), Qt.AlignCenter, inner_text)

    if ring_progress is not None:
        painter.restore()

    painter.end()
    return QIcon(pixmap)


class MainWindow(QMainWindow):
    """Configuration, connection, and tray management window."""

    def __init__(
        self,
        config_manager: ConfigManager,
        vpn_manager: VpnManager,
        parent: Optional[QWidget] = None,
    ) -> None:
        super().__init__(parent)
        self.config_manager = config_manager
        self.vpn_manager = vpn_manager
        self._current_profile_id: Optional[str] = None
        self._is_editing = False
        self._is_creating_new = False
        self._force_quit = False
        self._last_detected_cert: Optional[str] = None
        self._wg_active = False
        self._current_ssid = ""
        self._ssid_trusted = False
        self._ssids_dirty = False
        self._last_loaded_ssids_raw = ""
        self._loaded_captive_minutes = max(
            1, self.vpn_manager.read_captive_timeout_seconds() // 60
        )
        self._current_vpn_state = VpnState.DISCONNECTED.value
        self._captive_active = False
        self._captive_elapsed = 0
        self._captive_timeout = 300

        self.setWindowTitle(tr("window_title"))
        self.resize(960, 680)
        self.setStyleSheet(MATERIAL3_STYLESHEET)

        self._icons = {
            VpnState.DISCONNECTED.value: create_status_icon("#6c757d"),
            VpnState.CONNECTING.value: create_status_icon("#f0ad4e"),
            VpnState.CONNECTED.value: create_status_icon("#28a745"),
            VpnState.ERROR.value: create_status_icon("#dc3545"),
        }
        self.setWindowIcon(self._icons[VpnState.DISCONNECTED.value])

        self._build_ui()
        self._build_tray()
        self._connect_signals()
        self._reload_profile_list()
        self.vpn_manager.check_wireguard_status()

    def _make_card(self, object_name: str = "m3Card") -> QFrame:
        card = QFrame()
        card.setObjectName(object_name)
        return card

    def _build_ui(self) -> None:
        central = QWidget(self)
        central.setObjectName("centralRoot")
        self.setCentralWidget(central)
        root_layout = QVBoxLayout(central)
        root_layout.setContentsMargins(16, 14, 16, 14)
        root_layout.setSpacing(12)

        # Top app bar / status chips (always visible across tabs)
        header_layout = QHBoxLayout()
        header_layout.setSpacing(10)
        self.app_title_label = QLabel(tr("app_title"))
        self.app_title_label.setObjectName("pageTitle")
        header_layout.addWidget(self.app_title_label)
        header_layout.addStretch()

        self.lang_label = QLabel(tr("lang_label"))
        self.lang_label.setObjectName("mutedLabel")
        self.lang_combo = QComboBox()
        self.lang_combo.addItem("English", "en")
        self.lang_combo.addItem("Português (BR)", "pt_BR")
        self.lang_combo.setCurrentIndex(1 if get_language() == "pt_BR" else 0)
        header_layout.addWidget(self.lang_label)
        header_layout.addWidget(self.lang_combo)

        self.wg_badge = QLabel(tr("wg_checking"))
        self.wg_badge.setStyleSheet(_badge_style("#E1E3E1", "#444746"))
        self.vpn_badge = QLabel(tr("forti_status", status=tr("state_disconnected"), suffix=""))
        self.vpn_badge.setStyleSheet(_badge_style("#E1E3E1", "#444746"))
        header_layout.addWidget(self.wg_badge)
        header_layout.addWidget(self.vpn_badge)
        root_layout.addLayout(header_layout)

        # Tabs: FortiClient VPN & WireGuard
        self.tabs = QTabWidget()
        self.tabs.setUsesScrollButtons(False)
        self.tabs.tabBar().setExpanding(False)
        self.tabs.tabBar().setElideMode(Qt.ElideNone)
        root_layout.addWidget(self.tabs, stretch=1)

        # --- Tab 1: FortiClient VPN ---
        forti_tab = QWidget()
        forti_layout = QVBoxLayout(forti_tab)
        forti_layout.setContentsMargins(0, 8, 0, 0)
        forti_layout.setSpacing(12)

        splitter = QSplitter(Qt.Horizontal)
        splitter.setHandleWidth(14)
        splitter.setChildrenCollapsible(False)
        forti_layout.addWidget(splitter, stretch=1)

        # Left pane: M3 Navigation/List card
        left_card = self._make_card("m3SurfaceCard")
        left_layout = QVBoxLayout(left_card)
        left_layout.setContentsMargins(14, 14, 14, 14)
        left_layout.setSpacing(10)

        self.list_header_label = QLabel(tr("saved_connections"))
        self.list_header_label.setObjectName("sectionTitle")
        left_layout.addWidget(self.list_header_label)

        self.profile_list = QListWidget()
        left_layout.addWidget(self.profile_list, stretch=1)

        btn_row_top = QHBoxLayout()
        btn_row_top.setSpacing(8)
        self.new_btn = QPushButton(tr("btn_new"))
        self.new_btn.setProperty("variant", "tonal")
        self.edit_btn = QPushButton(tr("btn_edit"))
        self.edit_btn.setProperty("variant", "outlined")
        self.edit_btn.setEnabled(False)
        btn_row_top.addWidget(self.new_btn)
        btn_row_top.addWidget(self.edit_btn)
        left_layout.addLayout(btn_row_top)

        btn_row_bottom = QHBoxLayout()
        btn_row_bottom.setSpacing(8)
        self.dup_btn = QPushButton(tr("btn_duplicate"))
        self.dup_btn.setProperty("variant", "outlined")
        self.dup_btn.setEnabled(False)
        self.del_btn = QPushButton(tr("btn_delete"))
        self.del_btn.setProperty("variant", "danger-outlined")
        self.del_btn.setEnabled(False)
        btn_row_bottom.addWidget(self.dup_btn)
        btn_row_bottom.addWidget(self.del_btn)
        left_layout.addLayout(btn_row_bottom)

        splitter.addWidget(left_card)

        # Right pane: stacked detail/edit + collapsible log card
        right_widget = QWidget()
        self.right_layout = QVBoxLayout(right_widget)
        self.right_layout.setContentsMargins(4, 0, 0, 0)
        self.right_layout.setSpacing(12)

        self.right_stack = QStackedWidget()
        self.right_layout.addWidget(self.right_stack, stretch=1)

        # Page 0: Empty state
        empty_card = self._make_card()
        empty_layout = QVBoxLayout(empty_card)
        empty_layout.setContentsMargins(24, 24, 24, 24)
        empty_layout.addStretch()
        self.empty_title_label = QLabel(tr("empty_title"))
        self.empty_title_label.setObjectName("pageTitle")
        self.empty_title_label.setAlignment(Qt.AlignCenter)
        self.empty_subtitle_label = QLabel(tr("empty_hint"))
        self.empty_subtitle_label.setObjectName("mutedLabel")
        self.empty_subtitle_label.setWordWrap(True)
        self.empty_subtitle_label.setAlignment(Qt.AlignCenter)
        empty_layout.addWidget(self.empty_title_label)
        empty_layout.addWidget(self.empty_subtitle_label)
        empty_layout.addStretch()
        self.right_stack.addWidget(empty_card)

        # Page 1: Read-only VPN Detail View
        view_scroll = QScrollArea()
        view_scroll.setWidgetResizable(True)
        view_scroll.setFrameShape(QFrame.NoFrame)
        view_container = QWidget()
        view_layout = QVBoxLayout(view_container)
        view_layout.setContentsMargins(0, 0, 2, 0)
        view_layout.setSpacing(12)

        detail_card = self._make_card()
        detail_layout = QVBoxLayout(detail_card)
        detail_layout.setContentsMargins(18, 16, 18, 16)
        detail_layout.setSpacing(12)

        # Header inside detail card: Name + Host + Connect/Disconnect/Edit
        detail_header = QHBoxLayout()
        detail_header.setSpacing(10)
        title_col = QVBoxLayout()
        title_col.setSpacing(2)
        self.view_name_label = QLabel("-")
        self.view_name_label.setObjectName("pageTitle")
        self.view_host_label = QLabel("-")
        self.view_host_label.setObjectName("mutedLabel")
        title_col.addWidget(self.view_name_label)
        title_col.addWidget(self.view_host_label)
        detail_header.addLayout(title_col, stretch=1)

        self.connect_btn = QPushButton(tr("btn_connect"))
        self.connect_btn.setProperty("variant", "success")
        self.connect_btn.setMinimumWidth(115)
        self.disconnect_btn = QPushButton(tr("btn_disconnect"))
        self.disconnect_btn.setProperty("variant", "danger")
        self.disconnect_btn.setMinimumWidth(115)
        self.disconnect_btn.setEnabled(False)
        self.detail_edit_btn = QPushButton(tr("btn_edit"))
        self.detail_edit_btn.setProperty("variant", "tonal")
        detail_header.addWidget(self.connect_btn)
        detail_header.addWidget(self.disconnect_btn)
        detail_header.addWidget(self.detail_edit_btn)
        detail_layout.addLayout(detail_header)

        # Banner for detected SSL certificate in view mode
        self.cert_banner = self._make_card("m3Banner")
        cert_banner_layout = QHBoxLayout(self.cert_banner)
        cert_banner_layout.setContentsMargins(12, 8, 12, 8)
        self.cert_banner_label = QLabel(tr("cert_detected_banner"))
        self.cert_banner_label.setWordWrap(True)
        self.view_apply_cert_btn = QPushButton(tr("btn_trust_cert"))
        self.view_apply_cert_btn.setProperty("variant", "tonal")
        cert_banner_layout.addWidget(self.cert_banner_label, stretch=1)
        cert_banner_layout.addWidget(self.view_apply_cert_btn)
        self.cert_banner.setVisible(False)
        detail_layout.addWidget(self.cert_banner)

        # Read-only summary grid
        summary_form = QFormLayout()
        summary_form.setHorizontalSpacing(16)
        summary_form.setVerticalSpacing(8)
        self.view_user_label = QLabel("-")
        self.view_realm_label = QLabel("-")
        self.view_cert_label = QLabel("-")
        self.view_cert_label.setWordWrap(True)
        self.view_flags_label = QLabel("-")
        self.view_flags_label.setWordWrap(True)
        self.view_wg_label = QLabel("-")
        self.view_wg_label.setWordWrap(True)
        self.view_routes_label = QLabel("-")
        self.view_routes_label.setWordWrap(True)

        for lbl in (
            self.view_user_label,
            self.view_realm_label,
            self.view_cert_label,
            self.view_flags_label,
            self.view_wg_label,
            self.view_routes_label,
        ):
            lbl.setObjectName("detailValue")

        def _key(text: str) -> QLabel:
            k = QLabel(text)
            k.setObjectName("detailKey")
            return k

        self.view_user_key = _key(tr("lbl_user"))
        self.view_realm_key = _key("Realm:")
        self.view_cert_key = _key(tr("form_trusted_cert"))
        self.view_flags_key = _key(tr("lbl_ssl_ppp"))
        self.view_wg_key = _key(tr("lbl_split_wg"))
        self.view_routes_key = _key(tr("lbl_extra_routes"))

        summary_form.addRow(self.view_user_key, self.view_user_label)
        summary_form.addRow(self.view_realm_key, self.view_realm_label)
        summary_form.addRow(self.view_cert_key, self.view_cert_label)
        summary_form.addRow(self.view_flags_key, self.view_flags_label)
        summary_form.addRow(self.view_wg_key, self.view_wg_label)
        summary_form.addRow(self.view_routes_key, self.view_routes_label)
        detail_layout.addLayout(summary_form)

        view_layout.addWidget(detail_card)
        view_layout.addStretch()
        view_scroll.setWidget(view_container)
        self.right_stack.addWidget(view_scroll)

        # Page 2: Editable Form (only accessible after clicking VPN + Editar or Nova)
        edit_scroll = QScrollArea()
        edit_scroll.setWidgetResizable(True)
        edit_scroll.setFrameShape(QFrame.NoFrame)
        edit_container = QWidget()
        edit_layout = QVBoxLayout(edit_container)
        edit_layout.setContentsMargins(0, 0, 2, 0)
        edit_layout.setSpacing(12)

        conn_card = self._make_card()
        conn_card_layout = QVBoxLayout(conn_card)
        conn_card_layout.setContentsMargins(18, 16, 18, 16)
        conn_card_layout.setSpacing(10)

        self.conn_title_label = QLabel(tr("form_title"))
        self.conn_title_label.setObjectName("sectionTitle")
        conn_card_layout.addWidget(self.conn_title_label)

        form = QFormLayout()
        form.setHorizontalSpacing(14)
        form.setVerticalSpacing(10)

        self.name_edit = QLineEdit()
        self.name_edit.setPlaceholderText(tr("ph_name"))
        self.host_edit = QLineEdit()
        self.host_edit.setPlaceholderText(tr("ph_host"))

        self.port_spin = QSpinBox()
        self.port_spin.setRange(1, 65535)
        self.port_spin.setValue(443)

        self.user_edit = QLineEdit()
        self.user_edit.setPlaceholderText(tr("ph_username"))

        pass_layout = QHBoxLayout()
        pass_layout.setSpacing(8)
        self.pass_edit = QLineEdit()
        self.pass_edit.setEchoMode(QLineEdit.Password)
        self.pass_edit.setPlaceholderText(tr("ph_password"))
        self.show_pass_btn = QToolButton()
        self.show_pass_btn.setText(tr("btn_show"))
        self.show_pass_btn.setCheckable(True)
        pass_layout.addWidget(self.pass_edit)
        pass_layout.addWidget(self.show_pass_btn)

        self.realm_edit = QLineEdit()
        self.realm_edit.setPlaceholderText(tr("ph_realm"))

        cert_layout = QHBoxLayout()
        cert_layout.setSpacing(8)
        self.cert_edit = QLineEdit()
        self.cert_edit.setPlaceholderText(tr("ph_trusted_cert"))
        self.apply_cert_btn = QPushButton(tr("btn_use_detected"))
        self.apply_cert_btn.setProperty("variant", "tonal")
        self.apply_cert_btn.setVisible(False)
        cert_layout.addWidget(self.cert_edit)
        cert_layout.addWidget(self.apply_cert_btn)

        self.insecure_ssl_chk = QCheckBox(tr("chk_insecure_ssl"))
        self.pppd_accept_remote_chk = QCheckBox(tr("chk_pppd_remote"))

        self.form_name_label = QLabel(tr("form_name"))
        self.form_host_label = QLabel(tr("form_host"))
        self.form_port_label = QLabel(tr("form_port"))
        self.form_user_label = QLabel(tr("form_username"))
        self.form_pass_label = QLabel(tr("form_password"))
        self.form_realm_label = QLabel(tr("form_realm"))
        self.form_cert_label = QLabel(tr("form_trusted_cert"))
        form.addRow(self.form_name_label, self.name_edit)
        form.addRow(self.form_host_label, self.host_edit)
        form.addRow(self.form_port_label, self.port_spin)
        form.addRow(self.form_user_label, self.user_edit)
        form.addRow(self.form_pass_label, pass_layout)
        form.addRow(self.form_realm_label, self.realm_edit)
        form.addRow(self.form_cert_label, cert_layout)
        form.addRow("", self.insecure_ssl_chk)
        form.addRow("", self.pppd_accept_remote_chk)
        conn_card_layout.addLayout(form)
        edit_layout.addWidget(conn_card)

        wg_card = self._make_card()
        wg_layout = QVBoxLayout(wg_card)
        wg_layout.setContentsMargins(18, 16, 18, 16)
        wg_layout.setSpacing(8)

        self.wg_split_title_label = QLabel(tr("split_section_title"))
        self.wg_split_title_label.setObjectName("sectionTitle")
        wg_layout.addWidget(self.wg_split_title_label)

        self.set_routes_chk = QCheckBox(tr("chk_set_routes"))
        self.set_routes_chk.setChecked(True)
        self.half_routes_chk = QCheckBox(tr("chk_half_internet"))
        self.half_routes_chk.setChecked(False)
        self.set_dns_chk = QCheckBox(tr("chk_set_dns"))
        self.set_dns_chk.setChecked(False)
        self.bypass_wg_chk = QCheckBox(tr("chk_bypass_wg"))
        self.bypass_wg_chk.setChecked(True)

        custom_route_layout = QHBoxLayout()
        custom_route_layout.setSpacing(10)
        self.custom_routes_label = QLabel(tr("form_extra_routes"))
        custom_route_layout.addWidget(self.custom_routes_label)
        self.custom_routes_edit = QLineEdit()
        self.custom_routes_edit.setPlaceholderText(tr("ph_extra_routes"))
        custom_route_layout.addWidget(self.custom_routes_edit)

        wg_layout.addWidget(self.set_routes_chk)
        wg_layout.addWidget(self.half_routes_chk)
        wg_layout.addWidget(self.set_dns_chk)
        wg_layout.addWidget(self.bypass_wg_chk)
        wg_layout.addLayout(custom_route_layout)
        edit_layout.addWidget(wg_card)

        save_row = QHBoxLayout()
        save_row.setSpacing(10)
        save_row.addStretch()
        self.cancel_btn = QPushButton(tr("btn_cancel"))
        self.cancel_btn.setProperty("variant", "outlined")
        self.save_btn = QPushButton(tr("btn_save_profile"))
        self.save_btn.setProperty("variant", "primary")
        save_row.addWidget(self.cancel_btn)
        save_row.addWidget(self.save_btn)
        edit_layout.addLayout(save_row)

        edit_scroll.setWidget(edit_container)
        self.right_stack.addWidget(edit_scroll)

        # Collapsible Log Card below stack (starts minimized)
        self.log_card = self._make_card()
        log_layout = QVBoxLayout(self.log_card)
        log_layout.setContentsMargins(16, 10, 16, 10)
        log_layout.setSpacing(8)

        log_header = QHBoxLayout()
        self.log_title_label = QLabel(tr("log_title"))
        self.log_title_label.setObjectName("sectionTitle")
        self.toggle_log_btn = QPushButton(tr("btn_expand"))
        self.toggle_log_btn.setProperty("variant", "tonal")
        self.toggle_log_btn.setCheckable(True)
        self.toggle_log_btn.setChecked(False)
        log_header.addWidget(self.log_title_label)
        log_header.addStretch()
        log_header.addWidget(self.toggle_log_btn)
        log_layout.addLayout(log_header)

        self.log_view = QPlainTextEdit()
        self.log_view.setObjectName("logView")
        self.log_view.setReadOnly(True)
        self.log_view.setMaximumBlockCount(1000)
        self.log_view.setMinimumHeight(130)
        self.log_view.setVisible(False)
        log_layout.addWidget(self.log_view)
        self.right_layout.addWidget(self.log_card, stretch=0)

        splitter.addWidget(right_widget)
        splitter.setSizes([250, 680])
        self.tabs.addTab(forti_tab, tr("tab_forti"))

        # --- Tab 2: WireGuard ---
        wg_tab = QWidget()
        wg_tab_layout = QVBoxLayout(wg_tab)
        wg_tab_layout.setContentsMargins(0, 8, 0, 0)
        wg_tab_layout.setSpacing(12)

        wg_actions_card = self._make_card()
        wg_actions = QHBoxLayout(wg_actions_card)
        wg_actions.setContentsMargins(16, 12, 16, 12)
        wg_actions.setSpacing(10)

        self.wg_connect_btn = QPushButton(tr("btn_connect"))
        self.wg_connect_btn.setMinimumWidth(130)
        self.wg_connect_btn.setProperty("variant", "success")
        self.wg_disconnect_btn = QPushButton(tr("btn_disconnect"))
        self.wg_disconnect_btn.setMinimumWidth(130)
        self.wg_disconnect_btn.setProperty("variant", "danger")
        self.wg_disconnect_btn.setEnabled(False)
        self.wg_trust_badge = QLabel(tr("net_checking"))
        self.wg_trust_badge.setStyleSheet(_badge_style("#E1E3E1", "#444746"))

        wg_actions.addWidget(self.wg_connect_btn)
        wg_actions.addWidget(self.wg_disconnect_btn)
        wg_actions.addStretch()
        wg_actions.addWidget(self.wg_trust_badge)
        wg_tab_layout.addWidget(wg_actions_card)

        net_card = self._make_card()
        net_card_layout = QVBoxLayout(net_card)
        net_card_layout.setContentsMargins(18, 14, 18, 14)
        net_card_layout.setSpacing(10)
        self.net_title_label = QLabel(tr("net_params_title"))
        self.net_title_label.setObjectName("sectionTitle")
        net_card_layout.addWidget(self.net_title_label)

        net_form = QFormLayout()
        net_form.setHorizontalSpacing(16)
        net_form.setVerticalSpacing(6)
        self.wg_ssid_label = QLabel("-")
        self.wg_trust_label = QLabel("-")
        self.wg_iface_label = QLabel("-")
        self.wg_local_ip_label = QLabel("-")
        self.wg_gateway_label = QLabel("-")
        self.wg_ip_label = QLabel("-")
        self.wg_dns_label = QLabel("-")
        self.wg_ssid_key = QLabel(tr("lbl_current_ssid"))
        self.wg_trust_key = QLabel(tr("lbl_network_trust"))
        self.wg_iface_key = QLabel(tr("lbl_phys_iface"))
        self.wg_local_ip_key = QLabel(tr("lbl_local_ip"))
        self.wg_gateway_key = QLabel(tr("lbl_default_gw"))
        self.wg_ip_key = QLabel(tr("lbl_wg_ip"))
        self.wg_dns_key = QLabel(tr("lbl_active_dns"))
        net_form.addRow(self.wg_ssid_key, self.wg_ssid_label)
        net_form.addRow(self.wg_trust_key, self.wg_trust_label)
        net_form.addRow(self.wg_iface_key, self.wg_iface_label)
        net_form.addRow(self.wg_local_ip_key, self.wg_local_ip_label)
        net_form.addRow(self.wg_gateway_key, self.wg_gateway_label)
        net_form.addRow(self.wg_ip_key, self.wg_ip_label)
        net_form.addRow(self.wg_dns_key, self.wg_dns_label)
        net_card_layout.addLayout(net_form)

        timeout_row = QHBoxLayout()
        timeout_row.setSpacing(10)
        self.timeout_label = QLabel(tr("lbl_captive_timeout"))
        self.timeout_label.setObjectName("detailKey")
        self.captive_timeout_spin = QSpinBox()
        self.captive_timeout_spin.setRange(1, 60)
        self.captive_timeout_spin.setSuffix(" min")
        self.captive_timeout_spin.setValue(self._loaded_captive_minutes)
        self.wg_save_timeout_btn = QPushButton(tr("btn_save_timeout"))
        self.wg_save_timeout_btn.setProperty("variant", "tonal")
        self.wg_save_timeout_btn.setEnabled(False)
        timeout_row.addWidget(self.timeout_label)
        timeout_row.addWidget(self.captive_timeout_spin)
        timeout_row.addStretch()
        timeout_row.addWidget(self.wg_save_timeout_btn)
        net_card_layout.addLayout(timeout_row)

        wg_tab_layout.addWidget(net_card)

        trusted_card = self._make_card()
        trusted_layout = QVBoxLayout(trusted_card)
        trusted_layout.setContentsMargins(18, 14, 18, 14)
        trusted_layout.setSpacing(10)

        self.trusted_title_label = QLabel(tr("ssids_title"))
        self.trusted_title_label.setObjectName("sectionTitle")
        trusted_layout.addWidget(self.trusted_title_label)

        self.trusted_hint_label = QLabel(tr("ssids_desc"))
        self.trusted_hint_label.setObjectName("mutedLabel")
        self.trusted_hint_label.setWordWrap(True)
        self.trusted_ssids_view = QPlainTextEdit()
        self.trusted_ssids_view.setReadOnly(False)
        self.trusted_ssids_view.setPlaceholderText(tr("ph_ssids"))

        trusted_btn_row = QHBoxLayout()
        trusted_btn_row.setSpacing(8)
        self.wg_add_current_ssid_btn = QPushButton(tr("btn_add_current_ssid"))
        self.wg_add_current_ssid_btn.setProperty("variant", "tonal")
        self.wg_add_current_ssid_btn.setEnabled(False)
        self.wg_reload_ssids_btn = QPushButton(tr("btn_reload"))
        self.wg_reload_ssids_btn.setProperty("variant", "outlined")
        self.wg_save_ssids_btn = QPushButton(tr("btn_save_ssids"))
        self.wg_save_ssids_btn.setProperty("variant", "primary")
        self.wg_save_ssids_btn.setEnabled(False)
        trusted_btn_row.addWidget(self.wg_add_current_ssid_btn)
        trusted_btn_row.addStretch()
        trusted_btn_row.addWidget(self.wg_reload_ssids_btn)
        trusted_btn_row.addWidget(self.wg_save_ssids_btn)

        trusted_layout.addWidget(self.trusted_hint_label)
        trusted_layout.addWidget(self.trusted_ssids_view, stretch=1)
        trusted_layout.addLayout(trusted_btn_row)
        wg_tab_layout.addWidget(trusted_card, stretch=1)

        self.tabs.addTab(wg_tab, tr("tab_wg"))

    def _build_tray(self) -> None:
        self.tray_icon = QSystemTrayIcon(self._icons[VpnState.DISCONNECTED.value], self)
        self.tray_icon.setToolTip(tr("tray_tooltip", status=tr("state_disconnected"), suffix=""))

        self.tray_menu = QMenu(self)
        self.tray_status_action = QAction(
            tr("tray_status", status=tr("state_disconnected"), suffix=""), self
        )
        self.tray_status_action.setEnabled(False)
        self.tray_connect_action = QAction(tr("btn_connect"), self)
        self.tray_disconnect_action = QAction(tr("btn_disconnect"), self)
        self.tray_disconnect_action.setEnabled(False)
        self.tray_wg_action = QAction(tr("tray_wg_stop"), self)
        self.tray_wg_action.setEnabled(False)
        self.tray_open_action = QAction(tr("tray_open"), self)
        self.tray_quit_action = QAction(tr("tray_quit"), self)

        self.tray_menu.addAction(self.tray_status_action)
        self.tray_menu.addSeparator()
        self.tray_menu.addAction(self.tray_connect_action)
        self.tray_menu.addAction(self.tray_disconnect_action)
        self.tray_menu.addAction(self.tray_wg_action)
        self.tray_menu.addSeparator()
        self.tray_menu.addAction(self.tray_open_action)
        self.tray_menu.addAction(self.tray_quit_action)

        self.tray_icon.setContextMenu(self.tray_menu)
        self.tray_icon.show()

    def _connect_signals(self) -> None:
        self.lang_combo.currentIndexChanged.connect(self._on_language_changed)
        self.profile_list.currentItemChanged.connect(self._on_profile_selected)
        self.profile_list.itemClicked.connect(self._on_profile_clicked)
        self.new_btn.clicked.connect(self._on_new_profile)
        self.edit_btn.clicked.connect(self._on_edit_profile)
        self.detail_edit_btn.clicked.connect(self._on_edit_profile)
        self.dup_btn.clicked.connect(self._on_duplicate_profile)
        self.del_btn.clicked.connect(self._on_delete_profile)
        self.save_btn.clicked.connect(self._on_save_profile)
        self.cancel_btn.clicked.connect(self._on_cancel_edit)
        self.connect_btn.clicked.connect(self._on_connect_clicked)
        self.disconnect_btn.clicked.connect(self.vpn_manager.disconnect_vpn)
        self.wg_connect_btn.clicked.connect(self.vpn_manager.start_wireguard)
        self.wg_disconnect_btn.clicked.connect(self.vpn_manager.stop_wireguard)
        self.wg_add_current_ssid_btn.clicked.connect(self._on_add_current_ssid)
        self.wg_reload_ssids_btn.clicked.connect(self._on_reload_ssids)
        self.wg_save_ssids_btn.clicked.connect(self._on_save_ssids)
        self.captive_timeout_spin.valueChanged.connect(self._on_captive_timeout_changed)
        self.wg_save_timeout_btn.clicked.connect(self._on_save_captive_timeout)
        self.trusted_ssids_view.textChanged.connect(self._on_ssids_text_changed)
        self.show_pass_btn.toggled.connect(self._on_toggle_password)
        self.apply_cert_btn.clicked.connect(self._on_apply_detected_cert)
        self.view_apply_cert_btn.clicked.connect(self._on_apply_detected_cert)
        self.toggle_log_btn.toggled.connect(self._on_toggle_log)

        self.tray_icon.activated.connect(self._on_tray_activated)
        self.tray_connect_action.triggered.connect(self._on_connect_clicked)
        self.tray_disconnect_action.triggered.connect(self.vpn_manager.disconnect_vpn)
        self.tray_wg_action.triggered.connect(self._on_wg_toggle_clicked)
        self.tray_open_action.triggered.connect(self.show_and_raise)
        self.tray_quit_action.triggered.connect(self._on_quit_requested)

        self.vpn_manager.state_changed.connect(self._on_vpn_state_changed)
        self.vpn_manager.log_received.connect(self._append_log)
        self.vpn_manager.trusted_cert_detected.connect(self._on_trusted_cert_detected)
        self.vpn_manager.wg_status_changed.connect(self._on_wg_status_changed)
        self.vpn_manager.wg_network_changed.connect(self._on_wg_network_changed)
        self.vpn_manager.wg_network_info_changed.connect(self._on_wg_network_info_changed)
        self.vpn_manager.trusted_ssids_saved.connect(self._on_trusted_ssids_saved)
        self.vpn_manager.wg_captive_progress.connect(self._on_wg_captive_progress)
        self.vpn_manager.captive_timeout_saved.connect(self._on_captive_timeout_saved)

    def show_and_raise(self) -> None:
        """Show the window and bring it to the foreground."""
        self.showNormal()
        self.raise_()
        self.activateWindow()

    def closeEvent(self, event: QCloseEvent) -> None:
        """Minimize to system tray when the user closes the window."""
        if self._force_quit:
            event.accept()
            return
        event.ignore()
        self.hide()
        self.tray_icon.showMessage(
            tr("window_title"),
            tr("tray_minimized_msg"),
            QSystemTrayIcon.Information,
            2500,
        )

    def _on_tray_activated(self, reason: QSystemTrayIcon.ActivationReason) -> None:
        if reason in (QSystemTrayIcon.Trigger, QSystemTrayIcon.DoubleClick):
            if self.isVisible() and not self.isMinimized():
                self.hide()
            else:
                self.show_and_raise()

    def _on_quit_requested(self) -> None:
        if self.vpn_manager.state in (VpnState.CONNECTING, VpnState.CONNECTED):
            self.vpn_manager.disconnect_vpn()
        self._force_quit = True
        self.tray_icon.hide()
        QApplication.quit()

    def _set_view_mode(self, mode: str) -> None:
        """Switch right pane between 'empty', 'view' (read-only), and 'edit'."""
        if mode == "empty":
            self._is_editing = False
            self._is_creating_new = False
            self.right_stack.setCurrentIndex(0)
        elif mode == "view":
            self._is_editing = False
            self._is_creating_new = False
            self.right_stack.setCurrentIndex(1)
        elif mode == "edit":
            self._is_editing = True
            self.right_stack.setCurrentIndex(2)
        self._update_profile_action_buttons()

    def _update_profile_action_buttons(self) -> None:
        has_selection = self._current_profile_id is not None and not self._is_creating_new
        self.edit_btn.setEnabled(has_selection and not self._is_editing)
        self.detail_edit_btn.setEnabled(has_selection)
        self.dup_btn.setEnabled(has_selection)
        self.del_btn.setEnabled(has_selection)

        is_busy = self.vpn_manager.state in (VpnState.CONNECTING, VpnState.CONNECTED)
        self.connect_btn.setEnabled(has_selection and not is_busy)
        self.disconnect_btn.setEnabled(is_busy)

    def _reload_profile_list(self, select_id: Optional[str] = None) -> None:
        self.profile_list.blockSignals(True)
        self.profile_list.clear()
        target_id = select_id or self.config_manager.last_profile_id
        selected_row = -1

        for idx, profile in enumerate(self.config_manager.profiles):
            item = QListWidgetItem(f"{profile.name}\n{profile.host}:{profile.port}")
            item.setData(Qt.UserRole, profile.id)
            self.profile_list.addItem(item)
            if profile.id == target_id:
                selected_row = idx

        self.profile_list.blockSignals(False)
        if self.config_manager.profiles:
            if selected_row < 0:
                selected_row = 0
            self.profile_list.setCurrentRow(selected_row)
            profile_id = self.profile_list.item(selected_row).data(Qt.UserRole)
            profile = self.config_manager.get_by_id(profile_id)
            if profile:
                self._show_profile_summary(profile)
        else:
            self._clear_form()
            self._set_view_mode("empty")

    def _clear_form(self) -> None:
        self._current_profile_id = None
        self.name_edit.clear()
        self.host_edit.clear()
        self.port_spin.setValue(443)
        self.user_edit.clear()
        self.pass_edit.clear()
        self.realm_edit.clear()
        self.cert_edit.clear()
        self.insecure_ssl_chk.setChecked(False)
        self.pppd_accept_remote_chk.setChecked(False)
        self.set_routes_chk.setChecked(True)
        self.half_routes_chk.setChecked(False)
        self.set_dns_chk.setChecked(False)
        self.bypass_wg_chk.setChecked(True)
        self.custom_routes_edit.clear()

    def _load_profile_into_form(self, profile: VpnProfile) -> None:
        self._current_profile_id = profile.id
        self.name_edit.setText(profile.name)
        self.host_edit.setText(profile.host)
        self.port_spin.setValue(int(profile.port))
        self.user_edit.setText(profile.username)
        self.pass_edit.setText(profile.password)
        self.realm_edit.setText(profile.realm)
        self.cert_edit.setText(profile.trusted_cert)
        self.insecure_ssl_chk.setChecked(profile.insecure_ssl)
        self.pppd_accept_remote_chk.setChecked(profile.pppd_accept_remote)
        self.set_routes_chk.setChecked(profile.set_routes)
        self.half_routes_chk.setChecked(profile.half_internet_routes)
        self.set_dns_chk.setChecked(profile.set_dns)
        self.bypass_wg_chk.setChecked(profile.bypass_wg_for_gateway)
        self.custom_routes_edit.setText(profile.custom_routes)

    def _show_profile_summary(self, profile: VpnProfile) -> None:
        """Populate the read-only detail view and switch out of edit mode."""
        self._current_profile_id = profile.id
        self.view_name_label.setText(profile.name)
        self.view_host_label.setText(f"{profile.host}:{profile.port}")
        self.view_user_label.setText(profile.username or tr("not_informed"))
        self.view_realm_label.setText(profile.realm or tr("default_unset"))
        self.view_cert_label.setText(
            f"{profile.trusted_cert[:24]}..." if len(profile.trusted_cert) > 24 else (profile.trusted_cert or tr("not_configured"))
        )

        ssl_flags = []
        if profile.insecure_ssl:
            ssl_flags.append(tr("opt_insecure_ssl"))
        if profile.pppd_accept_remote:
            ssl_flags.append(tr("opt_pppd_accept_remote"))
        self.view_flags_label.setText(", ".join(ssl_flags) if ssl_flags else tr("opt_default"))

        wg_opts = []
        if profile.set_routes:
            wg_opts.append(tr("opt_server_routes"))
        if profile.half_internet_routes:
            wg_opts.append(tr("opt_half_internet"))
        if profile.set_dns:
            wg_opts.append(tr("opt_set_dns"))
        if profile.bypass_wg_for_gateway:
            wg_opts.append(tr("opt_bypass_gw"))
        self.view_wg_label.setText(" • ".join(wg_opts) if wg_opts else tr("opt_none_active"))
        self.view_routes_label.setText(profile.custom_routes or tr("opt_none_active"))

        self._set_view_mode("view")

    def _read_profile_from_form(self) -> VpnProfile:
        kwargs = dict(
            name=self.name_edit.text().strip() or tr("new_connection"),
            host=self.host_edit.text().strip(),
            port=self.port_spin.value(),
            username=self.user_edit.text().strip(),
            password=self.pass_edit.text(),
            realm=self.realm_edit.text().strip(),
            trusted_cert=self.cert_edit.text().strip(),
            insecure_ssl=self.insecure_ssl_chk.isChecked(),
            pppd_accept_remote=self.pppd_accept_remote_chk.isChecked(),
            set_routes=self.set_routes_chk.isChecked(),
            half_internet_routes=self.half_routes_chk.isChecked(),
            set_dns=self.set_dns_chk.isChecked(),
            bypass_wg_for_gateway=self.bypass_wg_chk.isChecked(),
            custom_routes=self.custom_routes_edit.text().strip(),
        )
        if self._current_profile_id:
            kwargs["id"] = self._current_profile_id
        return VpnProfile(**kwargs)

    def _on_profile_selected(
        self, current: Optional[QListWidgetItem], _previous: Optional[QListWidgetItem]
    ) -> None:
        if current is None:
            return
        profile_id = current.data(Qt.UserRole)
        profile = self.config_manager.get_by_id(profile_id)
        if profile:
            self._show_profile_summary(profile)
            self.config_manager.last_profile_id = profile.id
            self.config_manager.save()

    def _on_profile_clicked(self, item: QListWidgetItem) -> None:
        """Ensure clicking a VPN in the list exits edit mode and displays its summary."""
        profile_id = item.data(Qt.UserRole)
        profile = self.config_manager.get_by_id(profile_id)
        if profile and (self._is_editing or self._is_creating_new):
            self._show_profile_summary(profile)

    def _on_edit_profile(self) -> None:
        if not self._current_profile_id:
            return
        profile = self.config_manager.get_by_id(self._current_profile_id)
        if not profile:
            return
        self._is_creating_new = False
        self._load_profile_into_form(profile)
        self._set_view_mode("edit")
        self.name_edit.setFocus()

    def _on_cancel_edit(self) -> None:
        if self._current_profile_id:
            profile = self.config_manager.get_by_id(self._current_profile_id)
            if profile:
                self._show_profile_summary(profile)
                return
        if self.config_manager.profiles:
            self._reload_profile_list()
        else:
            self._clear_form()
            self._set_view_mode("empty")

    def _on_new_profile(self) -> None:
        self.profile_list.blockSignals(True)
        self.profile_list.clearSelection()
        self.profile_list.blockSignals(False)
        self._is_creating_new = True
        self._clear_form()
        self._set_view_mode("edit")
        self.name_edit.setFocus()

    def _on_duplicate_profile(self) -> None:
        if not self._current_profile_id:
            return
        profile = self.config_manager.get_by_id(self._current_profile_id)
        if not profile:
            return
        dup = VpnProfile(
            name=f"{profile.name} {tr('copy_suffix')}",
            host=profile.host,
            port=profile.port,
            username=profile.username,
            password=profile.password,
            realm=profile.realm,
            trusted_cert=profile.trusted_cert,
            insecure_ssl=profile.insecure_ssl,
            pppd_accept_remote=profile.pppd_accept_remote,
            set_routes=profile.set_routes,
            half_internet_routes=profile.half_internet_routes,
            set_dns=profile.set_dns,
            custom_routes=profile.custom_routes,
            bypass_wg_for_gateway=profile.bypass_wg_for_gateway,
        )
        self.config_manager.upsert(dup)
        self.config_manager.last_profile_id = dup.id
        self.config_manager.save()
        self._reload_profile_list(select_id=dup.id)

    def _on_delete_profile(self) -> None:
        if not self._current_profile_id:
            return
        profile = self.config_manager.get_by_id(self._current_profile_id)
        profile_name = profile.name if profile else ""
        reply = QMessageBox.question(
            self,
            tr("dlg_delete_title"),
            tr("dlg_delete_msg", name=profile_name),
            QMessageBox.Yes | QMessageBox.No,
        )
        if reply == QMessageBox.Yes:
            self.config_manager.delete(self._current_profile_id)
            self._current_profile_id = None
            self._reload_profile_list()

    def _on_save_profile(self) -> Optional[VpnProfile]:
        host = self.host_edit.text().strip()
        if not host:
            QMessageBox.warning(self, tr("dlg_incomplete_title"), tr("dlg_incomplete_host"))
            self.host_edit.setFocus()
            return None
        profile = self._read_profile_from_form()
        self.config_manager.upsert(profile)
        self.config_manager.last_profile_id = profile.id
        self.config_manager.save()
        self._current_profile_id = profile.id
        self._is_creating_new = False
        self._reload_profile_list(select_id=profile.id)
        self._append_log(tr("log_profile_saved", name=profile.name))
        return profile

    def _on_connect_clicked(self) -> None:
        if self._is_editing:
            profile = self._on_save_profile()
        elif self._current_profile_id:
            profile = self.config_manager.get_by_id(self._current_profile_id)
        else:
            profile = None

        if profile is None:
            QMessageBox.information(
                self,
                tr("dlg_select_vpn_title"),
                tr("dlg_select_vpn_msg"),
            )
            return

        self.apply_cert_btn.setVisible(False)
        self.cert_banner.setVisible(False)
        self.vpn_manager.connect_profile(profile)

    def _on_toggle_password(self, checked: bool) -> None:
        self.pass_edit.setEchoMode(QLineEdit.Normal if checked else QLineEdit.Password)
        self.show_pass_btn.setText(tr("btn_hide") if checked else tr("btn_show"))

    def _on_trusted_cert_detected(self, digest: str) -> None:
        self._last_detected_cert = digest
        self.apply_cert_btn.setVisible(True)
        self.cert_banner_label.setText(tr("cert_detected_short", cert=digest[:16]))
        self.cert_banner.setVisible(True)
        self._append_log(tr("log_cert_detected", cert=digest[:16]))

    def _on_apply_detected_cert(self) -> None:
        if not self._last_detected_cert:
            return
        if self._is_editing:
            self.cert_edit.setText(self._last_detected_cert)
            self.apply_cert_btn.setVisible(False)
            self.cert_banner.setVisible(False)
            self._on_save_profile()
            return
        if self._current_profile_id:
            profile = self.config_manager.get_by_id(self._current_profile_id)
            if profile:
                profile.trusted_cert = self._last_detected_cert
                self.config_manager.upsert(profile)
                self.config_manager.save()
                self.apply_cert_btn.setVisible(False)
                self.cert_banner.setVisible(False)
                self._show_profile_summary(profile)
                self._append_log(tr("log_cert_saved", name=profile.name))

    def _on_wg_toggle_clicked(self) -> None:
        if not self._wg_active:
            self.vpn_manager.start_wireguard()
        elif self.vpn_manager.is_manual_stop_allowed():
            self.vpn_manager.stop_wireguard()

    def _on_wg_network_changed(self, ssid: str, is_trusted: bool) -> None:
        self._current_ssid = ssid
        self._ssid_trusted = is_trusted
        self._update_wg_controls()

    def _on_wg_network_info_changed(self, info: dict) -> None:
        ssid = info.get("ssid", "")
        is_trusted = info.get("is_trusted") == "1"
        is_same_vpn = info.get("is_same_vpn_network") == "1"

        self.wg_ssid_label.setText(ssid if ssid else tr("no_wifi"))
        if is_same_vpn:
            badge_text = (
                tr("trusted_net_badge", ssid=ssid) if ssid else tr("corp_net_badge")
            )
            if ssid:
                badge_text = f"{tr('corp_net_badge')} ({ssid})"
            self.wg_trust_badge.setText(badge_text)
            self.wg_trust_badge.setStyleSheet(_badge_style("#D3E3FD", "#041E49"))
            self.wg_trust_label.setText(tr("corp_net_trust"))
        elif is_trusted:
            self.wg_trust_badge.setText(tr("trusted_net_badge", ssid=ssid))
            self.wg_trust_badge.setStyleSheet(_badge_style("#C4EED0", "#146C2E"))
            self.wg_trust_label.setText(
                tr("trusted_net_trust_open")
                if self.vpn_manager.is_manual_stop_allowed()
                else tr("trusted_net_trust_locked")
            )
        else:
            badge_text = (
                tr("untrusted_net_badge", ssid=ssid) if ssid else tr("untrusted_net_no_wifi")
            )
            self.wg_trust_badge.setText(badge_text)
            self.wg_trust_badge.setStyleSheet(_badge_style("#F9DEDC", "#B3261E"))
            self.wg_trust_label.setText(tr("untrusted_net_trust"))

        self.wg_iface_label.setText(info.get("phys_iface", "-"))
        self.wg_local_ip_label.setText(info.get("local_ip", "-"))
        self.wg_gateway_label.setText(info.get("gateway", "-"))
        self.wg_ip_label.setText(info.get("wg_ip", "-"))
        self.wg_dns_label.setText(info.get("dns", "-"))

        if not self._ssids_dirty:
            raw = self.vpn_manager.read_trusted_ssids_raw()
            if raw != self._last_loaded_ssids_raw:
                self._last_loaded_ssids_raw = raw
                self.trusted_ssids_view.blockSignals(True)
                self.trusted_ssids_view.setPlainText(raw)
                self.trusted_ssids_view.blockSignals(False)
                self.wg_save_ssids_btn.setEnabled(False)

        self._update_ssid_editor_buttons()

    def _on_ssids_text_changed(self) -> None:
        self._ssids_dirty = self.trusted_ssids_view.toPlainText() != self._last_loaded_ssids_raw
        self.wg_save_ssids_btn.setEnabled(self._ssids_dirty)
        self._update_ssid_editor_buttons()

    def _update_ssid_editor_buttons(self) -> None:
        if not self._current_ssid:
            self.wg_add_current_ssid_btn.setEnabled(False)
            return
        lines = {
            line.strip()
            for line in self.trusted_ssids_view.toPlainText().splitlines()
            if line.strip() and not line.strip().startswith("#")
        }
        self.wg_add_current_ssid_btn.setEnabled(self._current_ssid not in lines)

    def _on_add_current_ssid(self) -> None:
        if not self._current_ssid:
            return
        current = self.trusted_ssids_view.toPlainText()
        if current and not current.endswith("\n"):
            current += "\n"
        self.trusted_ssids_view.setPlainText(current + self._current_ssid + "\n")

    def _on_reload_ssids(self) -> None:
        raw = self.vpn_manager.read_trusted_ssids_raw()
        self._last_loaded_ssids_raw = raw
        self._ssids_dirty = False
        self.trusted_ssids_view.blockSignals(True)
        self.trusted_ssids_view.setPlainText(raw)
        self.trusted_ssids_view.blockSignals(False)
        self.wg_save_ssids_btn.setEnabled(False)
        self._update_ssid_editor_buttons()

    def _on_save_ssids(self) -> None:
        self.wg_save_ssids_btn.setEnabled(False)
        self.vpn_manager.save_trusted_ssids(self.trusted_ssids_view.toPlainText())

    def _on_trusted_ssids_saved(self, ok: bool, message: str) -> None:
        if ok:
            self._on_reload_ssids()
            QMessageBox.information(self, tr("dlg_ssids_title"), message)
        else:
            self._ssids_dirty = self.trusted_ssids_view.toPlainText() != self._last_loaded_ssids_raw
            self.wg_save_ssids_btn.setEnabled(self._ssids_dirty)
            QMessageBox.warning(self, tr("dlg_ssids_title"), message)

    def _update_wg_controls(self) -> None:
        can_connect = not self._wg_active
        allow_stop = self.vpn_manager.is_manual_stop_allowed()
        can_disconnect = self._wg_active and allow_stop

        self.wg_connect_btn.setEnabled(can_connect)
        self.wg_disconnect_btn.setEnabled(can_disconnect)
        if allow_stop:
            self.wg_disconnect_btn.setToolTip(
                tr("tip_wg_disconnect") if can_disconnect else tr("tip_wg_already_disconnected")
            )
        else:
            self.wg_disconnect_btn.setToolTip(tr("tip_wg_disconnect_locked"))

        if can_connect:
            self.wg_connect_btn.setToolTip(tr("tip_wg_connect"))
        else:
            self.wg_connect_btn.setToolTip(tr("tip_wg_already_connected"))

        if not self._wg_active:
            self.tray_wg_action.setText(tr("tray_wg_start"))
            self.tray_wg_action.setEnabled(True)
        elif allow_stop:
            self.tray_wg_action.setText(tr("tray_wg_stop"))
            self.tray_wg_action.setEnabled(True)
        else:
            self.tray_wg_action.setText(tr("tray_wg_stop_locked"))
            self.tray_wg_action.setEnabled(False)

    def _on_wg_status_changed(self, active: bool, interfaces: str) -> None:
        self._wg_active = active
        self._wg_interfaces = interfaces
        if active:
            self.wg_badge.setText(tr("wg_active", interfaces=interfaces))
            self.wg_badge.setStyleSheet(_badge_style("#C4EED0", "#146C2E"))
        else:
            self.wg_badge.setText(tr("wg_inactive"))
            self.wg_badge.setStyleSheet(_badge_style("#E1E3E1", "#444746"))
        self._update_wg_controls()

    def _on_vpn_state_changed(self, state_str: str) -> None:
        self._current_vpn_state = state_str
        labels = {
            VpnState.DISCONNECTED.value: (tr("state_disconnected"), "#E1E3E1", "#444746"),
            VpnState.CONNECTING.value: (tr("state_connecting"), "#FFDEA6", "#7D5700"),
            VpnState.CONNECTED.value: (tr("state_connected"), "#C4EED0", "#146C2E"),
            VpnState.ERROR.value: (tr("state_error"), "#F9DEDC", "#B3261E"),
        }
        text, bg, fg = labels.get(state_str, (tr("state_unknown"), "#E1E3E1", "#444746"))
        profile_suffix = (
            f" ({self.vpn_manager.active_profile_name})"
            if self.vpn_manager.active_profile_name and state_str != VpnState.DISCONNECTED.value
            else ""
        )

        self.vpn_badge.setText(tr("forti_status", status=text, suffix=profile_suffix))
        self.vpn_badge.setStyleSheet(_badge_style(bg, fg))

        self.tray_status_action.setText(tr("tray_status", status=text, suffix=profile_suffix))
        self._refresh_tray_icon()

        is_busy = state_str in (VpnState.CONNECTING.value, VpnState.CONNECTED.value)
        self.tray_connect_action.setEnabled(not is_busy)
        self.tray_disconnect_action.setEnabled(is_busy)
        self._update_profile_action_buttons()

    def _on_wg_captive_progress(self, active: bool, elapsed: int, timeout: int) -> None:
        if (
            active == self._captive_active
            and elapsed == self._captive_elapsed
            and timeout == self._captive_timeout
        ):
            return
        self._captive_active = active
        self._captive_elapsed = elapsed
        self._captive_timeout = timeout
        self._refresh_tray_icon()

    def _refresh_tray_icon(self) -> None:
        state_colors = {
            VpnState.DISCONNECTED.value: "#6c757d",
            VpnState.CONNECTING.value: "#f0ad4e",
            VpnState.CONNECTED.value: "#28a745",
            VpnState.ERROR.value: "#dc3545",
        }
        state_labels = {
            VpnState.DISCONNECTED.value: tr("state_disconnected"),
            VpnState.CONNECTING.value: tr("state_connecting"),
            VpnState.CONNECTED.value: tr("state_connected"),
            VpnState.ERROR.value: tr("state_error"),
        }
        text = state_labels.get(self._current_vpn_state, tr("state_unknown"))
        profile_suffix = (
            f" ({self.vpn_manager.active_profile_name})"
            if self.vpn_manager.active_profile_name
            and self._current_vpn_state != VpnState.DISCONNECTED.value
            else ""
        )

        if self._captive_active and self._captive_timeout > 0:
            progress = min(1.0, max(0.0, self._captive_elapsed / self._captive_timeout))
            color = state_colors.get(self._current_vpn_state, "#6c757d")
            icon = create_status_icon(color, ring_progress=progress)
            tooltip = tr(
                "tray_tooltip_captive",
                status=text,
                suffix=profile_suffix,
                elapsed=self._captive_elapsed,
                timeout=self._captive_timeout,
            )
        else:
            icon = self._icons.get(
                self._current_vpn_state, self._icons[VpnState.DISCONNECTED.value]
            )
            tooltip = tr("tray_tooltip", status=text, suffix=profile_suffix)

        self.tray_icon.setIcon(icon)
        self.setWindowIcon(icon)
        self.tray_icon.setToolTip(tooltip)

    def _on_captive_timeout_changed(self, value: int) -> None:
        self.wg_save_timeout_btn.setEnabled(value != self._loaded_captive_minutes)

    def _on_save_captive_timeout(self) -> None:
        self.wg_save_timeout_btn.setEnabled(False)
        self.vpn_manager.save_captive_timeout_seconds(self.captive_timeout_spin.value() * 60)

    def _on_captive_timeout_saved(self, ok: bool, message: str) -> None:
        if ok:
            self._loaded_captive_minutes = self.captive_timeout_spin.value()
            self.wg_save_timeout_btn.setEnabled(False)
            QMessageBox.information(self, tr("dlg_timeout_title"), message)
        else:
            self.wg_save_timeout_btn.setEnabled(
                self.captive_timeout_spin.value() != self._loaded_captive_minutes
            )
            QMessageBox.warning(self, tr("dlg_timeout_title"), message)

    def _on_toggle_log(self, expanded: bool) -> None:
        self.log_view.setVisible(expanded)
        self.toggle_log_btn.setText(tr("btn_collapse") if expanded else tr("btn_expand"))
        self.right_layout.setStretch(0, 3 if expanded else 1)
        self.right_layout.setStretch(1, 2 if expanded else 0)

    def _on_language_changed(self) -> None:
        lang = self.lang_combo.currentData()
        if lang:
            set_language(lang, persist=True)
            self._retranslate_ui()

    def _retranslate_ui(self) -> None:
        self.setWindowTitle(tr("window_title"))
        self.app_title_label.setText(tr("app_title"))
        self.lang_label.setText(tr("lang_label"))
        self.tabs.setTabText(0, tr("tab_forti"))
        self.tabs.setTabText(1, tr("tab_wg"))

        self.list_header_label.setText(tr("saved_connections"))
        self.new_btn.setText(tr("btn_new"))
        self.edit_btn.setText(tr("btn_edit"))
        self.dup_btn.setText(tr("btn_duplicate"))
        self.del_btn.setText(tr("btn_delete"))
        self.empty_title_label.setText(tr("empty_title"))
        self.empty_subtitle_label.setText(tr("empty_hint"))

        self.connect_btn.setText(tr("btn_connect"))
        self.disconnect_btn.setText(tr("btn_disconnect"))
        self.detail_edit_btn.setText(tr("btn_edit"))
        self.view_apply_cert_btn.setText(tr("btn_trust_cert"))
        self.view_user_key.setText(tr("lbl_user"))
        self.view_cert_key.setText(tr("form_trusted_cert"))
        self.view_flags_key.setText(tr("lbl_ssl_ppp"))
        self.view_wg_key.setText(tr("lbl_split_wg"))
        self.view_routes_key.setText(tr("lbl_extra_routes"))

        self.conn_title_label.setText(tr("form_title"))
        self.form_name_label.setText(tr("form_name"))
        self.form_host_label.setText(tr("form_host"))
        self.form_port_label.setText(tr("form_port"))
        self.form_user_label.setText(tr("form_username"))
        self.form_pass_label.setText(tr("form_password"))
        self.form_realm_label.setText(tr("form_realm"))
        self.form_cert_label.setText(tr("form_trusted_cert"))
        self.name_edit.setPlaceholderText(tr("ph_name"))
        self.host_edit.setPlaceholderText(tr("ph_host"))
        self.user_edit.setPlaceholderText(tr("ph_username"))
        self.pass_edit.setPlaceholderText(tr("ph_password"))
        self.realm_edit.setPlaceholderText(tr("ph_realm"))
        self.cert_edit.setPlaceholderText(tr("ph_trusted_cert"))
        self.show_pass_btn.setText(
            tr("btn_hide") if self.show_pass_btn.isChecked() else tr("btn_show")
        )
        self.apply_cert_btn.setText(tr("btn_use_detected"))
        self.insecure_ssl_chk.setText(tr("chk_insecure_ssl"))
        self.pppd_accept_remote_chk.setText(tr("chk_pppd_remote"))

        self.wg_split_title_label.setText(tr("split_section_title"))
        self.set_routes_chk.setText(tr("chk_set_routes"))
        self.half_routes_chk.setText(tr("chk_half_internet"))
        self.set_dns_chk.setText(tr("chk_set_dns"))
        self.bypass_wg_chk.setText(tr("chk_bypass_wg"))
        self.custom_routes_label.setText(tr("form_extra_routes"))
        self.custom_routes_edit.setPlaceholderText(tr("ph_extra_routes"))
        self.cancel_btn.setText(tr("btn_cancel"))
        self.save_btn.setText(tr("btn_save_profile"))

        self.log_title_label.setText(tr("log_title"))
        self.toggle_log_btn.setText(
            tr("btn_collapse") if self.toggle_log_btn.isChecked() else tr("btn_expand")
        )

        self.wg_connect_btn.setText(tr("btn_connect"))
        self.wg_disconnect_btn.setText(tr("btn_disconnect"))
        self.net_title_label.setText(tr("net_params_title"))
        self.wg_ssid_key.setText(tr("lbl_current_ssid"))
        self.wg_trust_key.setText(tr("lbl_network_trust"))
        self.wg_iface_key.setText(tr("lbl_phys_iface"))
        self.wg_local_ip_key.setText(tr("lbl_local_ip"))
        self.wg_gateway_key.setText(tr("lbl_default_gw"))
        self.wg_ip_key.setText(tr("lbl_wg_ip"))
        self.wg_dns_key.setText(tr("lbl_active_dns"))
        self.timeout_label.setText(tr("lbl_captive_timeout"))
        self.wg_save_timeout_btn.setText(tr("btn_save_timeout"))

        self.trusted_title_label.setText(tr("ssids_title"))
        self.trusted_hint_label.setText(tr("ssids_desc"))
        self.trusted_ssids_view.setPlaceholderText(tr("ph_ssids"))
        self.wg_add_current_ssid_btn.setText(tr("btn_add_current_ssid"))
        self.wg_reload_ssids_btn.setText(tr("btn_reload"))
        self.wg_save_ssids_btn.setText(tr("btn_save_ssids"))

        self.tray_connect_action.setText(tr("btn_connect"))
        self.tray_disconnect_action.setText(tr("btn_disconnect"))
        self.tray_open_action.setText(tr("tray_open"))
        self.tray_quit_action.setText(tr("tray_quit"))

        self._on_vpn_state_changed(self._current_vpn_state)
        self._on_wg_status_changed(self._wg_active, getattr(self, "_wg_interfaces", ""))
        self.vpn_manager.check_wireguard_status()
        if self._current_profile_id and not self._is_editing:
            profile = self.config_manager.get_by_id(self._current_profile_id)
            if profile:
                self._show_profile_summary(profile)

    def _append_log(self, text: str) -> None:
        self.log_view.appendPlainText(text)
