package com.ruru.rubato.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.ruru.rubato.core.audio.BufferSizeTuner
import com.ruru.rubato.core.audio.HitMixer
import com.ruru.rubato.core.audio.HitSound
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.core.audio.hitSoundAudible

/**
 * 打擊音效（D-34）：一條低延遲 `AudioTrack`（`PERFORMANCE_MODE_LOW_LATENCY`、輸出端取樣率），
 * 遊玩中一直寫（沒聲音寫靜音，避開暖機延遲），按下時把音效混進下一批。
 *
 * - 按到節奏點的當下呼叫 [hit]（UQ-22），任何執行緒都可以，同時多個會疊在一起。
 * - 設定「打擊音效」→ [enabled]，「接藍牙耳機時也響」→ [playOnBluetooth]；[output] 由上層依目前輸出裝置設定。
 * - 一直輸出耗電：暫停、切到背景時 [stop]（D-34、D-37）。
 */
class HitSoundPlayer(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)

    /** 輸出端的取樣率；低延遲模式要求和它一樣（D-34） */
    val sampleRate: Int = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
        ?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_SAMPLE_RATE

    private val burstFrames: Int = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
        ?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_BURST_FRAMES

    private val mixer = HitMixer()
    private val threadLock = Any()
    private var thread: Thread? = null

    @Volatile
    private var running = false

    /** 主題的打擊音效，必須是 [sampleRate]；主題素材還沒好之前用程式產生的短音。 */
    @Volatile
    var sound: HitSound = HitSound.click(sampleRate)
        set(value) {
            require(value.sampleRate == sampleRate) { "hit sound must be ${sampleRate} Hz, was ${value.sampleRate}" }
            field = value
        }

    @Volatile
    var enabled: Boolean = true

    @Volatile
    var playOnBluetooth: Boolean = false

    @Volatile
    var output: OutputKind? = null

    /** 系統有沒有給低延遲路徑（只是請求，系統可以拒絕）；開始播之後才知道，給量測和除錯用。 */
    @Volatile
    var grantedLowLatency: Boolean = false
        private set

    /**
     * 試玩原型的量測：現在寫進去的一個 frame，大約再過幾毫秒從輸出端出來（`getTimestamp` 推算，
     * 只含系統知道的延遲，藍牙耳機內部的算不到）。還沒量到是 null。
     */
    @Volatile
    var outputLatencyMs: Double? = null
        private set

    /** 目前的緩衝大小（frame），給量測用 */
    @Volatile
    var bufferFrames: Int = 0
        private set

    /** 每批混音幾個 frame（輸出端的 burst） */
    val framesPerBurst: Int get() = burstFrames

    val isAudible: Boolean get() = hitSoundAudible(enabled, playOnBluetooth, output)

    /** 載入主題音效（D-25）：解碼後轉成輸出端的取樣率放記憶體。 */
    fun loadSound(decoder: AudioFileDecoder, source: AudioSource, maxDurationUs: Long = MAX_SOUND_US) {
        val pcm = decoder.decode(source, 0, maxDurationUs)
        val samples = ShortArray(pcm.frameCount * 2)
        pcm.samples.duplicate().get(samples)
        sound = HitSound.fromPcm16(samples, 2, pcm.sampleRate, sampleRate)
    }

    /** 響一次。沒在跑、設定關掉、接藍牙又沒開「也響」時什麼都不做。 */
    fun hit(gain: Float = 1f) {
        if (running && isAudible) mixer.trigger(sound, gain)
    }

    fun start() {
        synchronized(threadLock) {
            if (running) return
            running = true
            thread = Thread(::runWriter, "rubato-hits").apply { start() }
        }
    }

    fun stop() {
        synchronized(threadLock) {
            running = false
            thread?.join(STOP_TIMEOUT_MS)
            thread = null
        }
        mixer.clear()
    }

    fun release() = stop()

    private fun runWriter() {
        raiseThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val track = try {
            buildTrack()
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot create hit sound AudioTrack", e)
            running = false
            return
        }
        try {
            grantedLowLatency = track.performanceMode == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
            val capacity = track.bufferCapacityInFrames
            val tuner = BufferSizeTuner(
                initialFrames = INITIAL_BURSTS * burstFrames,
                minFrames = minOf(MIN_BURSTS * burstFrames, capacity),
                maxFrames = capacity,
                stepFrames = burstFrames,
                allowDecrease = true,
            )
            track.bufferSizeInFrames = tuner.sizeFrames
            bufferFrames = tuner.sizeFrames
            val chunk = ShortArray(burstFrames * 2)
            val timestamp = AudioTimestamp()
            var framesWritten = 0L
            var prefilled: Int
            do {
                prefilled = track.write(chunk, 0, chunk.size, AudioTrack.WRITE_NON_BLOCKING)
                if (prefilled > 0) framesWritten += prefilled / 2
            } while (prefilled == chunk.size)
            track.play()
            var nextTuneAt = System.nanoTime() + TUNE_INTERVAL_NANOS
            while (running) {
                mixer.mix(chunk, burstFrames)
                val written = track.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING)
                if (written < 0) {
                    Log.w(TAG, "hit sound AudioTrack write failed: $written")
                    running = false
                    break
                }
                framesWritten += written / 2
                val now = System.nanoTime()
                if (now >= nextTuneAt) {
                    nextTuneAt = now + TUNE_INTERVAL_NANOS
                    tuner.onCheck(track.underrunCount)?.let { track.bufferSizeInFrames = it }
                    bufferFrames = track.bufferSizeInFrames
                    if (track.getTimestamp(timestamp)) {
                        val aheadNanos = (framesWritten - timestamp.framePosition) * 1_000_000_000.0 / sampleRate
                        outputLatencyMs = (aheadNanos - (now - timestamp.nanoTime)) / 1_000_000.0
                    }
                }
            }
        } finally {
            try {
                track.pause()
                track.flush()
            } catch (_: IllegalStateException) {
            }
            track.release()
        }
    }

    private fun buildTrack(): AudioTrack {
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(GameAudioAttributes.hitSound)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(maxOf(minBytes, CAPACITY_BURSTS * burstFrames * BYTES_PER_FRAME))
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IllegalStateException("hit sound AudioTrack not initialized")
        }
        return track
    }

    private companion object {
        const val TAG = "HitSoundPlayer"
        const val DEFAULT_SAMPLE_RATE = 48_000
        const val DEFAULT_BURST_FRAMES = 192
        const val INITIAL_BURSTS = 4
        const val MIN_BURSTS = 2
        const val CAPACITY_BURSTS = 8
        const val BYTES_PER_FRAME = 4
        const val TUNE_INTERVAL_NANOS = 100_000_000L
        const val STOP_TIMEOUT_MS = 500L
        const val MAX_SOUND_US = 2_000_000L
    }
}
