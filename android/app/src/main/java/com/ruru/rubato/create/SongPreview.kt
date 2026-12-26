package com.ruru.rubato.create

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.audio.MusicPlayer
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RangePreview { START, END }

/** The whole song of a range control: its waveform and the two listen buttons. S3 and S31 share it. */
class SongPreview(private val context: Context, private val scope: CoroutineScope, private val takeSound: () -> Boolean) {
    /** Fills up from the left while the song is being read */
    var waveform: FloatArray? by mutableStateOf(null)
        private set

    /** 0～1 while the song is being read; null otherwise */
    var progress: Float? by mutableStateOf(null)
        private set
    var unreadable: Boolean by mutableStateOf(false)
        private set

    /** Set from the press of a listen button on, a moment before anything is heard */
    var previewing: RangePreview? by mutableStateOf(null)
        private set

    /** Why a listen button did not play. Gone at the next press. */
    var notice: UiText? by mutableStateOf(null)
        private set

    private var source: AudioSource? by mutableStateOf(null)
    private var job: Job? = null
    private var listening: Job? = null
    private var player: MusicPlayer? = null

    /** The piece heard last, for listening to it again */
    private var piece: DecodedPcm? = null

    val canPreview: Boolean get() = source != null

    fun read(source: AudioSource, durationMs: Long) {
        release()
        this.source = source
        unreadable = false
        progress = 0f
        job = scope.launch {
            try {
                coroutineScope {
                    val shown = this
                    withContext(Dispatchers.Default) {
                        AudioFileDecoder(context).waveform(source, durationMs, WAVEFORM_BUCKETS, { !isActive }) { peaks, done ->
                            shown.launch {
                                waveform = peaks
                                progress = done
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                unreadable = waveform == null
            }
            progress = null
        }
    }

    /** Plays the start of the range, or its last five seconds; the same button stops it */
    fun toggle(which: RangePreview, startMs: Long, endMs: Long) {
        if (previewing == which) {
            stop()
            return
        }
        val source = source ?: return
        stop()
        previewing = which
        val fromMs = if (which == RangePreview.START) startMs else maxOf(startMs, endMs - PREVIEW_END_MS)
        listening = scope.launch {
            val pcm = piece(source, fromMs, endMs) ?: return@launch fail(R.string.s1_msg_unreadable)
            if (!takeSound()) return@launch fail(R.string.s5_call_notice)
            val player = MusicPlayer(pcm).also { player = it }
            player.playFrom(fromMs * 1000)
            while (player.songTimeAt(System.nanoTime()) / 1000 < endMs) delay(50)
            stop()
        }
    }

    private suspend fun piece(source: AudioSource, fromMs: Long, toMs: Long): DecodedPcm? {
        piece?.let { if (it.startUs <= fromMs * 1000 && it.endUs >= toMs * 1000) return it }
        piece = null
        piece = try {
            withContext(Dispatchers.Default) { AudioFileDecoder(context).excerpt(source, fromMs * 1000, toMs * 1000) { !isActive } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return piece
    }

    private fun fail(reason: Int) {
        stop()
        notice = UiText(reason)
    }

    fun stop() {
        listening?.cancel()
        listening = null
        player?.release()
        player = null
        previewing = null
        notice = null
    }

    fun release() {
        stop()
        job?.cancel()
        job = null
        source = null
        progress = null
        waveform = null
        piece = null
    }

    companion object {
        const val WAVEFORM_BUCKETS = 1000
        const val PREVIEW_END_MS = 5_000L
    }
}
