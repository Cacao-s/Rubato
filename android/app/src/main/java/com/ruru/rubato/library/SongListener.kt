package com.ruru.rubato.library

import android.content.Context
import com.ruru.rubato.audio.AudioDecodeException
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.SongUnavailableException
import com.ruru.rubato.core.analysis.AnalysisAudio
import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.framesToUs
import com.ruru.rubato.core.audio.usToFrames
import com.ruru.rubato.edit.SongSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** 聽歌的檔案：做指紋，拿一個檔案和關卡的指紋比 */
class SongListener(private val context: Context) {
    /** 歌不在或讀不出來是 null */
    suspend fun print(songUri: String, startMs: Long, endMs: Long): SongPrint? = print(songUri, SongPrint.span(startMs, endMs))

    private suspend fun print(songUri: String, span: LongRange): SongPrint? = withContext(Dispatchers.Default) {
        try {
            val pcm = AudioFileDecoder(context).decode(
                source = SongSources.decode(songUri),
                startUs = span.first * 1000,
                endUs = (span.last + 1) * 1000,
                isCancelled = { !isActive },
            )
            print(pcm, span)
        } catch (_: SongUnavailableException) {
            null
        } catch (_: AudioDecodeException) {
            null
        }
    }

    /** 沒辦法聽是 null；檔案在指紋開始之前就結束，當成完全不像 */
    suspend fun compare(print: SongPrint, songUri: String, durationMs: Long): SongPrint.Match? {
        val span = print.searchSpan(durationMs) ?: return SongPrint.Match(0.0, 0)
        val other = print(songUri, span) ?: return null
        return withContext(Dispatchers.Default) { print.match(other) } ?: SongPrint.Match(0.0, 0)
    }

    companion object {
        /** [pcm] 要蓋得住範圍 */
        fun print(pcm: DecodedPcm, startMs: Long, endMs: Long): SongPrint? = print(pcm, SongPrint.span(startMs, endMs))

        private fun print(pcm: DecodedPcm, span: LongRange): SongPrint? {
            val rate = pcm.sampleRate
            val frames = pcm.frameCount.toLong()
            val from = (usToFrames(span.first * 1000, rate) - pcm.startFrame).coerceIn(0, frames)
            val to = (usToFrames((span.last + 1) * 1000, rate) - pcm.startFrame).coerceIn(from, frames)
            if (to <= from) return null
            val slice = pcm.samples.duplicate()
            slice.limit(to.toInt() * DecodedPcm.CHANNELS).position(from.toInt() * DecodedPcm.CHANNELS)
            return SongPrint.of(
                AnalysisAudio.fromPcm16(slice, DecodedPcm.CHANNELS, rate),
                framesToUs(pcm.startFrame + from, rate) / 1000,
            )
        }
    }
}
