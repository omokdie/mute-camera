#!/usr/bin/env python3
"""켜진 가상 기기에 완성된 APK 를 깔고 사람처럼 눌러 보는 시험을 돌린다.

    python3 devicetest/run.py <APK 폴더> [시험 이름 ...]
    APK 폴더: app.apk · app-update.apk(시험용 안내 파일을 보는 것) · devicetest.apk

화면 그림과 찍은 사진은 작은 JPEG 을 글자(base64)로 기록에 적어 둔다 (Artifacts 를 못 받는 곳에서도 볼 수 있게).
꺼내기: python3 devicetest/shots.py <기록 파일> <폴더>
"""
import base64, glob, os, re, subprocess, sys, time

APP = 'io.github.omokdie.mutecamera'
TEST = APP + '.devicetest'
RUNNER = f'{TEST}/androidx.test.runner.AndroidJUnitRunner'
apks, only = sys.argv[1], sys.argv[2:]
bad = []


def adb(*args, timeout=120, check=False):
    try:
        r = subprocess.run(['adb', *args], capture_output=True, text=True, errors='replace', timeout=timeout)
    except subprocess.TimeoutExpired as e:
        return f'(시간 초과 {timeout}초) ' + ((e.stdout or b'').decode(errors='replace') if isinstance(e.stdout, bytes) else e.stdout or '')
    out = (r.stdout + r.stderr).strip()
    if check and r.returncode:
        sys.exit(f'adb {" ".join(args)} 실패: {out}')
    return out


def sh(cmd, **k):
    return adb('shell', cmd, **k)


def group(title, body):
    print(f'::group::{title}\n{body}\n::endgroup::', flush=True)


def install(name):
    print(f'깔기 {name}:', adb('install', '-r', *(['-g'] if name.startswith('devicetest') else []), f'{apks}/{name}', check=True).splitlines()[-1], flush=True)


def test(name, extra=''):
    """시험 하나(클래스 또는 클래스#함수)를 돌리고 결과를 한 줄씩 적는다."""
    if only and not any(o in name for o in only):
        return
    sh('logcat -c')
    raw = sh(f'am instrument -w -r {extra} -e class {TEST}.{name} {RUNNER}', timeout=1500)
    log = sh('logcat -d -s MuteTest:I').splitlines()
    notes = [re.sub(r'^.*?MuteTest\s*: ', '    ', l) for l in log if 'MuteTest' in l]
    print(f'\n━━ {name} {extra}')
    print('\n'.join(notes))
    ran, failed = 0, 0
    # 시험마다 시작(1)과 끝(0 성공 · -1/-2 실패 · -3/-4 건너뜀)이 한 덩어리씩 온다
    for block in re.split(r'(?=INSTRUMENTATION_STATUS: class=)', raw):
        code = re.search(r'INSTRUMENTATION_STATUS_CODE: (-?\d+)', block)
        method = re.search(r'INSTRUMENTATION_STATUS: test=(\S+)', block)
        if not code or not method or code[1] == '1':
            continue
        ran += 1
        mark = {'0': '✓', '-3': '– 건너뜀', '-4': '– 해당 없음'}.get(code[1], '✗')
        print(f'  {mark} {method[1]}')
        if mark == '✗':
            failed += 1
            stack = re.search(r'INSTRUMENTATION_STATUS: stack=(.*?)(?=\nINSTRUMENTATION_)', block, re.S)
            print('\n'.join('      ' + l for l in (stack[1] if stack else block).splitlines()[:14]))
    if failed or not ran or 'INSTRUMENTATION_CODE: -1' not in raw:
        bad.append(name)
        if not ran or 'INSTRUMENTATION_CODE: -1' not in raw:
            print('  ✗ 시험이 끝까지 돌지 못함\n' + raw[-1500:])
        group(f'{name} 기록', '\n'.join(l[:300] for l in sh('logcat -d').splitlines()
              if re.search(r'MuteCamera|CameraX|Camera2|cameraserver|CameraService|AndroidRuntime|FATAL|mutecamera|MediaProvider', l))[-24000:])
    sys.stdout.flush()


def tilt(x, y, z):
    adb('emu', 'sensor', 'set', 'acceleration', f'{x}:{y}:{z}')
    time.sleep(2)


api = int(sh('getprop ro.build.version.sdk'))
print(f'안드로이드 API {api} · {sh("getprop ro.build.fingerprint")}')
group('카메라', sh('dumpsys media.camera')[:3000])
for apk in ('devicetest.apk', 'app.apk'):
    install(apk)

# 한국 폰처럼 '셔터 소리를 꼭 내야 하는' 휴대폰으로 만든다. 글자 크기를 건드려야 소리 담당이 다시 읽는다
sh('setprop audio.camerasound.force true')
sh('settings put system font_scale 1.05'); time.sleep(2)
sh('settings put system font_scale 1.0'); time.sleep(2)

tilt(0, 9.81, 0.5)
test('CaptureTest')
test('SilenceTest')
for turned, (x, y) in {90: (-9.81, 0), 270: (9.81, 0), 180: (0, -9.81)}.items():
    tilt(x, y, 0.5)
    test('TurnedTest', f'-e turned {turned}')
tilt(0, 9.81, 0.5)
if os.path.exists(f'{apks}/app-update.apk'):
    install('app-update.apk')
    test('UpdateTest')

group('무너진 기록', sh('logcat -d -b crash')[-6000:])
group('진단', sh(f'run-as {APP} cat shared_prefs/{APP}_preferences.xml 2>/dev/null; cat /data/data/{APP}/shared_prefs/*.xml 2>/dev/null')[-3000:])

os.makedirs('out', exist_ok=True)
print(adb('pull', f'/sdcard/Android/data/{TEST}/files/shots', 'out').splitlines()[-1:])
print('::group::그림')
for f in sorted(glob.glob('out/shots/*')):
    small = subprocess.run(['ffmpeg', '-loglevel', 'error', '-i', f, '-vf', 'scale=480:-2', '-q:v', '5', '-f', 'mjpeg', '-'], capture_output=True, stdin=subprocess.DEVNULL).stdout
    if small:
        print('@@SHOT', os.path.splitext(os.path.basename(f))[0])
        t = base64.b64encode(small).decode()
        print('\n'.join(t[i:i + 3000] for i in range(0, len(t), 3000)))
        print('@@END')
print('::endgroup::')
print('\n결과:', '모두 통과' if not bad else f'실패 {bad}')
sys.exit(bool(bad))
