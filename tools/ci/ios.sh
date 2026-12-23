#!/usr/bin/env bash
# CI and local: string tables in sync, unit tests of every Swift package, simulator build of the app.
# Usage: bash tools/ci/ios.sh [test]   (macOS with Xcode and XcodeGen; `test` stops after the unit tests). Logs in ios/build/logs/.
cd "$(dirname "$0")/../.." || exit 1
logs=$PWD/ios/build/logs
mkdir -p "$logs"
failed=0

step() {
  local name=$1; shift
  local start=$SECONDS
  "$@" >"$logs/$name.log" 2>&1
  local code=$?
  printf '%-18s exit %s  %ss\n' "$name" "$code" $((SECONDS - start))
  [ $code -eq 0 ] || { failed=1; tail -40 "$logs/$name.log"; }
  return $code
}

package() { cd "ios/Packages/$1" && swift test; }

step strings python3 -I tools/codegen/i18n.py --check
packages=(RubatoCore RubatoGenerator RubatoModels RubatoEditing RubatoAudio RubatoRender RubatoKit)
for ((i = 0; i < ${#packages[@]}; i += 3)); do
  pids=()
  for name in "${packages[@]:i:3}"; do step "$name" package "$name" & pids+=($!); done
  for pid in "${pids[@]}"; do wait "$pid" || failed=1; done
done
[ "$1" = test ] && exit $failed
cd ios || exit 1
step xcodegen xcodegen generate --quiet
step app xcodebuild -project Rubato.xcodeproj -scheme Rubato -destination 'generic/platform=iOS Simulator' -derivedDataPath build build
exit $failed
