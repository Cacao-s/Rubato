#!/usr/bin/env bash
# CI 與本機共用：跑單元測試（:core、:app）、編譯 debug 與 release（R8）APK、檢查合併後的 manifest 沒有網路權限（D-07、D-09）。
# 用法：bash tools/ci/android.sh（在 repo 根目錄執行）
set -euo pipefail

cd "$(dirname "$0")/../.."

py=python3
"$py" -c "" 2>/dev/null || py=python

echo "== 多語系：翻譯齊全、產生的檔案和 shared/i18n/strings.json 一致（D-27） =="
"$py" -I tools/codegen/i18n.py --check

echo "== 多語系產生器：頭尾空白、連續空白、引號、換行照 JSON 原樣保留 =="
"$py" -I tools/codegen/test_i18n.py

echo "== 單元測試與編譯 =="
cd android
./gradlew --no-daemon --console=plain :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease

for variant in debug release; do
  echo "== 合併後的 manifest（${variant}）不能有 INTERNET =="
  manifest=$(find app/build/intermediates -path '*merged_manifest*' -path "*/$variant/*" -name AndroidManifest.xml | head -n 1)
  if [ -z "$manifest" ]; then
    echo "找不到合併後的 manifest（${variant}）" >&2
    exit 1
  fi
  if grep -q 'android.permission.INTERNET' "$manifest"; then
    echo "合併後的 manifest 有 INTERNET 權限：$manifest" >&2
    exit 1
  fi
  echo "OK：$manifest"
done
