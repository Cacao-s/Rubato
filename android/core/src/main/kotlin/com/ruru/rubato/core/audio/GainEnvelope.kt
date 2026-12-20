package com.ruru.rubato.core.audio

import kotlin.math.roundToInt

/**
 * 音量包絡：用歌的時間定幾個點，中間直線內插，第一點之前、最後一點之後維持端點的值。
 * 用在 S5 的前導淡入、範圍結束後淡出 1 秒（design S5〈狀態〉）。
 */
class GainEnvelope(points: List<Point>) {

    data class Point(val songUs: Long, val gain: Float)

    private val points = points.sortedBy { it.songUs }

    fun gainAt(songUs: Long): Float {
        if (points.isEmpty()) return 1f
        val first = points.first()
        if (songUs <= first.songUs) return first.gain
        val last = points.last()
        if (songUs >= last.songUs) return last.gain
        val i = points.indexOfFirst { it.songUs > songUs }
        val a = points[i - 1]
        val b = points[i]
        val t = (songUs - a.songUs).toFloat() / (b.songUs - a.songUs)
        return a.gain + (b.gain - a.gain) * t
    }

    /** 套到一批左右交錯的 16-bit 樣本上；第一個 frame 是歌的第 [firstSongFrame] 個 frame。 */
    fun apply(samples: ShortArray, frames: Int, firstSongFrame: Long, sampleRate: Int) {
        if (points.isEmpty()) return
        val startUs = framesToUs(firstSongFrame, sampleRate)
        val endUs = framesToUs(firstSongFrame + frames, sampleRate)
        if (isUnity(startUs, endUs)) return
        for (f in 0 until frames) {
            val gain = gainAt(framesToUs(firstSongFrame + f, sampleRate))
            val i = f * 2
            samples[i] = scale(samples[i], gain)
            samples[i + 1] = scale(samples[i + 1], gain)
        }
    }

    private fun isUnity(startUs: Long, endUs: Long): Boolean =
        gainAt(startUs) == 1f && gainAt(endUs) == 1f && points.none { it.songUs in startUs..endUs && it.gain != 1f }

    private fun scale(sample: Short, gain: Float): Short =
        (sample * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

    companion object {
        val NONE = GainEnvelope(emptyList())

        /** 從 [inStartUs] 到 [inEndUs] 淡入，從 [outStartUs] 到 [outEndUs] 淡出。 */
        fun fadeInOut(inStartUs: Long, inEndUs: Long, outStartUs: Long, outEndUs: Long): GainEnvelope {
            require(inStartUs <= inEndUs && inEndUs <= outStartUs && outStartUs <= outEndUs) {
                "fade points out of order"
            }
            return GainEnvelope(
                listOf(
                    Point(inStartUs, 0f),
                    Point(inEndUs, 1f),
                    Point(outStartUs, 1f),
                    Point(outEndUs, 0f),
                ),
            )
        }
    }
}
