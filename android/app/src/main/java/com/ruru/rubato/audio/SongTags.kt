package com.ruru.rubato.audio

import android.content.Context
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import com.ruru.rubato.core.audio.Adts

/** What a song says about itself. */
class SongTags(val title: String?, val artist: String?, val durationMs: Long) {
    companion object {
        /** Throws what [SongFile.open] throws, and [AudioDecodeException] for a song without a length. */
        fun load(context: Context, source: AudioSource): SongTags = SongFile.open(context, source).use { file ->
            var title = file.webm?.title
            var artist = file.webm?.artist
            var duration: Long? = null
            val retriever = MediaMetadataRetriever()
            try {
                file.withDescriptor { descriptor, size -> retriever.setDataSource(descriptor.fileDescriptor, descriptor.startOffset, size) }
                title = title ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                artist = artist ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } catch (_: RuntimeException) {
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
            val length = file.readDurationMs()
                ?: (duration?.takeIf { it > 0 } ?: file.trackDurationMs())?.let { it - (file.adtsRate?.let { rate -> Adts.PRIMING_FRAMES * 1000 / rate } ?: 0) }
            if (length == null || length <= 0) throw AudioDecodeException("no duration: $source")
            SongTags(title?.takeIf { it.isNotBlank() }, artist?.takeIf { it.isNotBlank() }, length)
        }

        private fun SongFile.trackDurationMs(): Long? =
            format?.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }?.getLong(MediaFormat.KEY_DURATION)?.div(1000)
    }
}
