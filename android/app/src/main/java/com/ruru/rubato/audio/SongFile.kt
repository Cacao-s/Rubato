package com.ruru.rubato.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.ruru.rubato.core.audio.Adts
import com.ruru.rubato.core.audio.ByteSource
import com.ruru.rubato.core.audio.Mp3Frames
import com.ruru.rubato.core.audio.Mp4Track
import com.ruru.rubato.core.audio.Ogg
import com.ruru.rubato.core.audio.WebmFile
import com.ruru.rubato.core.audio.framesToUs
import com.ruru.rubato.core.audio.usToFrames
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer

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

/** 檔案打得開，但解不出聲音（檔案壞掉、解碼器出錯）。 */
open class AudioDecodeException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The file is fine, but it holds something the app does not play. */
class UnsupportedAudioException(message: String) : AudioDecodeException(message)

/** The song is copy-protected. */
class ProtectedAudioException(message: String) : AudioDecodeException(message)

/** An open song and the track its sound comes from. */
class SongFile private constructor(private val descriptor: AssetFileDescriptor, name: String) : Closeable {
    private val bytes = DescriptorBytes(descriptor)
    private val head = ByteArray(minOf(bytes.size, 12).toInt()).also { bytes.read(0, it, it.size) }
    private val mp4 = if (Mp4Track.isMp4(head)) orNull { Mp4Track.open(bytes) } else null

    /** The track of an Apple Lossless song, which the app decodes itself. */
    val alac: Mp4Track? = mp4?.takeIf { it.codec == "alac" }
    val source: ByteSource get() = bytes

    /** What the platform decodes: null for Apple Lossless. The one track with sound is selected. */
    var extractor: MediaExtractor? = null
        private set
    var format: MediaFormat? = null
        private set

    /** The rate in the header of a bare AAC file. */
    val adtsRate: Int?

    val webm: WebmFile? by lazy { if (WebmFile.isWebm(head)) orNull { WebmFile.open(bytes) } else null }

    init {
        if (mp4?.isProtected == true) throw ProtectedAudioException(name)
        adtsRate = if (alac != null) null else {
            read(0, name)
            Adts.sampleRate(bytes)
        }
    }

    private fun read(from: Long, name: String) {
        val extractor = MediaExtractor()
        try {
            if (from == 0L) extractor.setDataSource(descriptor)
            else extractor.setDataSource(descriptor.fileDescriptor, descriptor.startOffset + from, bytes.size - from)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).mime.startsWith("audio/") }
                ?: throw AudioDecodeException("no audio track in $name")
            val format = extractor.getTrackFormat(track)
            if (format.mime !in PLAYABLE) throw UnsupportedAudioException("${format.mime} in $name")
            extractor.selectTrack(track)
            this.extractor?.release()
            this.extractor = extractor
            this.format = format
        } catch (e: Exception) {
            extractor.release()
            throw e
        }
    }

    /** Moves [extractor] to a packet that starts at [us] or before it, and returns the time of the song a decoder that begins there puts out first. */
    fun jumpTo(us: Long): Long {
        val extractor = extractor ?: return 0
        if (us <= 0) return 0
        if (format?.mime == MediaFormat.MIMETYPE_AUDIO_MPEG) return jumpToFrame(us)
        val firstUs = if (Ogg.firstGranule(bytes) != null && !isPartOfStream()) 0 else extractor.sampleTime
        var ask = us
        while (ask > 0) {
            extractor.seekTo(firstUs + ask, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val late = extractor.sampleTime - firstUs - ask
            if (extractor.sampleTime >= 0 && late <= us - ask) return late + ask
            ask -= maxOf(late * 2, JUMP_BACK_US)
        }
        extractor.seekTo(firstUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        return 0
    }

    private fun jumpToFrame(us: Long): Long {
        val frames = Mp3Frames.open(bytes) ?: return 0
        val delay = format!!.let { if (it.containsKey(ENCODER_DELAY)) it.getInteger(ENCODER_DELAY) else 0 }
        val index = (usToFrames(us, frames.sampleRate) + delay) / frames.samplesPerFrame
        if (index * frames.samplesPerFrame < delay) return 0
        val position = frames.position(index) ?: return 0
        read(position, "the MP3 from $position")
        return framesToUs(index * frames.samplesPerFrame - delay, frames.sampleRate)
    }

    /** Length of the sound where the platform gets it wrong, or null. Leaves [extractor] at the end of the song. */
    fun readDurationMs(): Long? = (webm?.durationMs ?: mp4?.durationMs ?: if (isPartOfStream()) lengthOfPackets() else null)?.takeIf { it > 0 }

    private fun isPartOfStream(): Boolean {
        val rate = format?.takeIf { it.containsKey(MediaFormat.KEY_SAMPLE_RATE) }?.getInteger(MediaFormat.KEY_SAMPLE_RATE) ?: return false
        return (Ogg.firstGranule(bytes) ?: 0) > rate * 2L
    }

    private fun lengthOfPackets(): Long? {
        val extractor = extractor ?: return null
        val first = extractor.sampleTime
        var last = first
        while (extractor.advance()) last = extractor.sampleTime
        return (last - first) / 1000
    }

    fun <T> withDescriptor(body: (AssetFileDescriptor, size: Long) -> T): T = body(descriptor, bytes.size)

    override fun close() {
        extractor?.release()
        descriptor.close()
    }

    /** Reads at a position of its own, so the platform can share the descriptor. */
    private class DescriptorBytes(private val descriptor: AssetFileDescriptor) : ByteSource {
        private val channel = FileInputStream(descriptor.fileDescriptor).channel

        override val size: Long =
            if (descriptor.length != AssetFileDescriptor.UNKNOWN_LENGTH) descriptor.length else channel.size() - descriptor.startOffset

        override fun read(position: Long, into: ByteArray, count: Int) {
            val target = ByteBuffer.wrap(into, 0, count)
            while (target.hasRemaining()) {
                if (channel.read(target, descriptor.startOffset + position + target.position()) < 0) throw EOFException("file ends too early")
            }
        }
    }

    companion object {
        private const val ENCODER_DELAY = "encoder-delay"
        private const val JUMP_BACK_US = 1_000_000L

        private val PLAYABLE = setOf(
            MediaFormat.MIMETYPE_AUDIO_MPEG, MediaFormat.MIMETYPE_AUDIO_AAC, MediaFormat.MIMETYPE_AUDIO_RAW,
            MediaFormat.MIMETYPE_AUDIO_FLAC, MediaFormat.MIMETYPE_AUDIO_VORBIS, MediaFormat.MIMETYPE_AUDIO_OPUS,
        )

        private val MediaFormat.mime: String get() = getString(MediaFormat.KEY_MIME).orEmpty()

        /** Throws [SongUnavailableException], [ProtectedAudioException], [UnsupportedAudioException] or [AudioDecodeException]. */
        fun open(context: Context, source: AudioSource): SongFile {
            val descriptor = describe(context, source)
            try {
                return SongFile(descriptor, source.toString())
            } catch (e: Exception) {
                descriptor.close()
                throw e as? AudioDecodeException ?: AudioDecodeException("cannot read $source", e)
            }
        }

        private fun describe(context: Context, source: AudioSource): AssetFileDescriptor = try {
            when (source) {
                is AudioSource.ContentUri -> context.contentResolver.openAssetFileDescriptor(source.uri, "r")
                    ?: throw SongUnavailableException("cannot open ${source.uri}")
                is AudioSource.Asset -> context.assets.openFd(source.path)
                is AudioSource.FilePath -> AssetFileDescriptor(
                    ParcelFileDescriptor.open(File(source.path), ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH,
                )
            }
        } catch (e: FileNotFoundException) {
            throw SongUnavailableException("not found: $source", e)
        } catch (e: SecurityException) {
            throw SongUnavailableException("no permission: $source", e)
        }

        private inline fun <T> orNull(read: () -> T?): T? = try {
            read()
        } catch (_: IOException) {
            null
        }
    }
}
