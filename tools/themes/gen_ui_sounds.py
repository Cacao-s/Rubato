#!/usr/bin/env python3
"""合成介面音效：按鈕（ui-button）和結算（ui-result）。

按鈕是很短的木質輕敲；結算是三個依序響起的鐘聲（D5、A5、D6），評級落下時播。單聲道 16-bit、44.1 kHz。
全部自己合成，沒有任何外部素材，沒有授權問題。只用 Python 標準函式庫。
用法：python tools/themes/gen_ui_sounds.py（在 repo 根目錄；輸出 shared/sounds/）
"""
import math
import random
import struct
import wave
from pathlib import Path

RATE = 44100
OUT = Path(__file__).resolve().parents[2] / "shared/sounds"


def tone(out, start_ms, hz, gain, decay_s, attack_s):
    start = RATE * start_ms // 1000
    for i in range(start, len(out)):
        t = (i - start) / RATE
        out[i] += math.sin(2 * math.pi * hz * t) * gain * min(1.0, t / attack_s) * math.exp(-t / decay_s)


def button():
    rng = random.Random(20261224)
    out = [0.0] * (RATE * 45 // 1000)
    tone(out, 0, 1180, 1.0, 0.0065, 0.0008)
    tone(out, 0, 2710, 0.35, 0.003, 0.0005)
    low = 0.0
    for i in range(len(out)):
        low += 0.35 * (rng.uniform(-1, 1) - low)
        out[i] += low * 0.5 * math.exp(-i / RATE / 0.002)
    return out, 0.3


def result():
    out = [0.0] * (RATE * 1300 // 1000)
    for start_ms, hz, gain in ((0, 587.33, 0.9), (70, 880.0, 0.75), (140, 1174.66, 0.85)):
        tone(out, start_ms, hz, gain, 0.34, 0.004)
        tone(out, start_ms, hz * 2.0, gain * 0.22, 0.17, 0.003)
        tone(out, start_ms, hz * 2.76, gain * 0.1, 0.07, 0.002)
    return out, 0.5


def write(name, samples, peak):
    fade = min(RATE * 60 // 1000, len(samples) // 4)
    for j in range(fade):
        samples[-1 - j] *= j / fade
    top = max(abs(v) for v in samples)
    pcm = [int(v / top * peak * 32767) for v in samples]
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / f"{name}.wav"
    with wave.open(str(path), "wb") as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(RATE)
        f.writeframes(struct.pack("<%dh" % len(pcm), *pcm))
    print(f"{path} {len(pcm) * 1000 // RATE} ms, {path.stat().st_size} bytes")


if __name__ == "__main__":
    write("ui-button", *button())
    write("ui-result", *result())
