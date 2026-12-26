#!/usr/bin/env bash
# Copies the decoder half of libopus and libvorbis into ios/Packages/RubatoAudio/Sources/{COpus,CVorbis}, unmodified.
# Run again only to change a version; the copies are committed.
# Usage: bash tools/codecs/vendor.sh [folder with the archives]   (macOS, needs clang; downloads what is missing)
cd "$(dirname "$0")/../.." || exit 1
OPUS=1.6.1 VORBIS=1.3.7 OGG=1.3.6
work=${1:-$(mktemp -d)}
sources=$PWD/ios/Packages/RubatoAudio/Sources
mirror=https://ftp.osuosl.org/pub/xiph/releases

fetch() {
  [ -f "$work/${1##*/}" ] || curl -sSfL --retry 3 -o "$work/${1##*/}" "$mirror/$1" || exit 1
  echo "$2  $work/${1##*/}" | shasum -a 256 -c - || exit 1
}
fetch "opus/opus-$OPUS.tar.gz" 6ffcb593207be92584df15b32466ed64bbec99109f007c82205f0194572411a1
fetch "vorbis/libvorbis-$VORBIS.tar.xz" b33cc4934322bcbf6efcbacf49e3ca01aadbea4114ec9589d1b1e9d20f72954b
fetch "ogg/libogg-$OGG.tar.gz" 83e6704730683d004d20e21b8f7f55dcb3383cdf84c0daedf30bde175f774638
src=$(mktemp -d)
for archive in "$work"/opus-$OPUS.tar.gz "$work"/libvorbis-$VORBIS.tar.xz "$work"/libogg-$OGG.tar.gz; do tar xf "$archive" -C "$src" || exit 1; done

# What a program that only decodes links in.
celt=(bands celt celt_decoder celt_lpc cwrs entcode entdec entenc kiss_fft laplace mathops mdct modes pitch quant_bands rate vq)
silk=(CNG LPC_analysis_filter LPC_fit LPC_inv_pred_gain NLSF2A NLSF_decode NLSF_stabilize NLSF_unpack PLC bwexpander
  bwexpander_32 code_signs dec_API decode_core decode_frame decode_indices decode_parameters decode_pitch decode_pulses
  decoder_set_fs gain_quant init_decoder lin2log log2lin pitch_est_tables resampler resampler_private_AR2
  resampler_private_IIR_FIR resampler_private_down_FIR resampler_private_up2_HQ resampler_rom shell_coder sort stereo_MS_to_LR
  stereo_decode_pred sum_sqr_shift table_LSF_cos tables_LTP tables_NLSF_CB_NB_MB tables_NLSF_CB_WB tables_gain tables_other
  tables_pitch_lag tables_pulses_per_block)
opus=(extensions opus opus_decoder opus_multistream opus_multistream_decoder)
vorbis=(bitrate block codebook envelope floor0 floor1 info lpc lsp mapping0 mdct psy registry res0 sharedbook smallft synthesis window)

# copy <target> <root> <compiler flags> <file>...: the files and every header they include, relative to <root>.
copy() {
  local target=$1 root=$2 flags=$3 f; shift 3
  { printf '%s\n' "$@"; for f in "$@"; do (cd "$root" && clang -MM $flags "$f") || echo "FAILED $f" >&2; done | tr -s ' \\' '\n\n' | awk '/\.h$/'; } |
    sort -u | while read -r f; do mkdir -p "$target/$(dirname "$f")" && cp "$root/$f" "$target/$f"; done
}

mkdir -p "$sources"/{COpus,CVorbis}/include
rm -rf "$sources"/COpus/{celt,silk,src} "$sources"/COpus/include/opus*.h "$sources"/CVorbis/{lib,src} "$sources"/CVorbis/include/{ogg,vorbis}
copy "$sources/COpus" "$src/opus-$OPUS" "-DOPUS_BUILD -DVAR_ARRAYS -Iinclude -Icelt -Isilk -I." \
  $(printf 'celt/%s.c ' "${celt[@]}") $(printf 'silk/%s.c ' "${silk[@]}") $(printf 'src/%s.c ' "${opus[@]}")
mkdir -p "$src/xiph/include/ogg" "$src/xiph/lib"
cp -R "$src/libvorbis-$VORBIS/include/vorbis" "$src/xiph/include/"
cp "$src/libogg-$OGG/include/ogg/"{ogg,os_types}.h "$src/xiph/include/ogg/"
cp -R "$src/libvorbis-$VORBIS/lib/." "$src/xiph/lib/"
cp "$src/libogg-$OGG/src/"{bitwise.c,crctable.h} "$src/xiph/lib/"
cat >"$src/xiph/include/ogg/config_types.h" <<'H'
#include <stdint.h>
typedef int16_t ogg_int16_t;
typedef uint16_t ogg_uint16_t;
typedef int32_t ogg_int32_t;
typedef uint32_t ogg_uint32_t;
typedef int64_t ogg_int64_t;
typedef uint64_t ogg_uint64_t;
H
copy "$sources/CVorbis" "$src/xiph" "-Iinclude -Ilib" $(printf 'lib/%s.c ' "${vorbis[@]}") lib/bitwise.c

{ printf 'Opus %s\nhttps://opus-codec.org/\n\n' $OPUS; cat "$src/opus-$OPUS/COPYING"; } >ios/licenses/opus-LICENSE.txt
{ printf 'libvorbis %s and libogg %s\nhttps://xiph.org/vorbis/\n\n' $VORBIS $OGG; cat "$src/libvorbis-$VORBIS/COPYING"; } >ios/licenses/vorbis-LICENSE.txt
rm -rf "$src"
du -sh "$sources"/COpus "$sources"/CVorbis
