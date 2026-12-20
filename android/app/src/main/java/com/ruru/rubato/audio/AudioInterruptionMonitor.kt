package com.ruru.rubato.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import com.ruru.rubato.core.audio.OutputDevice

/**
 * 中斷（D-37）：一律通知上層自動暫停，焦點回來也不自動繼續。
 * - 失去音訊焦點（`AUDIOFOCUS_LOSS`、`AUDIOFOCUS_LOSS_TRANSIENT`）；可降音量的短暫中斷交給系統降音量。
 * - 拔耳機、藍牙斷線（`ACTION_AUDIO_BECOMING_NOISY`）。
 * - 輸出裝置改變（`AudioDeviceCallback`），校正值要跟著換（D-63）。
 * - 切到背景（[onHostPaused]）、遊玩區的 Surface 被銷毀（[onSurfaceDestroyed]、[watchSurface]）。
 *
 * 所有通知都在主執行緒送出。
 */
class AudioInterruptionMonitor(
    context: Context,
    private val outputs: OutputDeviceTracker,
    private val listener: (Interruption) -> Unit,
) {
    enum class Reason {
        /** 別的 App 拿走焦點（開始播音樂） */
        FOCUS_LOSS,

        /** 暫時失去焦點（來電、導航語音） */
        FOCUS_LOSS_TRANSIENT,

        /** 耳機拔掉、藍牙斷線，聲音要改從喇叭出 */
        BECOMING_NOISY,

        /** 輸出裝置換了 */
        OUTPUT_CHANGED,

        /** 切到背景 */
        HOST_PAUSED,

        /** 遊玩區的 Surface 被銷毀 */
        SURFACE_DESTROYED,
    }

    /** [output]：通知當下的輸出裝置，上層用它換校正值、顯示暫停原因（design S6）。 */
    data class Interruption(val reason: Reason, val output: OutputDevice?)

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var focusRequest: AudioFocusRequest? = null
    private var started = false

    /** 最後一次看到的輸出裝置 */
    var currentOutput: OutputDevice? = null
        private set

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> notify(Reason.FOCUS_LOSS)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> notify(Reason.FOCUS_LOSS_TRANSIENT)
            else -> Unit
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) notify(Reason.BECOMING_NOISY)
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = checkOutput()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = checkOutput()
    }

    /** 開始監看（進遊玩、試玩、修改關卡時）。在主執行緒呼叫。 */
    fun start() {
        if (started) return
        started = true
        currentOutput = outputs.current()
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(noisyReceiver, filter)
        }
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
    }

    fun stop() {
        if (!started) return
        started = false
        appContext.unregisterReceiver(noisyReceiver)
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        abandonFocus()
    }

    /** 開始播之前要焦點（D-37）；拿不到（例如通話中）回 false，不要開始。 */
    fun requestFocus(): Boolean {
        val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(GameAudioAttributes.music)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusListener, handler)
            .build()
            .also { focusRequest = it }
        return audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
    }

    /** Activity 的 `onPause` 呼叫。 */
    fun onHostPaused() = notify(Reason.HOST_PAUSED)

    /** 遊玩區的 Surface 被銷毀時呼叫；或用 [watchSurface] 自動接上。 */
    fun onSurfaceDestroyed() = notify(Reason.SURFACE_DESTROYED)

    /** 在遊玩區的 `SurfaceHolder` 多掛一個 callback，Surface 被銷毀就通知。 */
    fun watchSurface(holder: SurfaceHolder) {
        holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) = onSurfaceDestroyed()
        })
    }

    private fun checkOutput() {
        val now = outputs.current()
        if (now == currentOutput) return
        currentOutput = now
        notify(Reason.OUTPUT_CHANGED)
    }

    private fun notify(reason: Reason) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener(Interruption(reason, currentOutput))
        } else {
            handler.post { listener(Interruption(reason, currentOutput)) }
        }
    }
}
