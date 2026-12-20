package com.ruru.rubato.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.PcmRangeCollector
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException

/** 要解碼的檔案在哪裡。 */
sealed interface AudioSource {
    /** 音樂清單或檔案挑選器選的（D-09） */
    data class ContentUri(val uri: Uri) : AudioSource

    data class FilePath(val path: String) : AudioSource

    /** App 內建的檔案，例如參考 MP3（D-30）、主題音效（D-25） */
    data class Asset(val path: String) : AudioSource
}

/** 打不開檔案（被刪、被移走、權限被收回）：上層顯示「找不到音樂」（WD-05、design S14）。 */
class SongUnavailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** 檔案打得開，但解不出聲音（格式不支援、檔案壞掉、解碼器出錯）。 */
class AudioDecodeException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * 解碼（D-29～D-31）：`MediaExtractor`＋`MediaCodec` 從檔頭依序解，不 seek；自己數輸出的 frame，
 * 只留 [startUs, endUs)，轉成原取樣率、立體聲、16-bit。
 * - MP3 指定 Google 的軟體解碼器，找不到才讓系統挑（D-29）。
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
        val extractor = MediaExtractor()
        var descriptor: AssetFileDescriptor? = null
        try {
            descriptor = open(extractor, source)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw AudioDecodeException("no audio track in $source")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val codec = try {
                createDecoder(mime)
            } catch (e: IOException) {
                throw AudioDecodeException("no decoder for $mime", e)
            }
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                return pump(extractor, codec, startUs, endUs, offsetFrames, onProgress, isCancelled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                throw AudioDecodeException("decoder failed: ${codec.name}", e)
            } finally {
                try {
                    codec.stop()
                } catch (_: IllegalStateException) {
                }
                codec.release()
            }
        } finally {
            extractor.release()
            descriptor?.close()
        }
    }

    private fun open(extractor: MediaExtractor, source: AudioSource): AssetFileDescriptor? {
        val descriptor = try {
            when (source) {
                is AudioSource.ContentUri -> context.contentResolver.openAssetFileDescriptor(source.uri, "r")
                    ?: throw SongUnavailableException("cannot open ${source.uri}")
                is AudioSource.Asset -> context.assets.openFd(source.path)
                is AudioSource.FilePath -> null
            }
        } catch (e: FileNotFoundException) {
            throw SongUnavailableException("not found: $source", e)
        } catch (e: SecurityException) {
            throw SongUnavailableException("no permission: $source", e)
        }
        try {
            if (descriptor != null) {
                extractor.setDataSource(descriptor)
            } else {
                val path = (source as AudioSource.FilePath).path
                if (!java.io.File(path).canRead()) throw SongUnavailableException("not found: $path")
                extractor.setDataSource(path)
            }
        } catch (e: IOException) {
            descriptor?.close()
            if (e is SongUnavailableException) throw e
            throw AudioDecodeException("cannot read $source", e)
        }
        return descriptor
    }

    private fun pump(
        extractor: MediaExtractor,
        codec: MediaCodec,
        startUs: Long,
        endUs: Long,
        offsetFrames: Long,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean,
    ): DecodedPcm {
        val info = MediaCodec.BufferInfo()
        var collector: PcmRangeCollector? = null
        var channelCount = 0
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var inputDone = false
        var reportedProgress = -1f

        fun applyOutputFormat(format: MediaFormat): PcmRangeCollector {
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }
            val current = collector
            if (current != null) {
                if (current.sampleRate != rate) throw AudioDecodeException("sample rate changed: ${current.sampleRate} -> $rate")
                return current
            }
            return PcmRangeCollector(rate, startUs, endUs, offsetFrames).also { collector = it }
        }

        while (true) {
            if (isCancelled()) throw CancellationException("decode cancelled")
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                applyOutputFormat(codec.outputFormat)
            } else if (outIndex >= 0) {
                val target = collector ?: applyOutputFormat(codec.getOutputFormat(outIndex))
                val endOfStream = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                var full = target.isComplete
                if (info.size > 0 && !full) {
                    val buffer = codec.getOutputBuffer(outIndex)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val data = buffer.slice().order(ByteOrder.nativeOrder())
                    full = when (encoding) {
                        AudioFormat.ENCODING_PCM_16BIT -> target.acceptPcm16(data.asShortBuffer(), channelCount)
                        AudioFormat.ENCODING_PCM_FLOAT -> target.acceptFloat(data.asFloatBuffer(), channelCount)
                        else -> throw AudioDecodeException("unsupported PCM encoding $encoding")
                    }
                }
                codec.releaseOutputBuffer(outIndex, false)
                val progress = target.progress
                if (progress - reportedProgress >= 0.01f || full || endOfStream) {
                    reportedProgress = progress
                    onProgress(if (full || endOfStream) 1f else progress)
                }
                if (full || endOfStream) return target.finish(codec.name)
            }
        }
    }

    private fun createDecoder(mime: String): MediaCodec {
        val name = preferredDecoderName(mime)
        return if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(mime)
    }

    companion object {
        private const val TIMEOUT_US = 10_000L

        /** AOSP `media_codecs_sw.xml` 的 Google 軟體 MP3 解碼器：新名稱和舊別名（D-29） */
        val GOOGLE_MP3_DECODERS = listOf("c2.android.mp3.decoder", "OMX.google.mp3.decoder")

        /** 這支手機解 [mime] 會用哪個指定的解碼器；沒有就是 null（交給系統挑）。自我檢查拿它比對存的修正值（D-30）。 */
        fun preferredDecoderName(mime: String): String? {
            if (mime != MediaFormat.MIMETYPE_AUDIO_MPEG) return null
            val available = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { info -> !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
                .map { it.name }
                .toSet()
            return GOOGLE_MP3_DECODERS.firstOrNull { it in available }
        }
    }
}
