#!/usr/bin/env bash
# CI 與本機共用：跑單元測試（:core、:app）、編譯 debug APK、檢查合併後的 manifest 沒有網路權限（D-07、D-09）。
# 用法：bash tools/ci/android.sh（在 repo 根目錄執行）
set -euo pipefail

cd "$(dirname "$0")/../.."

echo "== 多語系：翻譯齊全、產生的檔案和 shared/i18n/strings.json 一致（D-27） =="
(python3 tools/codegen/i18n.py --check 2>/dev/null) || python tools/codegen/i18n.py --check

echo "== 單元測試與編譯 =="
cd android
./gradlew --no-daemon --console=plain :core:test :app:testDebugUnitTest :app:assembleDebug

echo "== 合併後的 manifest 不能有 INTERNET =="
manifest=$(find app/build/intermediates -path '*merged_manifest*' -path '*debug*' -name AndroidManifest.xml | head -n 1)
if [ -z "$manifest" ]; then
  echo "找不到合併後的 manifest" >&2
  exit 1
fi
if grep -q 'android.permission.INTERNET' "$manifest"; then
  echo "合併後的 manifest 有 INTERNET 權限：$manifest" >&2
  exit 1
fi
echo "OK：$manifest"
