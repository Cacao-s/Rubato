#!/usr/bin/env python3
"""畫「星軌」的背景圖：長時間曝光的星軌、底部遠山、山後一點暖橘的光（design-style〈背景圖什麼時候產〉）。

2560×1440、WebP 有損，600 KB 以內（design-style〈主題包的圖片與尺寸上限〉）。
位置照 20:9 手機上下各裁 10% 排：遠山在裁切後的底部，中間節奏點區的星軌壓到很淡。
19:9（Pixel 4）上下只裁約 7.9%，比 20:9 多看到一點，遠山一樣完整；16:10 平板上下不裁、左右各裁 5%。
全部用 Pillow 畫，沒有任何外部素材，沒有授權問題。固定亂數種子，每次產出一樣的圖。
用法：python tools/themes/gen_bg_star_trails.py [輸出路徑]（在 repo 根目錄；預設輸出 android/app/src/main/assets/themes/theme_1/background.webp）
"""
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter

W, H = 2560, 1440
OUT = Path(__file__).resolve().parents[2] / "android/app/src/main/assets/themes/theme_1/background.webp"

# 位置都用 20:9 手機畫面（2400×1080）來想，再換到 16:9 的圖上：16:9 的圖放到 20:9 的手機上，上下各裁掉 10%
# （照 20:9 排，裁最多的手機也看得到整片遠山；19:9 裁得少，山腳下多露出一點）
CROP = 0.10


def X(x):
    return x / 2400 * W


def Y(y):
    return H * CROP + y / 1080 * H * (1 - 2 * CROP)


def S(v):
    return v / 2400 * W


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def vgrad(stops):
    im = Image.new("RGB", (1, H))
    p = im.load()
    for y in range(H):
        t = y / (H - 1)
        for (t0, c0), (t1, c1) in zip(stops, stops[1:]):
            if t0 <= t <= t1:
                p[0, y] = lerp(c0, c1, (t - t0) / (t1 - t0))
                break
    return im.resize((W, H))


def glow(base, cx, cy, r, color, alpha):
    m = Image.new("L", (W, H), 0)
    ImageDraw.Draw(m).ellipse([cx - r, cy - r, cx + r, cy + r], fill=int(255 * alpha))
    m = m.filter(ImageFilter.GaussianBlur(r * 0.45))
    return Image.composite(Image.new("RGB", (W, H), color), base, m)


def grain(im, amt):
    n = Image.effect_noise((W, H), 40).convert("L").point(lambda v: 128 + (v - 128) * amt / 40)
    return Image.merge("RGB", [ImageChops.add(c, n, 1, -128) for c in im.split()])


def star_trails(rng):
    """星軌：圍著右上角外面的一點畫圈"""
    trails = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(trails)
    cx, cy = X(2650), Y(-260)
    for _ in range(600):
        r = S(rng.uniform(250, 3400))
        a0 = rng.uniform(0, 360)
        span = rng.uniform(10, 26)
        br = rng.choice([150, 170, 190, 210, 230, 255])
        tint = rng.choice([(br, br, br), (br, int(br * .9), int(br * .75)), (int(br * .8), int(br * .88), br)])
        d.arc([cx - r, cy - r, cx + r, cy + r], a0, a0 + span,
              fill=tint + (rng.randint(70, 200),), width=rng.choice([2, 2, 3]))
    return trails.filter(ImageFilter.GaussianBlur(0.8))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else OUT
    rng = random.Random(7)

    # 深夜藍往下接近靛紫（#0F1430 → #1E1B45）
    bg = vgrad([(0, (15, 20, 48)), (0.6, (22, 24, 62)), (1, (30, 27, 69))])

    # 中間（節奏點區）的星軌壓到很淡，左右兩側比較亮
    trails = star_trails(rng)
    m = Image.new("L", (W, H), 255)
    ImageDraw.Draw(m).rectangle([X(300), Y(170), X(2100), Y(900)], fill=0)
    m = m.filter(ImageFilter.GaussianBlur(S(170))).point(lambda v: 40 + v * 215 // 255)
    bg.paste(trails.convert("RGB"), (0, 0), ImageChops.multiply(trails.split()[3], m))

    # 山後的暖橘光
    bg = glow(bg, X(1500), Y(1150), S(700), (214, 132, 72), 0.45)
    bg = glow(bg, X(500), Y(1180), S(500), (190, 110, 70), 0.30)

    # 底部很低的遠山剪影
    hm = Image.new("L", (W, H), 0)
    pts = [(0, H)] + [(X(x), Y(975 - 45 * math.sin(x / 260) - 25 * math.sin(x / 97 + 1))) for x in range(0, 2420, 20)] + [(W, H)]
    ImageDraw.Draw(hm).polygon(pts, fill=255)
    hm = hm.filter(ImageFilter.GaussianBlur(3))
    bg = Image.composite(Image.new("RGB", (W, H), (11, 12, 30)), bg, hm)

    # 細顆粒，避免深色漸層出現色帶
    bg = grain(bg, 6)
    out.parent.mkdir(parents=True, exist_ok=True)
    bg.save(out, "WEBP", quality=82, method=6)
    print(f"{out} {bg.size[0]}x{bg.size[1]}, {out.stat().st_size} bytes")


if __name__ == "__main__":
    main()
