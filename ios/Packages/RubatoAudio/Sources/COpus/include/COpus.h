#include "opus_multistream.h"

/// Swift cannot call the variadic opus_multistream_decoder_ctl.
static inline int rubato_opus_set_gain(OpusMSDecoder *decoder, int gain) { return opus_multistream_decoder_ctl(decoder, OPUS_SET_GAIN(gain)); }
