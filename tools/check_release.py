#!/usr/bin/env python3
"""내보낼 설치 파일이 맞는지 확인하고, GitHub 에서는 릴리스로 올린다.

    python3 tools/check_release.py ci/MuteCamera-1.0.0.apk              확인만
    python3 tools/check_release.py --publish                            (release.yml) ci/ 의 APK 를 확인 → 다시 만든 것과 견줌 → 릴리스

ci/release.md 첫 줄 '# 제목', 나머지가 본문. 본문의 {SHA256} 은 채워진다.
ci/PUBLISH 가 있으면 공개, 없으면 초안으로 둔다.
"""
import glob, hashlib, json, os, re, subprocess, sys, zipfile

APP = 'io.github.omokdie.mutecamera'
CERT = '3d7e9ba211f2197971e7a29457e33adb0e3db6a3442574cf27d1dc86ee84cce2'
# 이 밖의 권한이 생기면 멈춘다. 특히 REQUEST_INSTALL_PACKAGES 는 구글 플레이 프로텍트가 설치를 막는 까닭이 된다
PERMISSIONS = {'android.permission.CAMERA', 'android.permission.INTERNET',
               'android.permission.WRITE_EXTERNAL_STORAGE', 'android.permission.READ_EXTERNAL_STORAGE',      # 안드로이드 9 까지만
               APP + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'}
UPDATE_URL = b'https://raw.githubusercontent.com/omokdie/mute-camera/main/update/latest.json'
sdk = os.environ.get('ANDROID_HOME', '/opt/android-sdk')
tools = sorted(glob.glob(sdk + '/build-tools/3[5-9].*'), key=lambda p: [int(x) for x in re.findall(r'\d+', os.path.basename(p))])[-1]


def run(*cmd, **k):
    r = subprocess.run(cmd, capture_output=True, text=True, **k)
    if r.returncode:
        sys.exit(f'✗ {" ".join(cmd)}\n{r.stdout}{r.stderr}')
    return r.stdout


def need(ok, what):
    print('✓' if ok else '✗', what)
    if not ok:
        sys.exit(1)


def gradle(name):
    return re.search(rf'^\s*{name} = "?([^"\s]+)', open('app/build.gradle.kts', encoding='utf-8').read(), re.M)[1]


def check(apk):
    ver, code = gradle('versionName'), int(gradle('versionCode'))
    need(os.path.basename(apk) == f'MuteCamera-{ver}.apk', f'파일 이름 {os.path.basename(apk)}')
    info = run(tools + '/aapt2', 'dump', 'badging', apk)
    head = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", info)
    need(head.groups() == (APP, str(code), ver), f'앱 {head[1]} {head[3]} ({head[2]})')
    need('application-debuggable' not in info, '디버그 빌드가 아님')
    extra = set(re.findall(r"uses-permission(?:-sdk-\d+)?: name='([^']+)'", info)) - PERMISSIONS
    need(not extra, f'권한 {"추가됨: " + str(extra) if extra else "그대로"}')
    certs = run(tools + '/apksigner', 'verify', '--print-certs', apk)
    need(set(re.findall(r'certificate SHA-256 digest: (\w+)', certs)) == {CERT}, '뮤트 카메라의 서명 열쇠')
    run(tools + '/zipalign', '-c', '-P', '16', '4', apk)
    with zipfile.ZipFile(apk) as z:
        need(any(UPDATE_URL in z.read(n) for n in z.namelist() if n.endswith('.dex')), '새 버전 안내 주소')
    return ver, code


def contents(apk):
    with zipfile.ZipFile(apk) as z:
        return {i.filename: i.CRC for i in z.infolist()}


def publish():
    (apk,) = glob.glob('ci/MuteCamera-*.apk')
    ver, code = check(apk)
    # 공개된 코드로 GitHub 이 다시 만든 것과 내용이 같은가 = 이 APK 에 다른 것이 섞이지 않았다
    run('./gradlew', '-q', ':app:assembleRelease')
    mine, again = contents(apk), contents('app/build/outputs/apk/release/app-release-unsigned.apk')
    differ = sorted(n for n in mine.keys() | again.keys() if mine.get(n) != again.get(n))
    need(not differ, f'저장소의 코드로 다시 만든 것과 같음 {differ or ""}')

    text = open('ci/release.md', encoding='utf-8').read().strip()
    title, body = text.split('\n', 1)
    sha = hashlib.sha256(open(apk, 'rb').read()).hexdigest()
    with open('/tmp/notes.md', 'w', encoding='utf-8') as f:
        f.write(body.strip().replace('{SHA256}', sha) + '\n')
    # 태그는 ci/ 를 뺀 마지막 코드 커밋에
    commit = run('git', 'log', '-1', '--format=%H', '--', '.', ':(exclude)ci').strip()
    tag, draft = f'v{ver}', not os.path.exists('ci/PUBLISH')
    old = subprocess.run(['gh', 'release', 'view', tag, '--json', 'isDraft'], capture_output=True, text=True)
    if old.returncode == 0:
        need(json.loads(old.stdout)['isDraft'], f'{tag} 은 아직 공개 전 (공개한 파일은 바꾸지 않는다)')
        run('gh', 'release', 'upload', tag, apk, '--clobber')
        run('gh', 'release', 'edit', tag, '--title', title.lstrip('# '), '--notes-file', '/tmp/notes.md', '--target', commit, f'--draft={str(draft).lower()}')
    else:
        run('gh', 'release', 'create', tag, apk, '--title', title.lstrip('# '), '--notes-file', '/tmp/notes.md', '--target', commit, f'--draft={str(draft).lower()}')
    print(f'{tag} ({code}) {"초안" if draft else "공개"} · SHA-256 {sha} · 커밋 {commit}')


if __name__ == '__main__':
    if '--publish' in sys.argv:
        publish()
    else:
        check(sys.argv[1])
