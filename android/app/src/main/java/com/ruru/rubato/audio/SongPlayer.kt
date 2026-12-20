package com.ruru.rubato.audio

import com.ruru.rubato.core.audio.ClockSnapshot
import com.ruru.rubato.core.audio.SongClock

/**
 * 播歌兼時鐘：遊玩、試玩、修改關卡都用這一個介面（D-32、D-33）。
 * 時間都是「歌的微秒」，0 點照 D-30；可以是負的（0 點之前播靜音）。
 */
interface SongPlayer : SongClock {
    /**
     * 有沒有真的出聲。false（找不到音樂，WD-05）時時鐘是系統時鐘，
     * 判定不扣輸出裝置的校正值，改扣固定的觸控補償（F8、data-model M-27）。
     */
    val hasAudio: Boolean

    /** 上層要求的狀態：[playFrom] 之後是 true，[pause] 之後是 false。 */
    val isPlaying: Boolean

    /** 時鐘鎖定了沒；鎖定前 [songTimeAt] 停在起點，節奏點不動（D-33）。 */
    val isClockLocked: Boolean

    /** 從這個時間開始播。開始、繼續（倒回 T_pre 重播，design S6）、拖時間軸、試玩一小段都用這個（D-33）。 */
    fun playFrom(songUs: Long)

    /** 暫停，時鐘停在這一刻聽到的位置。 */
    fun pause()

    fun release()
}

/** 找不到音樂（WD-05）：沒有聲音，照系統時鐘推算（D-33 方案 3）。 */
class SilentSongPlayer(private val nanoClock: () -> Long = System::nanoTime) : SongPlayer {
    @Volatile
    private var clock = ClockSnapshot.frozen(0)

    override val hasAudio: Boolean get() = false
    override val isPlaying: Boolean get() = clock.running
    override val isClockLocked: Boolean get() = clock.running

    override fun songTimeAt(nanoTime: Long): Long = clock.songTimeAt(nanoTime)

    override fun playFrom(songUs: Long) {
        clock = ClockSnapshot.running(nanoClock(), songUs)
    }

    override fun pause() {
        clock = ClockSnapshot.frozen(clock.songTimeAt(nanoClock()))
    }

    override fun release() = pause()
}
