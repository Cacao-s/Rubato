package com.ruru.rubato.settings

import android.content.Context
import com.ruru.rubato.audio.AudioInterruptionMonitor
import com.ruru.rubato.audio.MusicPlayer
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.allocateDirectShorts
import com.ruru.rubato.core.calibration.CalibrationTrack

/**
 * 一次延遲校正的節拍播放（D-36）：節拍聲走和遊玩同一條音樂 `AudioTrack`（D-32），
 * 用同一個時鐘把觸控時間換成歌的時間。拔耳機、換裝置、失去音訊焦點都通知上層，由上層放棄這次量測。
 * 建立、[start]、[release] 都在主執行緒；[songTimeMs] 任何執行緒都可以呼叫。
 */
class CalibrationRun(
    context: Context,
    private val onInterrupted: (AudioInterruptionMonitor.Reason) -> Unit,
) {
    private val appContext = context.applicationContext
    private val monitor = AudioInterruptionMonitor(appContext, OutputDeviceTracker(appContext)) { onInterrupted(it.reason) }
    private var player: MusicPlayer? = null

    /** 開始播的時候聲音出去的裝置；校正值存給它（D-63） */
    var device: OutputDevice? = null
        private set

    /** 時鐘鎖定了沒；鎖定前的觸控不算（D-33） */
    val isClockLocked: Boolean get() = player?.isClockLocked == true

    /** 拿不到音訊焦點（例如通話中）回 false */
    fun start(): Boolean {
        monitor.start()
        device = monitor.currentOutput
        if (!monitor.requestFocus()) {
            monitor.stop()
            return false
        }
        val sampleRate = SAMPLE_RATE
        val samples = CalibrationTrack.render(sampleRate)
        val buffer = allocateDirectShorts(samples.size)
        buffer.put(samples).flip()
        val pcm = DecodedPcm(sampleRate = sampleRate, startFrame = 0, samples = buffer)
        player = MusicPlayer(pcm).also { it.playFrom(0) }
        return true
    }

    /** 這個系統時間（`System.nanoTime` 時間軸）對應到聽到的歌的第幾毫秒 */
    fun songTimeMs(nanoTime: Long): Double = (player?.songTimeAt(nanoTime) ?: 0L) / 1000.0

    fun release() {
        player?.pause()
        player?.release()
        player = null
        monitor.abandonFocus()
        monitor.stop()
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
    }
}
