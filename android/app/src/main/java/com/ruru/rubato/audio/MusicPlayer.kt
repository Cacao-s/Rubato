package com.ruru.rubato.audio

import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.ruru.rubato.core.audio.AudioClockModel
import com.ruru.rubato.core.audio.BufferSizeTuner
import com.ruru.rubato.core.audio.ClockSnapshot
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.GainEnvelope
import com.ruru.rubato.audio.sonic.Sonic
import com.ruru.rubato.core.audio.PcmReader
import com.ruru.rubato.core.audio.SpeedMap
import com.ruru.rubato.core.audio.framesToUs
import com.ruru.rubato.core.audio.usToFrames
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue

/**
 * 音樂播放（D-32）：一般模式的 `AudioTrack`（`MODE_STREAM`、`PERFORMANCE_MODE_NONE`、`USAGE_GAME`），
 * 自己的執行緒寫入 PCM；同一個執行緒輪詢 `getTimestamp()` 更新時間模型（D-33）。
 *
 * - 播放、暫停、繼續、倒回重播、拖時間軸都當成「從某個位置重新開始」：`pause()`＋`flush()`，從新位置寫（D-33）。
 * - 0 點之前、解碼範圍之外寫靜音；播完範圍也繼續寫靜音，時鐘照樣走，由上層決定何時停。
 * - 緩衝從 100 ms 起，有爆音才往上加（D-32）。
 * - `AudioTrack` 建不起來時改用系統時鐘，[hasAudio] 變成 false。
 *
 * 控制方法可以從任何執行緒呼叫；[songTimeAt] 不用鎖，畫面和觸控執行緒直接問。
 */
class MusicPlayer(
    private val pcm: DecodedPcm,
    private val envelope: GainEnvelope = GainEnvelope.NONE,
    /** 緩衝起始大小；輸出是藍牙時給大一點（藍牙路徑可能卡住將近半秒，D-32） */
    private val initialBufferMs: Int = INITIAL_BUFFER_MS,
) : SongPlayer {

    private sealed interface Command {
        data class PlayFrom(val generation: Int, val songUs: Long, val map: SpeedMap?) : Command
        data class Pause(val generation: Int) : Command
        data object Release : Command
    }

    /** 慢速倍率（D-35，0.5～1.0）；下一次 [playFrom] 起生效。1 倍走原本的路，不經過 Sonic，遊玩一律是 1 倍 */
    @Volatile
    var speed: Float = 1f

    private val commands = LinkedBlockingQueue<Command>()
    private val lock = Any()
    private var generation = 0
    private var released = false

    @Volatile
    private var line = Line(ClockSnapshot.frozen(pcm.startUs), null)

    /** 時鐘的直線加上這一段慢速播放的對照表；兩個一起換，讀的人才不會拿到一半新一半舊（D-35） */
    private class Line(val snapshot: ClockSnapshot, val map: SpeedMap?)

    @Volatile
    private var requestedPlaying = false

    @Volatile
    private var audioFailed = false

    @Volatile
    private var currentTrack: AudioTrack? = null

    private val writer = Thread(::runWriter, "rubato-music").apply { start() }

    override val hasAudio: Boolean get() = !audioFailed
    override val isPlaying: Boolean get() = requestedPlaying
    override val isClockLocked: Boolean get() = line.snapshot.running

    /** 時間模型目前靠什麼走（時間戳或播放位置）；給原型量測、除錯用。 */
    @Volatile
    var clockState: AudioClockModel.State = AudioClockModel.State.IDLE
        private set

    /** 實機量測用（RubatoMeasure）：音樂這條 `AudioTrack` 的 underrun 次數、目前緩衝大小（毫秒）、`WRITE_BLOCKING` 單次最長的耗時（毫秒） */
    @Volatile
    var underrunCount: Int = 0
        private set

    @Volatile
    var bufferMs: Int = 0
        private set

    @Volatile
    var maxWriteBlockMs: Long = 0
        private set

    /** 實際出聲的裝置（延遲校正值依裝置記，D-63）；還沒播或拿不到時是 null。 */
    val routedDevice: AudioDeviceInfo?
        get() = try {
            currentTrack?.routedDevice
        } catch (_: IllegalStateException) {
            null
        }

    override fun songTimeAt(nanoTime: Long): Long {
        val current = line
        val time = current.snapshot.songTimeAt(nanoTime)
        return current.map?.sourceUsAt(time) ?: time
    }

    override fun playFrom(songUs: Long) {
        synchronized(lock) {
            check(!released) { "player released" }
            generation++
            val map = if (speed != 1f) SpeedMap(usToFrames(songUs, pcm.sampleRate), speed.toDouble(), pcm.sampleRate) else null
            line = Line(ClockSnapshot.frozen(if (map != null) 0 else songUs), map)
            requestedPlaying = true
            commands.put(Command.PlayFrom(generation, songUs, map))
        }
    }

    override fun pause() {
        synchronized(lock) {
            if (released) return
            generation++
            line = Line(ClockSnapshot.frozen(line.snapshot.songTimeAt(System.nanoTime())), line.map)
            requestedPlaying = false
            commands.put(Command.Pause(generation))
        }
    }

    override fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            generation++
            requestedPlaying = false
            commands.put(Command.Release)
        }
        writer.join(RELEASE_TIMEOUT_MS)
    }

    /** 寫入執行緒算好的時鐘；期間上層又下了新指令就丟掉，不蓋掉上層剛設的值。 */
    private fun publish(generation: Int, snapshot: ClockSnapshot) {
        synchronized(lock) {
            if (generation == this.generation) line = Line(snapshot, line.map)
        }
    }

    private fun runWriter() {
        raiseThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var session: Session? = openSession()
        try {
            while (true) {
                val playing = session?.playing == true
                when (val command = latest(if (playing) commands.poll() else commands.take())) {
                    is Command.PlayFrom ->
                        if (session != null) {
                            session.start(command.generation, command.songUs, command.map)
                        } else {
                            publish(command.generation, ClockSnapshot.running(System.nanoTime(), command.songUs))
                        }
                    is Command.Pause -> session?.pause()
                    Command.Release -> return
                    null -> Unit
                }
                if (session != null && session.playing) session.step()
                if (session != null && session.failed) {
                    session.release()
                    session = null
                }
            }
        } finally {
            session?.release()
        }
    }

    /** 每個指令都完整決定狀態，排在中間的可以略過，只做最新的。 */
    private fun latest(first: Command?): Command? {
        var command = first ?: return null
        while (command !is Command.Release) command = commands.poll() ?: break
        return command
    }

    private fun openSession(): Session? = try {
        Session()
    } catch (e: RuntimeException) {
        Log.w(TAG, "cannot create music AudioTrack; using system clock", e)
        audioFailed = true
        null
    }

    /** 一條 `AudioTrack` 和它的寫入狀態；只在寫入執行緒裡用。 */
    private inner class Session {
        private val sampleRate = pcm.sampleRate
        private val chunkFrames = maxOf(1, sampleRate / CHUNKS_PER_SECOND)
        private val chunk = ShortArray(chunkFrames * DecodedPcm.CHANNELS)
        private val reader = PcmReader(pcm)
        private val model = AudioClockModel(sampleRate)
        private val timestamp = AudioTimestamp()
        private var track: AudioTrack = buildTrack()
        private var tuner: BufferSizeTuner = newTuner(msToFrames(initialBufferMs))
        private var chunkOffset = 0
        private var cursor = 0L
        private var segmentGeneration = 0
        private var nextTuneAtNanos = 0L
        private var recoveries = 0
        private var slow: SlowStage? = null

        var playing = false
            private set
        var failed = false
            private set

        fun start(generation: Int, songUs: Long, slowMap: SpeedMap? = null) {
            segmentGeneration = generation
            track.pause()
            track.flush()
            cursor = usToFrames(songUs, sampleRate)
            chunkOffset = 0
            val baseUs = if (slowMap != null) 0L else framesToUs(cursor, sampleRate)
            slow = slowMap?.let { SlowStage(it) }
            var result: Int
            do {
                result = writeChunk(AudioTrack.WRITE_NON_BLOCKING)
            } while (result == FULL)
            if (result < 0) {
                recover(result, baseUs)
                return
            }
            track.play()
            val now = System.nanoTime()
            model.start(baseUs, now)
            publish(generation, model.snapshot)
            nextTuneAtNanos = now + TUNE_INTERVAL_NANOS
            playing = true
        }

        fun pause() {
            if (playing) {
                track.pause()
                track.flush()
                model.pause(System.nanoTime())
            }
            playing = false
            chunkOffset = 0
            clockState = model.state
        }

        fun step() {
            val writeStart = System.nanoTime()
            val result = writeChunk(AudioTrack.WRITE_BLOCKING)
            val blockedMs = (System.nanoTime() - writeStart) / 1_000_000
            if (blockedMs > maxWriteBlockMs) maxWriteBlockMs = blockedMs
            if (result < 0) {
                recover(result, model.songTimeAt(System.nanoTime()))
                return
            }
            val now = System.nanoTime()
            if (now >= model.nextPollAtNanos) {
                val ts = if (track.getTimestamp(timestamp)) {
                    AudioClockModel.Timestamp(timestamp.framePosition, timestamp.nanoTime)
                } else {
                    null
                }
                model.onPoll(now, ts, track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL)
                publish(segmentGeneration, model.snapshot)
                clockState = model.state
            }
            if (now >= nextTuneAtNanos) {
                nextTuneAtNanos = now + TUNE_INTERVAL_NANOS
                tuner.onCheck(track.underrunCount)?.let { track.bufferSizeInFrames = it }
                underrunCount = maxOf(underrunCount, track.underrunCount)
                bufferMs = track.bufferSizeInFrames * 1000 / sampleRate
            }
        }

        fun release() {
            currentTrack = null
            try {
                track.pause()
                track.flush()
            } catch (_: IllegalStateException) {
            }
            track.release()
        }

        /** 寫目前這一批；回傳 [FULL]（這批寫完）、[PARTIAL]（緩衝滿了）或 `AudioTrack` 的錯誤碼（負數）。 */
        private fun writeChunk(mode: Int): Int {
            slow?.let { return writeSlow(it, mode) }
            if (chunkOffset == 0) {
                reader.read(cursor, chunkFrames, chunk)
                envelope.apply(chunk, chunkFrames, cursor, sampleRate)
            }
            val requested = chunk.size - chunkOffset
            val written = track.write(chunk, chunkOffset, requested, mode)
            if (written < 0) return written
            chunkOffset += written
            if (chunkOffset == chunk.size) {
                chunkOffset = 0
                cursor += chunkFrames
            }
            return if (written == requested) FULL else PARTIAL
        }

        /** 慢速播放這一段的狀態（D-35）：Sonic、還沒寫進 `AudioTrack` 的輸出、輸入輸出各處理了幾個 frame */
        private inner class SlowStage(val map: SpeedMap) {
            val sonic = Sonic(sampleRate, DecodedPcm.CHANNELS, map.speed.toFloat(), 1f, sampleRate, false)
            val input: ByteBuffer = ByteBuffer.allocate(chunk.size * 2).order(ByteOrder.nativeOrder())
            var output: ByteBuffer = ByteBuffer.allocate(chunk.size * 8).order(ByteOrder.nativeOrder())
            var staged = ShortArray(chunk.size * 4)
            var stagedOffset = 0
            var stagedEnd = 0
            var framesIn = 0L
            var framesOut = 0L

            /** 讀一批原始的歌送進 Sonic，把變速後出來的接到 [staged]，並在對照表記一筆 */
            fun feed() {
                reader.read(cursor, chunkFrames, chunk)
                envelope.apply(chunk, chunkFrames, cursor, sampleRate)
                cursor += chunkFrames
                input.clear()
                input.asShortBuffer().put(chunk, 0, chunk.size)
                input.limit(chunk.size * 2)
                sonic.queueInput(input)
                framesIn += chunkFrames
                val bytes = sonic.outputSize
                if (output.capacity() < bytes) output = ByteBuffer.allocate(bytes * 2).order(ByteOrder.nativeOrder())
                output.clear()
                sonic.getOutput(output)
                val frames = bytes / BYTES_PER_FRAME
                if (staged.size < frames * DecodedPcm.CHANNELS) staged = ShortArray(frames * DecodedPcm.CHANNELS * 2)
                output.flip()
                output.asShortBuffer().get(staged, 0, frames * DecodedPcm.CHANNELS)
                stagedOffset = 0
                stagedEnd = frames * DecodedPcm.CHANNELS
                if (frames > 0) {
                    framesOut += frames
                    map.record(framesOut, framesIn - sonic.pendingInputBytes.toDouble() / BYTES_PER_FRAME)
                }
            }
        }

        private fun writeSlow(stage: SlowStage, mode: Int): Int {
            while (stage.stagedOffset == stage.stagedEnd) stage.feed()
            val requested = stage.stagedEnd - stage.stagedOffset
            val written = track.write(stage.staged, stage.stagedOffset, requested, mode)
            if (written < 0) return written
            stage.stagedOffset += written
            return if (written == requested) FULL else PARTIAL
        }

        /** 寫入失敗（例如音訊服務重啟，`ERROR_DEAD_OBJECT`）：換一條新的，從目前聽到的位置接著播。 */
        private fun recover(error: Int, resumeUs: Long) {
            Log.w(TAG, "music AudioTrack write failed: $error")
            playing = false
            val size = tuner.sizeFrames
            track.release()
            if (slow != null || error != AudioTrack.ERROR_DEAD_OBJECT || ++recoveries > MAX_RECOVERIES) {
                fail(resumeUs)
                return
            }
            try {
                track = buildTrack()
                tuner = newTuner(size)
            } catch (e: RuntimeException) {
                Log.w(TAG, "cannot rebuild music AudioTrack", e)
                fail(resumeUs)
                return
            }
            start(segmentGeneration, resumeUs)
        }

        /** 放棄出聲，改用系統時鐘從 [resumeUs] 接著走。 */
        private fun fail(resumeUs: Long) {
            failed = true
            audioFailed = true
            currentTrack = null
            publish(segmentGeneration, ClockSnapshot.running(System.nanoTime(), resumeUs))
        }

        private fun buildTrack(): AudioTrack {
            val minBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            val capacityBytes = maxOf(minBytes, msToFrames(CAPACITY_MS) * BYTES_PER_FRAME)
            val built = AudioTrack.Builder()
                .setAudioAttributes(GameAudioAttributes.music)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
                .setBufferSizeInBytes(capacityBytes)
                .build()
            if (built.state != AudioTrack.STATE_INITIALIZED) {
                built.release()
                throw IllegalStateException("music AudioTrack not initialized")
            }
            currentTrack = built
            return built
        }

        private fun newTuner(initialFrames: Int): BufferSizeTuner {
            val capacity = track.bufferCapacityInFrames
            val minFrames = minOf(msToFrames(initialBufferMs), capacity)
            return BufferSizeTuner(
                initialFrames = initialFrames,
                minFrames = minFrames,
                maxFrames = capacity,
                stepFrames = msToFrames(BUFFER_STEP_MS),
                allowDecrease = false,
            ).also { track.bufferSizeInFrames = it.sizeFrames }
        }

        private fun msToFrames(ms: Int): Int = sampleRate * ms / 1_000
    }

    companion object {
        const val TAG = "MusicPlayer"
        const val CHUNKS_PER_SECOND = 100
        /** 音樂靠時間戳對時，不需要低延遲（D-32），緩衝可以很大；實機 Pixel 4＋藍牙耳機卡過 466 ms，所以起始 300 ms、藍牙 500 ms、容量 2 秒 */
        const val INITIAL_BUFFER_MS = 300
        const val BLUETOOTH_BUFFER_MS = 500
        const val BUFFER_STEP_MS = 100
        const val CAPACITY_MS = 2_000
        const val BYTES_PER_FRAME = 4
        const val TUNE_INTERVAL_NANOS = 100_000_000L
        const val MAX_RECOVERIES = 3
        const val RELEASE_TIMEOUT_MS = 1_000L
        const val FULL = 1
        const val PARTIAL = 0
    }
}
