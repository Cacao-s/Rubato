#!/opt/homebrew/bin/bash
# Rebuilds the Apple Lossless files AlacDecoderTest reads, and prints the SHA-256 of the samples each one holds.
# Usage: /opt/homebrew/bin/bash make_fixtures.sh
# Needs: python3, afconvert (macOS), ffmpeg. "apple" files come from afconvert, "ffmpeg" ones from ffmpeg.
# The samples are little-endian, 16 bits as they are and 20, 24 or 32 bits in 4 bytes, channels in the order of the ALAC file.
set -u
cd "$(dirname "$0")" || exit 1
tmp="$(mktemp -d)"
trap '/bin/rm -rf "$tmp"' EXIT
demo=../../../../../app/src/main/assets/demo/demo-song.mp3
ff() { ffmpeg -nostdin -v error -y "$@"; }
ff -ss 45 -i "$demo" -t 0.2 -c:a pcm_s16le "$tmp/music16.wav"
ff -ss 45 -i "$demo" -t 0.2 -af volume=0.7 -c:a pcm_s24le "$tmp/music24.wav"
ff -ss 45 -i "$demo" -t 0.2 -af volume=0.7 -ar 96000 -c:a pcm_s24le "$tmp/high24.wav"
ff -ss 45 -i "$demo" -t 0.2 -af volume=0.7 -c:a pcm_s32le "$tmp/music32.wav"
ff -ss 45 -i "$demo" -t 0.2 -ac 1 -c:a pcm_s16le "$tmp/mono16.wav"
ff -ss 45 -i "$demo" -t 0.2 -af "pan=5.1|FL=FL|FR=FR|FC=0.5*FL+0.5*FR|LFE=0.1*FL|BL=0.3*FR|BR=0.3*FL" -c:a pcm_s16le "$tmp/surround16.wav"
python3 -I - "$tmp" <<'PY'
import random, struct, sys, wave
rnd = random.Random(20261226)
for name, width in (('noise16', 2), ('noise24', 3)):
    with wave.open(f'{sys.argv[1]}/{name}.wav', 'wb') as out:
        out.setnchannels(2); out.setsampwidth(width); out.setframerate(44100)
        frames = 6000
        quiet = lambda i: 2000 <= i // 2 < 3000
        out.writeframes(b''.join((0 if quiet(i) else rnd.getrandbits(8 * width)).to_bytes(width, 'little') for i in range(frames * 2)))
PY
for name in music16 music24 music32 high24 mono16 surround16 noise16 noise24; do
  afconvert -f m4af -d alac "$tmp/$name.wav" "apple_$name.m4a"
done
for name in music16 music24 mono16 surround16 noise16; do ff -i "$tmp/$name.wav" -c:a alac "ffmpeg_$name.m4a"; done
afconvert -f m4af -d alac/2 "$tmp/music24.wav" apple_music20.m4a
python3 -I - "$tmp" <<'PY'
import glob, hashlib, os, struct, subprocess, sys
for path in sorted(glob.glob('*.m4a')):
    name = path[:-4].split('_', 1)[1]
    wide = '16' not in name
    raw = subprocess.run(['ffmpeg', '-nostdin', '-v', 'error', '-i', path, '-f', 's32le' if wide else 's16le', '-c:a', 'pcm_s32le' if wide else 'pcm_s16le', '-'], capture_output=True, check=True).stdout
    source = 'music24' if name == 'music20' else name
    if name != 'music20':
        want = subprocess.run(['ffmpeg', '-nostdin', '-v', 'error', '-i', f'{sys.argv[1]}/{source}.wav', '-f', 's32le' if wide else 's16le', '-'], capture_output=True, check=True).stdout
        assert raw == want, path
    code = 'i' if wide else 'h'
    samples = list(struct.unpack(f'<{len(raw) // struct.calcsize(code)}{code}', raw))
    if wide:
        samples = [value >> 32 - int(name[-2:]) for value in samples]
    if name.startswith('surround'):
        samples = [samples[at + c] for at in range(0, len(samples), 6) for c in (2, 0, 1, 4, 5, 3)]
    data = struct.pack(f'<{len(samples)}{code}', *samples)
    print(f'"{path}" to "{hashlib.sha256(data).hexdigest()}", // {len(samples)} samples, {os.path.getsize(path)} bytes')
PY
