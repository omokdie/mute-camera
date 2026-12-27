#!/usr/bin/env bash
# 서명한 설치 파일 만들기 → ci/MuteCamera-<버전>.apk
# 서명 열쇠(keystore/)가 있는 곳에서만 된다. 그다음은 CLAUDE.md 의 '새 버전 내보내기'.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f keystore/keystore.properties ] || { echo "keystore/ 에 서명 열쇠가 없어요 (CLAUDE.md '서명 열쇠')"; exit 1; }
export LC_ALL=C.UTF-8
./gradlew -q :app:assembleRelease
VER=$(sed -nE 's/^ *versionName = "([^"]+)".*/\1/p' app/build.gradle.kts)
mkdir -p ci
rm -f ci/MuteCamera-*.apk
cp app/build/outputs/apk/release/app-release.apk "ci/MuteCamera-$VER.apk"
python3 tools/check_release.py "ci/MuteCamera-$VER.apk"
