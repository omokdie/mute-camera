<p align="center"><img src="docs/icon.png" width="112" alt=""></p>
<h1 align="center">뮤트 카메라</h1>
<p align="center">소리 없이, 화질 그대로 찍는 안드로이드 카메라</p>
<p align="center"><a href="https://github.com/omokdie/mute-camera/releases/latest"><b>설치 파일 받기 (APK)</b></a> · 안드로이드 8 이상 · 무료 · 광고 없음</p>

<p align="center"><img src="docs/screens.webp" width="760" alt="처음 화면, 촬영 화면, 설정 화면"></p>

## 어떤 앱인가요

- **소리가 안 나요.** 찰칵 소리는 앱이 틀어야 나는데, 이 앱에는 소리를 트는 코드가 없습니다. 단추 누르는 소리도 없습니다. 휴대폰의 음량은 건드리지 않아요.
- **화소가 줄지 않아요.** 화면 캡처나 동영상에서 한 장을 뽑는 방식이 아니라 진짜 사진을 찍습니다.
- **다시 압축하지 않아요.** 카메라가 만든 JPEG 을 풀었다가 다시 저장하지 않고 받은 그대로 갤러리에 넣습니다. 카메라에는 압축을 가장 적게(품질 100) 해 달라고 요청합니다.
- 울트라 HDR, 렌즈 바꾸기(초광각 · 망원), 야간 · HDR(휴대폰이 열어 준 경우), 연속 촬영, 타이머, 플래시, 음량 버튼 셔터, 초점 · 밝기 고정, 3:4 · 9:16 · 1:1
- 새 버전이 나오면 앱이 알려 줍니다.

> 다른 사람을 찍을 때는 꼭 동의를 받아 주세요. 몰래 찍는 것은 범죄입니다.

## 설치

1. 휴대폰에서 [최신 버전](https://github.com/omokdie/mute-camera/releases/latest)의 `MuteCamera-….apk` 를 받습니다.
2. 받은 파일을 누릅니다. '출처를 알 수 없는 앱' 안내가 나오면 **설정 → 이 출처 허용**을 켜고 돌아옵니다.
   - 갤럭시에서 '보안 위험 자동 차단' 때문에 막히면 **설정 → 보안 및 개인정보 보호 → 보안 위험 자동 차단**을 잠깐 끄고 설치한 뒤 다시 켜세요.
3. 새 버전도 같은 방법으로 받아 그대로 덮어 설치하면 됩니다. 설정은 남아 있어요.

## 알아 두세요

- **화소**: 휴대폰이 다른 앱에 열어 준 가장 큰 기본 크기로 찍습니다. 갤럭시는 보통 1200만 화소(12M)로, 기본 카메라의 기본값과 같습니다. 50M · 200M 고화소는 기본 카메라에만 열어 둔 휴대폰이 많아요. 열려 있으면 `12M` 단추로 고를 수 있습니다.
- **색감**: 기본 카메라 앱에만 있는 추가 보정(장면별 최적화 등)은 다른 앱에 열려 있지 않아서 느낌이 조금 다를 수 있습니다.
- **그래도 소리가 난다면**: 설정 → 소리가 난다면 → **다른 방식으로 찍기**를 켜 보세요. 그래도 나면 같은 화면의 **진단 정보 복사**로 복사한 글을 [Issues](https://github.com/omokdie/mute-camera/issues)에 남겨 주세요.
- **개인 정보**: 사진은 휴대폰에만 저장되고 어디로도 보내지 않습니다. 인터넷은 새 버전을 확인할 때만 쓰고, 위치는 기록하지 않습니다.

## 만들기

Android SDK 와 JDK 21 이 있으면 됩니다.

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug     # 단위 시험 · 문법 검사
./gradlew :app:assembleDebug                        # app/build/outputs/apk/debug
```

가상 기기 시험(`devicetest/`)은 완성된 APK 를 안드로이드 17 ~ 8 에 깔아 실제로 찍어 봅니다. 저장된 사진의 화소 · 압축 · 방향과, 찍는 동안 스피커로 나간 소리가 있는지를 확인합니다.

## 사용한 공개 소프트웨어

[AndroidX · CameraX](https://developer.android.com/jetpack/androidx), [Material Symbols](https://fonts.google.com/icons) (Google, Apache License 2.0) · [Kotlin](https://kotlinlang.org) (JetBrains, Apache License 2.0)
