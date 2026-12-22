"""tools/codegen/i18n.py 的測試：strings.json 寫什麼，App 讀到的就是什麼。

aapt 讀 strings.xml 的規則（照 aapt2 的 StringBuilder，並用 aapt2 dump 對過實際 APK）：
沒加引號時頭尾空白會被裁掉、連續空白縮成一格（全形空白 U+3000 也算），雙引號裡面原樣保留；
反斜線跳脫在引號內外都有效；沒跳脫的單引號在引號外會報錯。
用法：python -I tools/codegen/test_i18n.py
"""

import importlib.util
import json
import sys
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

sys.dont_write_bytecode = True
_spec = importlib.util.spec_from_file_location("i18n", Path(__file__).resolve().with_name("i18n.py"))
i18n = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(i18n)


def aapt_decode(raw: str) -> str:
    raw = raw.strip()
    out = []
    quoted = False
    last_space = False
    i = 0
    while i < len(raw):
        c = raw[i]
        if c == "\\":
            n = raw[i + 1]
            if n == "u":
                out.append(chr(int(raw[i + 2:i + 6], 16)))
                i += 6
            else:
                out.append({"n": "\n", "t": "\t"}.get(n, n))
                i += 2
            last_space = False
            continue
        if c == '"':
            quoted = not quoted
        elif c.isspace() and not quoted:
            if not last_space:
                out.append(" ")
            last_space = True
            i += 1
            continue
        elif c == "'" and not quoted:
            raise ValueError(f"沒跳脫的單引號：{raw}")
        else:
            out.append(c)
        last_space = False
        i += 1
    if quoted:
        raise ValueError(f"引號沒有成對：{raw}")
    return "".join(out)


def compiled(strings: dict, lang: str) -> dict:
    root = ET.fromstring(i18n.xml(strings, lang, None).encode("utf-8"))
    return {e.get("name"): aapt_decode(e.text or "") for e in root.iter("string")}


SAMPLES = {
    "leading_trailing": "   Loading song %1$d%%   ",
    "consecutive": "Best  %1$s   %2$s",
    "apostrophe": "Don't stop, it's 'fine'",
    "newline": "Line one\nLine two\n\nLine four",
    "space_around_newline": "a \n b",
    "double_quote": 'Say "hi"',
    "tab": "a\tb",
    "backslash": "C:\\path\\n",
    "at_start": "@not_a_reference",
    "question_start": "?not_an_attr",
    "xml_chars": "a < b & c > d",
    "ideographic_space": "最佳\u3000%1$s\u3000還沒玩過\u3000",
    "only_spaces": "   ",
}


class EscapeTest(unittest.TestCase):
    def test_model_matches_aapt_without_quotes(self):
        self.assertEqual(aapt_decode("   Loading  song   "), "Loading song")
        self.assertEqual(aapt_decode("最佳\u3000還沒玩過"), "最佳 還沒玩過")

    def test_samples_survive(self):
        strings = {k: {"en": v, "zh-Hant": v} for k, v in SAMPLES.items()}
        for lang in i18n.LANGS:
            got = compiled(strings, lang)
            for key, text in SAMPLES.items():
                with self.subTest(key=key, lang=lang):
                    self.assertEqual(got[key], text)

    def test_strings_json_survives(self):
        strings = json.loads(i18n.SOURCE.read_text(encoding="utf-8"))["strings"]
        for lang in i18n.LANGS:
            got = compiled(strings, lang)
            for key, values in strings.items():
                with self.subTest(key=key, lang=lang):
                    self.assertEqual(got[key], values[lang])


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    unittest.main()
