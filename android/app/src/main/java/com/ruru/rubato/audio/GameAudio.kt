package com.ruru.rubato.audio

import android.content.Context
import android.view.SurfaceHolder
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.GainEnvelope
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.core.audio.SongClock

/**
 * 遊玩畫面（S5）、試玩用的音訊入口：音樂＋時鐘、打擊音效、中斷監看包在一起。
 *
 * - [pcm] 是 null 代表找不到音樂（WD-05）：沒有聲音，時鐘改用系統時鐘（D-33）。
 * - 被系統打斷（D-37）時自己先暫停音樂和打擊音效，再呼叫 [onInterrupted]；不自動繼續。
 * - 建立、[release] 和中斷通知都在主執行緒；[songTimeAt]、[hit] 任何執行緒都可以呼叫。
 */
class GameAudio(
    context: Context,
    pcm: DecodedPcm?,
    envelope: GainEnvelope = GainEnvelope.NONE,
    private val onInterrupted: (AudioInterruptionMonitor.Interruption) -> Unit,
) : SongClock {
    private val appContext = context.applicationContext
    private val outputs = OutputDeviceTracker(appContext)

    val player: SongPlayer = if (pcm != null) MusicPlayer(
            pcm,
            envelope,
            if (outputs.current()?.kind == OutputKind.BLUETOOTH) MusicPlayer.BLUETOOTH_BUFFER_MS else MusicPlayer.INITIAL_BUFFER_MS,
        ) else SilentSongPlayer()
    val hitSounds = HitSoundPlayer(appContext)
    private val monitor = AudioInterruptionMonitor(appContext, outputs, ::handleInterruption)

    init {
        monitor.start()
        hitSounds.output = monitor.currentOutput?.kind
    }

    /** 有沒有音樂；false 時判定不扣裝置的校正值（M-27）。 */
    val hasMusic: Boolean get() = player.hasAudio

    /** 目前的輸出裝置（S14 顯示、校正值的鍵，D-63）。 */
    val outputDevice: OutputDevice? get() = monitor.currentOutput

    val isPlaying: Boolean get() = player.isPlaying

    /** 時鐘鎖定前節奏點不要動（D-33）。 */
    val isClockLocked: Boolean get() = player.isClockLocked

    override fun songTimeAt(nanoTime: Long): Long = player.songTimeAt(nanoTime)

    /**
     * 從歌的 [songUs] 開始播：開場從「範圍開始 − T_pre − 1 秒」、繼續時倒回 T_pre（design S5、S6）。
     * 拿不到音訊焦點（例如通話中）回 false，不會開始。
     */
    fun playFrom(songUs: Long): Boolean {
        if (!monitor.requestFocus()) return false
        hitSounds.output = monitor.currentOutput?.kind
        hitSounds.start()
        player.playFrom(songUs)
        return true
    }

    fun pause() {
        player.pause()
        hitSounds.stop()
    }

    /** 按到節奏點的當下呼叫（UQ-22）。 */
    fun hit(gain: Float = 1f) = hitSounds.hit(gain)

    /** Activity 的 `onPause` 呼叫（切到背景就暫停，D-37）。 */
    fun onHostPaused() = monitor.onHostPaused()

    /** 遊玩區的 `SurfaceHolder`；Surface 被銷毀就暫停（D-37）。 */
    fun watchSurface(holder: SurfaceHolder) = monitor.watchSurface(holder)

    fun release() {
        monitor.stop()
        hitSounds.release()
        player.release()
    }

    private fun handleInterruption(interruption: AudioInterruptionMonitor.Interruption) {
        hitSounds.output = interruption.output?.kind
        if (player.isPlaying) pause()
        onInterrupted(interruption)
    }
}
