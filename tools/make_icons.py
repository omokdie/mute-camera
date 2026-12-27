"""뮤트 카메라 아이콘 (모든 크기를 코드로 그림. numpy · Pillow 만 필요)

  python3 tools/make_icons.py              # 아이콘 파일 다시 만들기
  python3 tools/make_icons.py --preview    # /tmp/mutecamera-icons.png 에 미리 보기만

울림 아이콘 '((•))' 의 형제. 양쪽으로 퍼지던 소리 물결이 한 바퀴로 닫혀 소리가 밖으로 나가지 않는 렌즈가 됐다:
닫힌 고리(렌즈) + 안쪽의 빛 한 줄기 + 가운데 점, 오른쪽 위 작은 점은 플래시. 색은 울림과 같은 초록 · 노랑 · 파랑 그라데이션.
안드로이드 적응형 아이콘이라 바탕(@color/ic_bg, 어두운 화면에서는 검정)과 기호, 단색(테마 아이콘)을 따로 둔다.
"""
import os
import sys

import numpy as np
from PIL import Image, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, 'app', 'src', 'main', 'res')
W = 1728                       # 작업 해상도 (마지막에 줄여서 부드럽게)
yy, xx = np.mgrid[0:W, 0:W].astype(np.float32)
U, V = (xx + 0.5) / W, (yy + 0.5) / W          # 0..1

GREEN = [((0.14, 0.70), '#0fb46a', 0.27), ((0.30, 0.16), '#2fd89f', 0.22), ((0.70, 0.10), '#ffc21a', 0.24),
         ((0.90, 0.27), '#ffb400', 0.13), ((0.86, 0.50), '#4ccf78', 0.13), ((0.86, 0.70), '#12b5e8', 0.13),
         ((0.78, 0.90), '#2f6bff', 0.22), ((0.50, 0.52), '#20a4f3', 0.15)]


def hexc(h):
    return np.array([int(h[i:i + 2], 16) / 255 for i in (1, 3, 5)], np.float32)


# ---------- 기호의 거리장 (안쪽이 음수) ----------
def arc(x, y, R, half, start, end):
    """가운데 (x, y), 반지름 R, 두께 2*half, 각도 start~end(도, 오른쪽이 0 · 시계 방향)의 끝이 둥근 호"""
    px, py = xx - x, yy - y
    mid, span = np.radians((start + end) / 2), np.radians((end - start) / 2)
    a = np.angle(np.exp(1j * (np.arctan2(py, px) - mid)))
    ring = np.abs(np.hypot(px, py) - R) - half
    caps = np.minimum(*[np.hypot(px - R * np.cos(mid + s * span), py - R * np.sin(mid + s * span)) for s in (-1, 1)]) - half
    return np.where(np.abs(a) <= span, ring, caps)


def dot(x, y, r):
    return np.hypot(xx - x, yy - y) - r


def symbol(scale):
    s = W * scale
    c = W / 2
    x, y = c - 0.010 * s, c + 0.010 * s                  # 오른쪽 위에 점이 있어 고리를 살짝 왼쪽 아래로 (눈에 가운데로 보이게)
    lens = np.abs(np.hypot(xx - x, yy - y) - 0.226 * s) - 0.040 * s
    light = arc(x, y, 0.130 * s, 0.030 * s, 184, 266)
    flash = dot(x + 0.243 * s, y - 0.243 * s, 0.043 * s)
    return np.minimum.reduce([lens, light, dot(x, y, 0.050 * s), flash])


# ---------- 색 ----------
def _lin(c): return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)
def _gam(c): return np.where(c <= 0.0031308, c * 12.92, 1.055 * np.clip(c, 0, None) ** (1 / 2.4) - 0.055)


def to_oklab(rgb):
    r, g, b = [_lin(rgb[..., i]) for i in range(3)]
    l = np.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    m = np.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    s = np.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return np.stack([0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                     1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                     0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s], -1)


def from_oklab(lab):
    L, A, B = lab[..., 0], lab[..., 1], lab[..., 2]
    l = (L + 0.3963377774 * A + 0.2158037573 * B) ** 3
    m = (L - 0.1055613458 * A - 0.0638541728 * B) ** 3
    s = (L - 0.0894841775 * A - 1.2914855480 * B) ** 3
    return np.clip(np.stack([_gam(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s),
                             _gam(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s),
                             _gam(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)], -1), 0, 1)


def mesh(points, scale):
    """여러 색 점을 부드럽게 섞은 판. 색상은 원 위에서 평균해 노랑과 파랑 사이가 회색이 아니라 초록 · 청록으로 이어진다."""
    u, v = (U - 0.5) / scale + 0.5, (V - 0.5) / scale + 0.5       # 기호 크기에 맞춰 색도 함께 줄인다
    L = np.zeros((W, W), np.float32); C = L.copy(); hx = L.copy(); hy = L.copy(); total = L.copy()
    for (cx, cy), col, r in points:
        w = np.exp(-(((u - cx) ** 2 + (v - cy) ** 2) / (2 * r * r)))
        lab = to_oklab(hexc(col))
        h = float(np.arctan2(lab[2], lab[1]))
        L += w * lab[0]; C += w * float(np.hypot(lab[1], lab[2])); hx += w * np.cos(h); hy += w * np.sin(h); total += w
    total = np.maximum(total, 1e-6)
    L, C, H = L / total, C / total * 1.04, np.arctan2(hy, hx)
    return from_oklab(np.stack([L, C * np.cos(H), C * np.sin(H)], -1)).astype(np.float32)


def blur(a, sigma):
    im = Image.fromarray((np.clip(a, 0, 1) * 255).astype(np.uint8))
    return np.asarray(im.filter(ImageFilter.GaussianBlur(sigma)), np.float32) / 255


def mask(d): return np.clip(0.5 - d / 1.2, 0, 1)


def glyph(d, scale):
    """색 · 알파: 그라데이션 + 아주 옅은 입체감(위 밝게 · 아래 조금 진하게)"""
    col = mesh(GREEN, scale * 0.76)
    bev = 0.040 * W * scale
    h = blur(np.sqrt(1 - (1 - np.clip(-d / bev, 0, 1)) ** 2), 3)
    gy, gx = np.gradient(h)
    lit = np.clip(-(gx * 0.6 + gy) * bev * 0.9, -1, 1)
    col = col + 0.10 * np.clip(lit, 0, 1)[..., None] - 0.07 * np.clip(-lit, 0, 1)[..., None]
    col = col + (np.clip(1 - V / 0.6, 0, 1) * 0.06)[..., None]
    return np.clip(col, 0, 1), mask(d)


def foreground(scale):
    d = symbol(scale)
    col, m = glyph(d, scale)
    shade = np.clip(np.roll(blur(m, 15), int(0.010 * W), 0) * 0.12 * (1 - m), 0, 1)
    a = np.clip(m + shade, 0, 1)
    return np.concatenate([np.clip(col * m[..., None] / np.maximum(a, 1e-4)[..., None], 0, 1), a[..., None]], -1), m


def image(rgba, size):
    im = Image.fromarray((np.clip(rgba, 0, 1) * 255 + 0.5).astype(np.uint8), 'RGBA')
    # 투명한 가장자리 색이 섞여 어두워지지 않게 알파를 곱한 채로 줄인다
    return im.convert('RGBa').resize((size, size), Image.LANCZOS).convert('RGBA')


SCALE = 0.80                   # 108dp 판 가운데 66dp(어떤 모양으로 잘라도 보이는 곳) 안에 들어가게


def main():
    fg, m = foreground(SCALE)
    if '--preview' in sys.argv:
        sheet = Image.new('RGB', (1120, 560), (120, 130, 145))
        for row, bg in enumerate(['#ffffff', '#0c0d10']):
            x = 30
            for size in (220, 130, 96, 64, 48, 32):
                # 휴대폰은 108dp 중 가운데 72dp 만 보여 준다
                big = image(fg, int(size * 1.5))
                tile = Image.new('RGBA', big.size, bg)
                tile.alpha_composite(big)
                cut = size // 4
                tile = tile.crop((cut, cut, cut + size, cut + size))
                hole = Image.new('L', (size * 4, size * 4), 0)
                from PIL import ImageDraw
                ImageDraw.Draw(hole).rounded_rectangle((0, 0, size * 4 - 1, size * 4 - 1), size * 4 * 0.36, fill=255)
                sheet.paste(tile, (x, 30 + row * 270), hole.resize((size, size), Image.LANCZOS))
                x += size + 30
        sheet.save('/tmp/mutecamera-icons.png')
        print('/tmp/mutecamera-icons.png')
        return
    mono = np.concatenate([np.ones((W, W, 3), np.float32), m[..., None]], -1)
    for name, k in (('mdpi', 1), ('hdpi', 1.5), ('xhdpi', 2), ('xxhdpi', 3), ('xxxhdpi', 4)):
        folder = os.path.join(RES, f'mipmap-{name}')
        os.makedirs(folder, exist_ok=True)
        image(fg, int(108 * k)).save(os.path.join(folder, 'ic_launcher_fg.webp'), lossless=True)
        image(mono, int(108 * k)).save(os.path.join(folder, 'ic_launcher_mono.webp'), lossless=True)
    # README 에 쓸 그림
    art = Image.new('RGBA', (768, 768), '#ffffff')
    art.alpha_composite(image(fg, 768))
    art = art.crop((128, 128, 640, 640))
    from PIL import ImageDraw
    hole = Image.new('L', (2048, 2048), 0)
    ImageDraw.Draw(hole).rounded_rectangle((0, 0, 2047, 2047), 2048 * 0.27, fill=255)
    art.putalpha(hole.resize((512, 512), Image.LANCZOS))
    os.makedirs(os.path.join(ROOT, 'docs'), exist_ok=True)
    art.save(os.path.join(ROOT, 'docs', 'icon.png'))
    print('아이콘을 다시 만들었습니다')


main()
