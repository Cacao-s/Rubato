package com.ruru.rubato.core.analysis.voice

/**
 * YAMNet 判斷的一段有沒有人聲（D-56）。
 * 時間從分析用 PCM 的第一個 frame 算起，單位毫秒。
 */
data class VoiceSegment(
    val startMs: Int,
    val endMs: Int,
    val vocal: Boolean,
    val confidence: Float,
)
