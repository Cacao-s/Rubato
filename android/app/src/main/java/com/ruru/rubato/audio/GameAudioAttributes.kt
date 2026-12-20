package com.ruru.rubato.audio

import android.media.AudioAttributes

/**
 * 音訊屬性：遊戲要宣告 `USAGE_GAME`，系統才會套用對的路由、音量和延遲設定（D-32）。
 * 音訊焦點用和音樂相同的屬性（D-37）。
 */
internal object GameAudioAttributes {
    val music: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    val hitSound: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
}

/** 設定執行緒優先權；系統不准時照原本的跑。 */
internal fun raiseThreadPriority(priority: Int) {
    try {
        android.os.Process.setThreadPriority(priority)
    } catch (_: SecurityException) {
    } catch (_: IllegalArgumentException) {
    }
}
