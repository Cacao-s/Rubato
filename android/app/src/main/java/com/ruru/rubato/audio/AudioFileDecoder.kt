package com.ruru.rubato.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import com.ruru.rubato.core.audio.Adts
import com.ruru.rubato.core.audio.AlacDecoder
import com.ruru.rubato.core.audio.ByteSource
import com.ruru.rubato.core.audio.ChannelOrder
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.Mp4Track
import com.ruru.rubato.core.audio.PcmIntake
import com.ruru.rubato.core.audio.PcmOutline
import com.ruru.rubato.core.audio.PcmRangeCollector
import com.ruru.rubato.core.audio.PcmTarget
import com.ruru.rubato.core.audio.usToFrames
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException

/**
 * 解碼（D-29～D-31）：`MediaExtractor`＋`MediaCodec` 從檔頭依序解，不 seek（只有 [excerpt] 會跳）；自己數輸出的 frame，
 * 轉成最高 48 kHz、立體聲、16-bit。ALAC 用 `:core` 的 [AlacDecoder]。
 * - 有 Google 的軟體解碼器就指定它，找不到才讓系統挑（D-29）。
 * - 軌道格式原樣交給解碼器，開頭偏移（LAME 標頭的 encoder delay）由系統修（D-30）。
 * - 會花幾秒，在背景執行緒呼叫；[isCancelled] 回 true 就丟 [CancellationException]。
 */
class AudioFileDecoder(private val context: Context) {

    /**
     * @param offsetFrames 解碼器修正值（D-30 自我檢查量的），沒有就 0
     * @param onProgress 0～1，給 S14 的讀取進度
     */
    fun decode(
        source: AudioSource,
        startUs: Long,
        endUs: Long,
        offsetFrames: Long = 0,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): DecodedPcm {
        val run = Run(offsetFrames, isCancelled, { progress, _ -> onProgress(progress) }) { rate, offset -> PcmRangeCollector(rate, startUs, endUs, offset) }
        return read(source, run).finish(run.decoderName)
    }

    /** Decodes a piece without decoding everything before it, for listening only: [decode] is the exact one. */
    fun excerpt(source: AudioSource, startUs: Long, endUs: Long, isCancelled: () -> Boolean = { false }): DecodedPcm {
        val run = Run(isCancelled = isCancelled) { rate, offset -> PcmRangeCollector(rate, startUs, endUs, offset) }
        return read(source, run, jumpUs = startUs - SETTLE_US).finish(run.decoderName)
    }

    /** Draws the waveform of a song of any length: none of the sound is kept. [onPeaks] gets it again and again, filled up further from the left, and 0～1. */
    fun waveform(source: AudioSource, durationMs: Long, buckets: Int, isCancelled: () -> Boolean = { false }, onPeaks: (FloatArray, Float) -> Unit) {
        read(source, Run(0, isCancelled, { progress, outline -> onPeaks(outline.peaks.copyOf(), progress) }) { rate, offset -> PcmOutline(rate, durationMs, buckets, offset) })
    }

    private fun <T : PcmTarget> read(source: AudioSource, run: Run<T>, jumpUs: Long = 0): T = SongFile.open(context, source).use { file ->
        try {
            val alac = file.alac
            if (alac != null) {
                run.alac(alac, file.source, jumpUs)
            } else {
                val skippedUs = file.jumpTo(jumpUs)
                run.platform(file.extractor!!, file.format!!, file.adtsRate, skippedUs)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AudioDecodeException) {
            throw e
        } catch (e: IOException) {
            throw AudioDecodeException("cannot decode $source", e)
        } catch (e: RuntimeException) {
            throw AudioDecodeException("cannot decode $source", e)
        }
    }

    private class Run<T : PcmTarget>(
        private val offsetFrames: Long = 0,
        private val isCancelled: () -> Boolean,
        private val onProgress: (Float, T) -> Unit = { _, _ -> },
        private val makeTarget: (sampleRate: Int, offsetFrames: Long) -> T,
    ) {
        private var intake: PcmIntake<T>? = null
        private var reportedProgress = -1f

        /** 用哪個解碼器解的 */
        var decoderName: String? = null
            private set

        fun alac(track: Mp4Track, source: ByteSource, jumpUs: Long): T {
            decoderName = ALAC_DECODER
            val config = track.alacConfig()
            val decoder = AlacDecoder(config)
            val packets = track.Packets(source)
            val lead = track.startFrame(config.sampleRate)
            val target = PcmIntake(config.sampleRate, config.channelCount, ChannelOrder.ALAC, lead, makeTarget).also { intake = it }
            var left = if (jumpUs > 0) (usToFrames(jumpUs, config.sampleRate) + lead) / config.frameLength else 0
            while (left-- > 0 && packets.skip(config.maxPacketBytes)) target.skip(config.frameLength.toLong())
            while (true) {
                if (isCancelled()) throw CancellationException("decode cancelled")
                val packet = packets.next(config.maxPacketBytes) ?: return finish()
                val frames = decoder.decode(packet)
                if (target.acceptInt(decoder.samples, frames, config.bitDepth)) return finish()
                report(target)
            }
        }

        fun platform(extractor: MediaExtractor, format: MediaFormat, adtsRate: Int?, skippedUs: Long): T {
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val codec = preferredDecoderName(mime)?.let(MediaCodec::createByCodecName) ?: MediaCodec.createDecoderByType(mime)
            decoderName = codec.name
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                return pump(extractor, codec, adtsRate, skippedUs)
            } finally {
                try {
                    codec.stop()
                } catch (_: IllegalStateException) {
                }
                codec.release()
            }
        }

        private fun pump(extractor: MediaExtractor, codec: MediaCodec, adtsRate: Int?, skippedUs: Long): T {
            val info = MediaCodec.BufferInfo()
            var input: ByteBuffer? = null
            var sound = ByteBuffer.allocateDirect(0)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var inputDone = false
            var lastMove = System.nanoTime()

            fun follow(format: MediaFormat): PcmIntake<T> {
                val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                val current = intake
                if (current == null) {
                    val offset = offsetFrames + if (adtsRate != null) Adts.PRIMING_FRAMES * rate / adtsRate else 0
                    val order = if (codec.name in VORBIS_ORDER_DECODERS) ChannelOrder.VORBIS else ChannelOrder.WAVE
                    return PcmIntake(rate, channels, order, offset, makeTarget).also { it.skip((skippedUs * rate + 500_000) / 1_000_000); intake = it }
                }
                if (current.sampleRate != rate) throw AudioDecodeException("sample rate changed: ${current.sampleRate} -> $rate")
                current.channelCount = channels
                return current
            }

            while (true) {
                if (isCancelled()) throw CancellationException("decode cancelled")
                if (System.nanoTime() - lastMove > STALLED_NS) throw AudioDecodeException("decoder stopped: ${codec.name}")
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        lastMove = System.nanoTime()
                        val packet = input ?: ByteBuffer.allocateDirect(codec.getInputBuffer(inIndex)!!.capacity()).also { input = it }
                        val size = extractor.readSampleData(packet, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            packet.position(0).limit(size)
                            codec.getInputBuffer(inIndex)!!.put(packet)
                            packet.clear()
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (intake != null) follow(codec.outputFormat)
                } else if (outIndex >= 0) {
                    lastMove = System.nanoTime()
                    val endOfStream = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    var full = false
                    if (info.size > 0) {
                        val target = intake ?: follow(codec.getOutputFormat(outIndex))
                        if (sound.capacity() < info.size) sound = ByteBuffer.allocateDirect(info.size).order(ByteOrder.nativeOrder())
                        sound.clear()
                        val buffer = codec.getOutputBuffer(outIndex)!!
                        buffer.position(info.offset).limit(info.offset + info.size)
                        sound.put(buffer).flip()
                        full = target.accept(sound, encoding)
                        report(target)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (full || endOfStream) return finish()
                }
            }
        }

        private fun PcmIntake<T>.accept(data: ByteBuffer, encoding: Int): Boolean = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> acceptPcm16(data.asShortBuffer())
            AudioFormat.ENCODING_PCM_FLOAT -> acceptFloat(data.asFloatBuffer())
            else -> throw AudioDecodeException("unsupported PCM encoding $encoding")
        }

        private fun report(intake: PcmIntake<T>) {
            val progress = intake.target.progress
            if (progress - reportedProgress < 0.01f) return
            reportedProgress = progress
            onProgress(progress, intake.target)
        }

        private fun finish(): T {
            val target = intake?.finish() ?: throw AudioDecodeException("no sound in the file")
            if (reportedProgress < 1f) onProgress(1f, target)
            return target
        }
    }

    companion object {
        private const val TIMEOUT_US = 10_000L
        private const val STALLED_NS = 10_000_000_000L

        /** How much a decoder gets before the piece, to be right again where the piece starts */
        private const val SETTLE_US = 500_000L
        private const val ALAC_DECODER = "rubato.alac"

        /** AOSP `media_codecs_sw.xml` 裡 Google 的軟體解碼器叫 `c2.android.<x>.decoder`，舊別名是 `OMX.google.<x>.decoder`（D-29） */
        private val GOOGLE_DECODERS = mapOf(
            MediaFormat.MIMETYPE_AUDIO_MPEG to "mp3",
            MediaFormat.MIMETYPE_AUDIO_AAC to "aac",
            MediaFormat.MIMETYPE_AUDIO_VORBIS to "vorbis",
            MediaFormat.MIMETYPE_AUDIO_OPUS to "opus",
        )

        private val VORBIS_ORDER_DECODERS =
            setOf("c2.android.vorbis.decoder", "OMX.google.vorbis.decoder", "c2.android.opus.decoder", "OMX.google.opus.decoder")

        /** 這支手機解 [mime] 會用哪個指定的解碼器；沒有就是 null（交給系統挑）。自我檢查拿它比對存的修正值（D-30）。 */
        fun preferredDecoderName(mime: String): String? {
            val kind = GOOGLE_DECODERS[mime] ?: return null
            val available = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { info -> !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
                .map { it.name }
                .toSet()
            return listOf("c2.android.$kind.decoder", "OMX.google.$kind.decoder").firstOrNull { it in available }
        }
    }
}
