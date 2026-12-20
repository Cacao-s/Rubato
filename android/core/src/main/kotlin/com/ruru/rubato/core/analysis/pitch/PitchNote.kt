package com.ruru.rubato.core.analysis.pitch

/**
 * Basic Pitch 抓到的一個音符（D-42、D-43）。
 * 時間從分析用 PCM 的第一個 frame 算起，單位毫秒；換成歌曲時間要加 DecodedPcm.startUs。
 */
data class PitchNote(
    val startMs: Int,
    val endMs: Int,
    val midi: Int,
    val amplitude: Float,
)
