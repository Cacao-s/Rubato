package com.ruru.rubato.core.audio

/**
 * `AudioTrack` 的 frame 位置只有低 32 位有效，會繞回（`getPlaybackHeadPosition()`、`AudioTimestamp.framePosition`）。
 * 這裡把它還原成一直往上加的 Long。往回退超過半圈當成繞回；小幅往回退（抖動）照實回傳。
 */
class FrameUnwrapper(start: Long = 0) {
    private var last = start

    /** 最後一次還原出來的值（或 [reset] 設的起點） */
    val value: Long get() = last

    fun reset(start: Long = 0) {
        last = start
    }

    fun unwrap(raw: Long): Long {
        val low = raw and MASK
        val lastLow = last and MASK
        var high = last - lastLow
        val diff = low - lastLow
        if (diff < -HALF) {
            high += WRAP
        } else if (diff > HALF && high >= WRAP) {
            high -= WRAP
        }
        last = high + low
        return last
    }

    private companion object {
        const val WRAP = 1L shl 32
        const val HALF = 1L shl 31
        const val MASK = WRAP - 1
    }
}
