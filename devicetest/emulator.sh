#!/usr/bin/env bash
# GitHub Actions 에서 가상 기기 켜기 (화면 없이, KVM). 사용: emulator.sh <API>
#  앞뒤 카메라는 에뮬레이터가 그려 주는 가짜 장면(emulated).
#  안드로이드 17 의 시스템 그림은 -feature 로 '직접 메모리' 기능을 켜 주지 않으면 화면 합성기가 6초마다 무너진다 (울림에서 알게 된 것).
set -euo pipefail
API=$1
SM="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" AVD="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH" ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"

# 꾸러미 이름이 'android-37' 인지 'android-37.0' 인지 판마다 달라 목록에서 찾는다. 루트를 쓸 수 있는 그림(google_apis · default)만
L=$(mktemp)
(yes 2>/dev/null || true) | "$SM" --licenses > /dev/null 2>&1 || true
"$SM" --list 2>/dev/null | awk '{print $1}' > "$L"
IMAGE=
for t in google_apis google_apis_ps16k default; do
  IMAGE=$(grep -xE "system-images;android-$API(\.[0-9]+)?;$t;x86_64" "$L" | sort -uV | tail -1 || true)
  [ -n "$IMAGE" ] && break
done
[ -n "$IMAGE" ] || { echo "API $API 의 시스템 그림이 없어요:"; grep "system-images;android-$API" "$L" || true; exit 1; }
echo "설치: $IMAGE"
"$SM" --install "$IMAGE" emulator platform-tools 2>&1 | grep -vE '^\[|^Warning' | tail -3 || true

DEV=$("$AVD" list device -c 2>/dev/null | grep -xE 'pixel_(9|8|7|6)' | sort -V | tail -1)
GPU=software FEATURE='-feature GLDirectMem,HasSharedSlotsHostMemoryAllocator'
[ "$API" -lt 30 ] && DEV=pixel_3
[ "$API" -lt 30 ] && GPU=swiftshader_indirect FEATURE=      # 새 그리기 방식으로는 안드로이드 8 이 켜지지 않고, 9 는 카메라 미리보기가 까맣다
VERSION=$(emulator -version 2>&1) || { echo "에뮬레이터가 실행되지 않아요: $VERSION"; exit 1; }
echo "${VERSION%%$'\n'*}"
echo no | "$AVD" create avd -n mute -k "$IMAGE" -d "$DEV" --force > /dev/null
printf 'hw.keyboard=no\nhw.ramSize=4096\nhw.gpu.enabled=yes\nhw.gpu.mode=%s\nhw.camera.back=emulated\nhw.camera.front=emulated\nhw.sensors.orientation=yes\nhw.accelerometer=yes\ndisk.dataPartition.size=6G\nshowDeviceFrame=no\n' $GPU >> "$ANDROID_AVD_HOME/mute.avd/config.ini"
nohup emulator -avd mute -no-window -gpu $GPU -no-snapshot -noaudio -no-boot-anim \
  $FEATURE -camera-back emulated -camera-front emulated -memory 4096 -cores 4 > emulator.log 2>&1 &

prop() { timeout 20 adb shell getprop "$1" 2>/dev/null | tr -d '\r'; }
booted() {      # 다 켜지고 공용 저장소까지 붙을 때까지
  local t=$SECONDS
  timeout 200 adb wait-for-device
  while [ "$(prop sys.boot_completed)" != 1 ] || ! timeout 20 adb shell 'ls /sdcard/Android' > /dev/null 2>&1; do
    if [ $((SECONDS - t)) -gt 280 ] || ! pgrep -f qemu-system > /dev/null; then echo "안 켜짐 ($1)"; tail -40 emulator.log; exit 1; fi
    sleep 1
  done
  echo "$1: $((SECONDS - t))초"
}
booted '처음 켜기'
adb root > /dev/null || true; sleep 2; adb wait-for-device
adb shell 'setprop persist.sys.locale ko-KR; setprop persist.sys.timezone Asia/Seoul; sync'
adb reboot; timeout 60 adb wait-for-disconnect || true
booted '한국어로 다시 켜기'
adb root > /dev/null || true; sleep 2; adb wait-for-device
adb shell 'settings put system screen_off_timeout 1800000; settings put global window_animation_scale 0.5; settings put global transition_animation_scale 0.5; svc power stayon true; input keyevent 82' || true
# 처음 켤 때의 뒷일이 가라앉을 때까지
for k in $(seq 1 60); do [ "$(adb shell cat /proc/loadavg 2>/dev/null | cut -d. -f1)" -lt 4 ] 2>/dev/null && break; sleep 1; done
echo "$(prop ro.build.fingerprint) · 부하 $(adb shell cat /proc/loadavg)"
