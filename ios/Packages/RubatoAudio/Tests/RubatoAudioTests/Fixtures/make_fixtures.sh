#!/opt/homebrew/bin/bash
# Rebuilds the encoded pulse files that DecoderTests measures.
# Usage: /opt/homebrew/bin/bash make_fixtures.sh
# Needs: python3, afconvert (macOS), lame, ffmpeg with libopus and libvpx, uv (libsndfile writes the Vorbis files, mutagen the covers).
# In the surround files the first pulse is only in the right front channel, the second only in the center.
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
wav(f'{sys.argv[1]}/96000_2.wav', 96000, 2)
def surround(path, rate):
    frames = [[0] * 6 for _ in range(rate * 2)]
    for center, channel in ((rate // 2, 1), (rate + rate // 2 + 123, 2)):
        for k in range(-24, 25):
            frames[center + k][channel] = int(26000 * 0.5 * (1 + math.cos(math.pi * k / 25)) * math.cos(2 * math.pi * k * 2500 / rate))
    body = b''.join(struct.pack('<6h', *f) for f in frames)
    open(path, 'wb').write(b'RIFF' + struct.pack('<I', 36 + len(body)) + b'WAVEfmt ' + struct.pack('<IHHIIHH', 16, 1, 6, rate, rate * 12, 12, 16) + b'data' + struct.pack('<I', len(body)) + body)
surround(f'{sys.argv[1]}/48000_6.wav', 48000)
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
tags=(-metadata title="星軌" -metadata artist="Haruta")
ff -i "$tmp/44100_2.wav" -c:a flac 44100.flac
ff -i "$tmp/96000_2.wav" -c:a flac -sample_fmt s32 96000_24.flac
ff -i "$tmp/44100_1.wav" -i "$tmp/cover.png" -map 0 -map 1 -c:a flac -c:v copy "${tags[@]}" -disposition:v attached_pic tagged.flac
ff -i "$tmp/48000_2.wav" -c:a libopus -b:a 96k 48000.opus
ff -i "$tmp/48000_1.wav" -c:a libopus -b:a 48k -frame_duration 60 48000_60ms_mono.opus
ff -i "$tmp/48000_2.wav" -c:a libopus -b:a 96k "${tags[@]}" 48000_tagged.webm
ff -f lavfi -i testsrc=d=2:s=64x48:r=5 -i "$tmp/48000_2.wav" -c:v libvpx -b:v 20k -c:a libopus -b:a 96k 48000_video.webm
long=(-f lavfi -i testsrc=d=3:s=64x48:r=5 -i "$tmp/48000_2.wav")
ff "${long[@]}" -c:v libx264 -pix_fmt yuv420p -b:v 20k -c:a aac -b:a 128k 48000_long_video.mp4
ff "${long[@]}" -c:v libvpx -b:v 20k -c:a libopus -b:a 96k 48000_long_video.webm
ff -i "$tmp/48000_2.wav" -c:a libopus -b:a 96k -live 1 48000_live.webm
for kind in flac:flac libopus:opus libopus:webm; do ff -i "$tmp/48000_6.wav" -c:a "${kind%:*}" 48000_surround."${kind#*:}"; done
ff -i "$tmp/48000_6.wav" -c:a aac -b:a 256k 48000_surround.m4a
uv run -q --with soundfile --with mutagen python -I - "$tmp" <<'PY'
import base64, shutil, sys
import mutagen.flac, mutagen.oggopus, mutagen.oggvorbis, soundfile
tmp = sys.argv[1]
for source, name in (('44100_2', '44100'), ('48000_1', '48000_mono'), ('48000_6', '48000_surround')):
    data, rate = soundfile.read(f'{tmp}/{source}.wav')
    if source == '48000_6': data = data[:, [0, 2, 1, 4, 5, 3]]
    soundfile.write(f'{name}.ogg', data, rate, format='OGG', subtype='VORBIS')
picture = mutagen.flac.Picture()
picture.type, picture.mime, picture.data = 3, 'image/png', open(f'{tmp}/cover.png', 'rb').read()
for source, name, kind in (('44100.ogg', 'tagged.ogg', mutagen.oggvorbis.OggVorbis), ('48000.opus', 'tagged.opus', mutagen.oggopus.OggOpus)):
    shutil.copy(source, name)
    file = kind(name)
    file['title'], file['artist'] = '星軌', 'Haruta'
    file['metadata_block_picture'] = base64.b64encode(picture.write()).decode()
    file.save()
PY
ff -i 44100.ogg -c copy 44100_vorbis.webm
/bin/ls -l
