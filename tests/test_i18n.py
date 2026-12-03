"""Unit tests for i18n language detection and translation parity."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from i18n import TRANSLATIONS, detect_language, normalize_language, set_language, tr


class TestI18n(unittest.TestCase):
    def test_normalize_language(self) -> None:
        self.assertEqual(normalize_language("pt_BR.UTF-8"), "pt_BR")
        self.assertEqual(normalize_language("pt-PT"), "pt_BR")
        self.assertEqual(normalize_language("en_US.UTF-8"), "en")
        self.assertEqual(normalize_language("C"), "en")
        self.assertEqual(normalize_language(None), "en")

    def test_detect_language_precedence(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            pref = Path(tmpdir) / "ui_lang"
            pref.write_text("pt_BR\n", encoding="utf-8")

            # Env override wins over saved preference
            self.assertEqual(
                detect_language({"OPENFORTIVPN_TRAY_LANG": "en", "LANG": "pt_BR.UTF-8"}, pref),
                "en",
            )
            # Saved preference wins over LANG
            self.assertEqual(
                detect_language({"LANG": "en_US.UTF-8"}, pref),
                "pt_BR",
            )
            # Falls back to LANG when no pref exists
            missing = Path(tmpdir) / "missing"
            self.assertEqual(detect_language({"LANG": "pt_BR.UTF-8"}, missing), "pt_BR")
            self.assertEqual(detect_language({}, missing), "en")

    def test_translation_keys_parity(self) -> None:
        en_keys = set(TRANSLATIONS["en"].keys())
        pt_keys = set(TRANSLATIONS["pt_BR"].keys())
        self.assertEqual(en_keys, pt_keys)

    def test_tr_formatting_and_switch(self) -> None:
        prev = set_language("en")
        try:
            self.assertEqual(tr("btn_connect"), "Connect")
            self.assertEqual(tr("wg_active", interfaces="wg0"), "WireGuard: Active (wg0)")
            set_language("pt_BR")
            self.assertEqual(tr("btn_connect"), "Conectar")
            self.assertEqual(tr("wg_active", interfaces="wg0"), "WireGuard: Ativo (wg0)")
        finally:
            set_language(prev)


if __name__ == "__main__":
    unittest.main()
