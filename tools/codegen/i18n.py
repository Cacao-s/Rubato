"""shared/i18n/strings.json → Android strings.xml（D-27）。

英文放 values/（預設）、繁中放 values-b+zh+Hant/；簡體中文手機也顯示繁中（D-69），
所以 values-b+zh+Hans/ 的內容照繁中複製。
用法：python tools/codegen/i18n.py          產生檔案
      python tools/codegen/i18n.py --check  檢查翻譯齊全、產生的檔案和 JSON 一致（CI 用）
"""

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "shared" / "i18n" / "strings.json"
RES = ROOT / "android" / "app" / "src" / "main" / "res"
LANGS = ["en", "zh-Hant"]
OUTPUTS = {
    "values/strings.xml": ("en", None),
    "values-b+zh+Hant/strings.xml": ("zh-Hant", None),
    "values-b+zh+Hans/strings.xml": ("zh-Hant", "簡體中文手機也顯示繁體中文（D-69），內容和 values-b+zh+Hant 相同"),
}
KEY = re.compile(r"^[a-z][a-z0-9_]*$")
PLACEHOLDER = re.compile(r"%\d+\$[sd]")


def escape(text: str) -> str:
    # aapt 會裁掉沒加引號的字串頭尾空白、把連續空白縮成一格（AGP 編譯時全形空白也算）；整串包在雙引號裡，空白就照 JSON 原樣保留
    text = text.replace("\\", "\\\\").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    text = text.replace("'", "\\'").replace('"', '\\"').replace("\n", "\\n").replace("\t", "\\t")
    if text.startswith("@") or text.startswith("?"):
        text = "\\" + text
    return f'"{text}"'


def validate(strings: dict) -> None:
    for key, values in strings.items():
        if not KEY.match(key):
            raise ValueError(f"key 只能用小寫英數與底線：{key}")
        missing = [lang for lang in LANGS if not values.get(lang)]
        if missing:
            raise ValueError(f"{key} 缺少翻譯：{missing}")
        placeholders = {lang: sorted(PLACEHOLDER.findall(values[lang])) for lang in LANGS}
        if len({tuple(p) for p in placeholders.values()}) > 1:
            raise ValueError(f"{key} 各語言的 %1$s 這類參數不一致：{placeholders}")


def xml(strings: dict, lang: str, note: str | None) -> str:
    lines = ['<?xml version="1.0" encoding="utf-8"?>']
    lines.append("<!-- 自動產生，請勿手改。來源：shared/i18n/strings.json；產生：python tools/codegen/i18n.py -->")
    if note:
        lines.append(f"<!-- {note} -->")
    lines.append("<resources>")
    for key in sorted(strings):
        lines.append(f'    <string name="{key}">{escape(strings[key][lang])}</string>')
    lines.append("</resources>")
    return "\n".join(lines) + "\n"


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    try:
        strings = json.loads(SOURCE.read_text(encoding="utf-8"))["strings"]
        validate(strings)
    except ValueError as e:
        print(f"i18n：{e}")
        return 1
    outputs = {RES / rel: xml(strings, lang, note) for rel, (lang, note) in OUTPUTS.items()}
    if "--check" in sys.argv:
        stale = [p for p, text in outputs.items() if not p.exists() or p.read_text(encoding="utf-8") != text]
        if stale:
            for p in stale:
                print(f"{p.relative_to(ROOT)} 不是最新，請執行 python tools/codegen/i18n.py")
            return 1
        print(f"i18n：翻譯齊全，產生的檔案和 JSON 一致（{len(strings)} 個字串）")
        return 0
    for path, text in outputs.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8", newline="\n")
        print(f"已產生 {path.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
