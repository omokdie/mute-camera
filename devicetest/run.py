#!/usr/bin/env python3
"""켜진 가상 기기에 완성된 APK 를 깔고 사람처럼 눌러 보는 시험을 돌린다.

    python3 devicetest/run.py <APK 폴더> [시험 이름 ...]      시험 이름: SilenceTest 또는 CaptureTest#f_timer
    APK 폴더: app.apk · app-update.apk(시험용 안내 파일을 보는 것) · devicetest.apk

화면 그림과 찍은 사진은 작은 JPEG 을 글자(base64)로 기록에 적어 둔다 (Artifacts 를 못 받는 곳에서도 볼 수 있게).
꺼내기: python3 devicetest/shots.py <기록 파일> <폴더>
"""
import base64, glob, os, re, subprocess, sys, threading, time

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
    """시험 하나(클래스 또는 클래스#함수)를 돌리고, 끝나는 대로 결과를 한 줄씩 적는다."""
    picked = [o for o in only if o.split('#')[0] == name]
    if only and not picked:
        return
    target = ','.join(f'{TEST}.{o}' for o in picked or [name])
    print(f'\n━━ {name} {extra}', flush=True)
    sh('logcat -c')
    run = subprocess.Popen(['adb', 'shell', f'am instrument -w -r {extra} -e timeout_msec 240000 -e class {target} {RUNNER}'],
                           stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors='replace')
    stacks = Stacks() if os.environ.get('STACKS') else None
    limit = threading.Timer(1500, run.kill)
    limit.start()
    ran, failed, block, last, since, ended = 0, 0, '', '', time.time(), False
    for line in run.stdout:
        block += line
        ended |= line.startswith('INSTRUMENTATION_CODE: -1')
        # 시험마다 시작(1)과 끝(0 성공 · -1/-2 실패 · -3/-4 건너뜀)이 한 덩어리씩 온다
        code = re.match(r'INSTRUMENTATION_STATUS_CODE: (-?\d+)', line)
        if not code:
            continue
        method = re.search(r'INSTRUMENTATION_STATUS: test=(\S+)', block)
        if method and code[1] != '1':
            ran += 1
            log = sh('logcat -d').splitlines()
            sh('logcat -c')
            if stacks: group(f'{method[1]} 늦은 그림', '\n'.join(l[:900] for l in log if 'Davey' in l or 'Skipped' in l)[-9000:])
            print('\n'.join(re.sub(r'^.*?MuteTest\s*: ', '    ', l) for l in log if re.search(r'MuteTest\s*: ', l)))
            mark = {'0': '✓', '-3': '– 건너뜀', '-4': '– 해당 없음'}.get(code[1], '✗')
            print(f'  {mark} {method[1]} ({time.time() - since:.0f}초)', flush=True)
            if mark == '✗':
                failed += 1
                stack = re.search(r'INSTRUMENTATION_STATUS: stack=(.*?)(?=\nINSTRUMENTATION_)', block, re.S)
                print('\n'.join('      ' + l for l in (stack[1] if stack else block).splitlines()[:16]))
                group(f'{name}#{method[1]} 기록', '\n'.join(l[:900 if 'Davey' in l else 260] for l in log if re.search(
                    r'MuteCamera|CameraX|CXCP(?!.*(lock3AForCapture state|createCaptureRequest|Building Capture|submitt))|cameraserver|CameraService|Camera3|AndroidRuntime|FATAL|ANR|Choreographer|HWUI|OpenGLRenderer|lowmemory|ActivityTaskManager: START|MediaProvider: (?!Restrict)', l))[-14000:])
                group(f'{name}#{method[1]} 응답 없음', frozen())
        since, last, block = time.time(), block, ''
    limit.cancel()
    if stacks:
        group(f'{name} 하던 일', stacks.report())
        group(f'{name} 그리기', sh(f'getprop | grep -iE "hwui|renderengine|vulkan|egl"; dumpsys gfxinfo {APP} | head -60'))
    if failed or not ran or not ended:
        bad.append(name)
        if not ran or not ended:
            print('  ✗ 시험이 끝까지 돌지 못함\n' + (block or last)[-1500:], flush=True)


class Stacks(threading.Thread):
    """앱의 화면 담당(main) · 그리기 담당(RenderThread)이 그때그때 무엇을 하고 있는지 계속 찍어 둔다."""
    def __init__(self):
        super().__init__(daemon=True)
        self.end, self.seen = threading.Event(), []
        self.start()

    def run(self):
        while not self.end.is_set():
            self.seen.append(sh(f'P=$(pidof {APP}); [ -n "$P" ] && date +%H:%M:%S.%N && debuggerd -j $P | sed -n "/^\\"main\\"/,/^$/p;/^\\"RenderThread\\"/,/^$/p;/^\\"hwuiTask/,/^$/p"', timeout=30))
            self.end.wait(0.1)

    def report(self):
        self.end.set(); self.join(35)
        out, idle = [], 0
        for s in self.seen:
            when, _, rest = s.partition('\n')
            threads = {m[1]: m[0].splitlines() for m in re.finditer(r'^"(\w+)[^"]*".*?(?=^\s*$|\Z)', rest, re.S | re.M)}
            main, draw = threads.get('main', []), threads.get('RenderThread', [])
            busy = lambda t: t and not re.search(r'nativePollOnce|epoll_pwait|__epoll', '\n'.join(t[:9]))
            if not busy(main) and not busy(draw):
                idle += 1
                continue
            cut = lambda t, n: '\n'.join('   ' + l.strip()[:170] for l in t if not re.search(r'\| (group|sysTid|state|stack|held|flags)|^"', l.strip()))[:n]
            out.append(f'── {when}\n main:\n{cut(main, 1900)}\n draw:\n{cut(draw, 2600)}')
        return f'{len(self.seen)}번 가운데 {idle}번은 쉬는 중\n' + '\n'.join(out)[:90000]


def frozen():
    """'응답하지 않음' 기록에서 앱의 화면 담당(main) · 그리기 담당(RenderThread)이 무엇을 하다 멈췄는지. 읽은 기록은 지운다."""
    out = []
    for f in sh('ls -t /data/anr 2>/dev/null').split():
        text = sh(f'cat /data/anr/{f}')
        if f'Cmd line: {APP}' in text:
            threads = re.findall(r'^"(?:main|RenderThread)".*?(?=^\s*$)', text, re.S | re.M)
            out.append(f + '\n' + (re.search(r'Subject: .*', text) or [''])[0] + '\n' + '\n'.join(t[:2500] for t in threads[:2]))
    sh('rm -rf /data/anr/*')
    return '\n'.join(out)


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
for f in sorted(glob.glob('out/shots/*.jpg')):
    t = base64.b64encode(open(f, 'rb').read()).decode()
    print('@@SHOT', os.path.splitext(os.path.basename(f))[0])
    print('\n'.join(t[i:i + 3000] for i in range(0, len(t), 3000)))
    print('@@END')
print('::endgroup::')
print('\n결과:', '모두 통과' if not bad else f'실패 {bad}')
sys.exit(bool(bad))
