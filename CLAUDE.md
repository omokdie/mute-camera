# 뮤트 카메라

소리 없이, 카메라가 준 원본 그대로 저장하는 안드로이드 카메라. Kotlin · CameraX, 화면은 XML 없이 코드로.
사용자는 한국어를 쓴다. 앱의 글, 주석, 커밋 말, 릴리스 글은 한국어로.

## 지켜야 할 것

- **소리**: 앱 어디서도 소리를 내지 않는다. `MediaActionSound` · `SoundPool` · `Camera.takePicture`(옛 Camera1, 강제 셔터 소리가 붙음)를 쓰지 않는다. 새 뷰를 만들면 `silence()` 안에 들어가는지 확인한다.
- **화질**: 받은 JPEG 바이트를 비트맵으로 풀었다가 다시 저장하지 않는다. 자르기 · 줄이기 · 워터마크도 안 된다. 뒤집기는 `JpegFlip`(다시 압축하지 않음)으로만.
- **권한**: `REQUEST_INSTALL_PACKAGES` 를 넣지 않는다. 이 권한이 있으면 구글 플레이 프로텍트가 설치를 막는다(형제 앱 울림 1.1.0 에서 겪음). 그래서 새 버전은 브라우저로 받게 한다.
- **몰래 찍는 기능은 만들지 않는다**: 미리보기 없이 찍기, 화면 끄고 찍기, 다른 앱으로 위장하기 등.
- `update/latest.json` 의 칸 이름(`version` · `versionCode` · `notes` · `url`)은 이미 깔린 앱이 읽으므로 바꾸지 않는다.

## 어디에 무엇이

| 파일 (`app/src/main/java/…`) | 하는 일 |
|---|---|
| `CameraEngine.kt` | 카메라 연결 · 크기 고르기 · 찍기 · 줌 · 초점 |
| `PhotoSaver.kt` · `Jpeg.kt` · `JpegFlip.kt` | 갤러리에 넣기 · JPEG 머리 읽기 · 다시 압축하지 않고 뒤집기 |
| `PhotoSizes.kt` · `Zoom.kt` | 어떤 크기 · 배율 단추를 보여 줄지 (순수 계산) |
| `MainActivity.kt` · `ui/` | 촬영 화면. 자리 잡기는 `ui/CameraLayout.kt` |
| `SettingsActivity.kt` · `Prefs.kt` | 설정 |
| `Updater.kt` | 새 버전 알림 |
| `Diagnostics.kt` | 사용자가 복사해 보내는 진단 정보 |

`tools/make_icons.py` 아이콘 다시 그리기 · `devicetest/` 가상 기기 시험

## 시험

```bash
./gradlew :app:testDebugUnitTest      # 화면 그림은 app/build/shots/*.png (Robolectric 으로 그림)
./gradlew :app:lintDebug
```

- 카메라 · 소리 · 저장은 가상 기기에서만 확인된다: `test/<이름>` 브랜치에 올리면 `.github/workflows/device-test.yml` 이 안드로이드 17 ~ 8 에서 돈다(15분쯤). main 과 같은 커밋이면 바뀐 파일이 없어 돌지 않는다.
- 브랜치 없이, 또는 일부만 돌리기: `gh api -X POST repos/omokdie/mute-camera/actions/workflows/device-test.yml/dispatches -f ref=main -f 'inputs[api]=37,34' -f 'inputs[only]=SilenceTest CaptureTest#f_timer'` (칸을 비우면 모두).
- 기록에서 화면 그림 꺼내기: `gh api repos/omokdie/mute-camera/actions/jobs/<id>/logs > j.log && python3 devicetest/shots.py j.log <폴더>`.
- 삼성 휴대폰에서만 확인되는 것: 렌즈 · 야간 · 울트라 HDR · 실제 셔터 소리. 사용자에게 '진단 정보 복사'를 부탁한다.

## 서명 열쇠

`keystore/mutecamera-release.jks` + `keystore.properties`. 저장소 · GitHub secrets · 공개된 곳에 올리지 않는다(`.gitignore`).
열쇠가 바뀌면 이미 깔린 앱에 업데이트로 설치되지 않는다. 인증서 SHA-256 은 `tools/check_release.py` 의 `CERT`.

## 새 버전 내보내기

1. `app/build.gradle.kts` 의 `versionName` 과 `versionCode`(매번 1 올림)를 고쳐 `main` 에 올리고, `test/…` 브랜치에서 가상 기기 시험을 통과시킨다.
2. 열쇠가 있는 곳에서 `tools/release.sh` → `ci/MuteCamera-<버전>.apk`. `ci/release.md` 를 쓴다(첫 줄 `# 제목`, 본문의 `{SHA256}` 은 채워짐).
3. `git add -f ci` 만 담은 커밋을 `build/<버전>` 브랜치에 올린다 → `release.yml` 이 열쇠 · 권한 · 버전을 확인하고, 저장소의 코드로 다시 만든 것과 내용이 같은지 견준 뒤 초안 릴리스에 붙인다. `ci/PUBLISH` 파일이 있으면 바로 공개한다.
4. 공개 뒤 `update/latest.json` 을 고쳐 `main` 에 올린다 → 깔린 앱들이 6시간 안에 알린다. 되돌리기 어려우므로 **3 · 4 는 사용자의 허락을 받고** 한다.
5. `ci/` 커밋은 `main` 에 넣지 않는다.
