package com.ruru.rubato.core.audio

private val LEFT = 1f to 0f
private val RIGHT = 0f to 1f
private val CENTER = 0.707107f to 0.707107f
private val SIDE_LEFT = 0.866025f to 0.5f
private val SIDE_RIGHT = 0.5f to 0.866025f
private val BACK = 0.612372f to 0.612372f

/** Which speaker each of 3 to 8 interleaved channels belongs to. The low-frequency channel counts as a center. */
enum class ChannelOrder(vararg layouts: List<Pair<Float, Float>>) {
    /** WAV files and most Android decoders. */
    WAVE(
        listOf(LEFT, RIGHT, CENTER),
        listOf(LEFT, RIGHT, SIDE_LEFT, SIDE_RIGHT),
        listOf(LEFT, RIGHT, CENTER, SIDE_LEFT, SIDE_RIGHT),
        listOf(LEFT, RIGHT, CENTER, CENTER, SIDE_LEFT, SIDE_RIGHT),
        listOf(LEFT, RIGHT, CENTER, CENTER, BACK, SIDE_LEFT, SIDE_RIGHT),
        listOf(LEFT, RIGHT, CENTER, CENTER, SIDE_LEFT, SIDE_RIGHT, SIDE_LEFT, SIDE_RIGHT),
    ),
    VORBIS(
        listOf(LEFT, CENTER, RIGHT),
        listOf(LEFT, RIGHT, SIDE_LEFT, SIDE_RIGHT),
        listOf(LEFT, CENTER, RIGHT, SIDE_LEFT, SIDE_RIGHT),
        listOf(LEFT, CENTER, RIGHT, SIDE_LEFT, SIDE_RIGHT, CENTER),
        listOf(LEFT, CENTER, RIGHT, SIDE_LEFT, SIDE_RIGHT, BACK, CENTER),
        listOf(LEFT, CENTER, RIGHT, SIDE_LEFT, SIDE_RIGHT, SIDE_LEFT, SIDE_RIGHT, CENTER),
    ),
    ALAC(
        listOf(CENTER, LEFT, RIGHT),
        listOf(CENTER, LEFT, RIGHT, BACK),
        listOf(CENTER, LEFT, RIGHT, SIDE_LEFT, SIDE_RIGHT),
        listOf(CENTER, LEFT, RIGHT, SIDE_LEFT, SIDE_RIGHT, CENTER),
        listOf(CENTER, LEFT, RIGHT, SIDE_LEFT, SIDE_RIGHT, BACK, CENTER),
        listOf(CENTER, SIDE_LEFT, SIDE_RIGHT, LEFT, RIGHT, SIDE_LEFT, SIDE_RIGHT, CENTER),
    );

    private val layouts = layouts.toList()

    /** Left and right weight of every channel: RFC 7845 section 5.1.1.5, twice as loud from 5 channels up, as on iOS. */
    internal fun weights(channelCount: Int): FloatArray {
        val layout = layouts[channelCount - 3]
        val scale = (if (channelCount > 4) 2 else 1) / layout.fold(0f) { sum, weight -> sum + weight.first }
        return FloatArray(channelCount * 2) { (if (it % 2 == 0) layout[it / 2].first else layout[it / 2].second) * scale }
    }
}
