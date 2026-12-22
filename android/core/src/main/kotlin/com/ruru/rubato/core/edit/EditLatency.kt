package com.ruru.rubato.core.edit

import com.ruru.rubato.core.audio.SongClock

/**
 * 邊播邊改時，按下去那一刻記成歌的哪個時間（design S8〈增加模式：三種手勢〉、data-model〈延遲校正怎麼套用〉）。
 * 和遊玩判定一樣扣目前輸出裝置的校正值，但慢速播放（D-35）時不能直接在歌的時間上減：延遲是真實時間，
 * 所以先把問時鐘的系統時間往前挪 [compensationMs]，再讓時鐘（含慢速對照表）換成歌的時間，0.5× 時就自然只扣一半。
 */
object EditLatency {
    fun songUsAt(clock: SongClock, pressNanos: Long, compensationMs: Int): Long =
        clock.songTimeAt(pressNanos - compensationMs * 1_000_000L)
}
