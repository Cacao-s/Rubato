#!/usr/bin/env python3
"""合成「初雪」的打擊音效：踩進新雪的「嚓」（design-style〈方向 E〉）。

濾波的白雜音加快速衰減的包絡，再疊 3 顆很短的小顆粒當雪粒的細碎聲；約 70 ms，單聲道 16-bit、44.1 kHz。
全部自己合成，沒有任何外部素材，沒有授權問題。只用 Python 標準函式庫。
用法：python tools/themes/gen_hit_first_snow.py（在 repo 根目錄；輸出 android/app/src/main/assets/themes/theme_2/hit.wav）
"""
import math
import random
import struct
import wave
from pathlib import Path

RATE = 44100
DURATION_MS = 70
PEAK = 0.7
OUT = Path(__file__).resolve().parents[2] / "android/app/src/main/assets/themes/theme_2/hit.wav"


def one_pole_lowpass(samples, cutoff_hz):
    a = 1 - math.exp(-2 * math.pi * cutoff_hz / RATE)
    out, y = [], 0.0
    for x in samples:
        y += a * (x - y)
        out.append(y)
    return out


def band(samples, low_hz, high_hz):
    high = one_pole_lowpass(samples, high_hz)
    low = one_pole_lowpass(high, low_hz)
    return [h - l for h, l in zip(high, low)]


def main():
    rng = random.Random(20261222)
    n = RATE * DURATION_MS // 1000
    noise = [rng.uniform(-1, 1) for _ in range(n)]
    body = band(noise, 900, 5200)
    air = band(noise, 3500, 9000)
    out = []
    for i in range(n):
        t = i / RATE
        attack = min(1.0, t / 0.003)
        decay = math.exp(-t / 0.018)
        out.append((body[i] * 1.4 + air[i] * 0.9) * attack * decay)
    for start_ms, gain in ((14, 0.55), (27, 0.4), (41, 0.25)):
        start = RATE * start_ms // 1000
        length = RATE * 6 // 1000
        for j in range(length):
            if start + j < n:
                grain = rng.uniform(-1, 1) * math.exp(-j / (RATE * 0.0012)) * gain
                out[start + j] += grain * 0.6
    fade = RATE * 6 // 1000
    for j in range(fade):
        out[n - 1 - j] *= j / fade
    top = max(abs(v) for v in out) or 1.0
    pcm = [int(max(-1.0, min(1.0, v / top * PEAK)) * 32767) for v in out]
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(OUT), "wb") as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(RATE)
        f.writeframes(struct.pack("<%dh" % len(pcm), *pcm))
    print(f"{OUT} {len(pcm)} samples, {DURATION_MS} ms")


if __name__ == "__main__":
    main()
