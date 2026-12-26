package com.ruru.rubato.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/** 結算與按鈕音效（D-28）：短音先解碼好放記憶體，跟著媒體音量。開關在 S9 */
object UiSound {
    var enabled = true

    private var pool: SoundPool? = null
    private var button = 0
    private var result = 0
    private val ready = HashSet<Int>()

    fun load(context: Context) {
        if (pool != null) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val created = SoundPool.Builder().setMaxStreams(2).setAudioAttributes(attributes).build()
        created.setOnLoadCompleteListener { _, id, status -> if (status == 0) ready += id }
        button = created.load(context, "ui-button")
        result = created.load(context, "ui-result")
        pool = created
    }

    fun button() = play(button)

    fun result() = play(result)

    private fun play(id: Int) {
        if (enabled && id in ready) pool?.play(id, 1f, 1f, 1, 0, 1f)
    }

    private fun SoundPool.load(context: Context, name: String): Int =
        context.assets.openFd("sounds/$name.wav").use { load(it, 1) }
}
