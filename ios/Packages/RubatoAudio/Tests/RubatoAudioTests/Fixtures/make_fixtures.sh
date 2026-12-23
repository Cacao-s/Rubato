#!/opt/homebrew/bin/bash
# Rebuilds the encoded pulse files that DecoderTests measures.
# Usage: /opt/homebrew/bin/bash make_fixtures.sh
# Needs: python3, afconvert (macOS), lame, ffmpeg.
# android_demo_excerpt.raw is not rebuilt here: frames 2000000..<2002048 of demo-song.mp3, left channel,
# 16-bit, decoded by MediaCodec c2.android.mp3.decoder on an API 37 emulator (2026-12-23).
set -u
cd "$(dirname "$0")" || exit 1
tmp="$(mktemp -d)"
trap '/bin/rm -rf "$tmp"' EXIT
python3 -I - "$tmp" <<'PY'
import math, struct, sys, zlib
def wav(path, rate, channels):
    data = [0] * (rate * 2)
    for center in (rate // 2, rate + rate // 2 + 123):
        for k in range(-24, 25):
            data[center + k] = int(26000 * 0.5 * (1 + math.cos(math.pi * k / 25)) * math.cos(2 * math.pi * k * 2500 / rate))
    body = b''.join(struct.pack('<h', v) * channels for v in data)
    open(path, 'wb').write(b'RIFF' + struct.pack('<I', 36 + len(body)) + b'WAVEfmt ' + struct.pack('<IHHIIHH', 16, 1, channels, rate, rate * channels * 2, channels * 2, 16) + b'data' + struct.pack('<I', len(body)) + body)
for rate in (44100, 48000):
    for channels in (1, 2):
        wav(f'{sys.argv[1]}/{rate}_{channels}.wav', rate, channels)
def chunk(kind, data): return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
rows = b''.join(b'\0' + b'\xc0\x40\x80' * 8 for _ in range(8))
open(f'{sys.argv[1]}/cover.png', 'wb').write(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 8, 8, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))
PY
ff() { ffmpeg -nostdin -v error -y "$@"; }
afconvert -f m4af -d aac -b 128000 "$tmp/44100_2.wav" 44100_aac.m4a
afconvert -f m4af -d aac -b 128000 "$tmp/48000_2.wav" 48000_aac.m4a
afconvert -f m4af -d alac "$tmp/44100_2.wav" 44100_alac.m4a
afconvert -f adts -d aac "$tmp/44100_2.wav" 44100_adts.aac
ff -i "$tmp/44100_2.wav" -c:a aac -b:a 128k 44100_ffmpeg.m4a
lame --quiet -b 64 --resample 44.1 "$tmp/44100_2.wav" 44100_lame_cbr.mp3
lame --quiet -V 4 "$tmp/44100_2.wav" 44100_lame_vbr.mp3
lame --quiet -V 4 "$tmp/48000_2.wav" 48000_lame_vbr.mp3
lame --quiet -V 4 "$tmp/44100_1.wav" 44100_lame_mono.mp3
lame --quiet -b 64 --resample 44.1 -t "$tmp/44100_2.wav" 44100_untagged.mp3
ff -i "$tmp/44100_2.wav" -c:a libmp3lame -b:a 64k 44100_ffmpeg.mp3
ff -i "$tmp/44100_1.wav" -c:a libmp3lame -b:a 64k 44100_ffmpeg_mono.mp3
ff -i "$tmp/44100_1.wav" -i "$tmp/cover.png" -map 0 -map 1 -c:a libmp3lame -b:a 64k -id3v2_version 3 -metadata title="星軌" -metadata artist="Haruta" -disposition:v attached_pic tagged.mp3
ff -i "$tmp/44100_1.wav" -i "$tmp/cover.png" -map 0 -map 1 -c:a aac -b:a 64k -c:v copy -metadata title="星軌" -metadata artist="Haruta" -disposition:v attached_pic tagged.m4a
/bin/ls -l
