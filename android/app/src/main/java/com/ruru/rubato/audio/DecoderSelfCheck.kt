package com.ruru.rubato.audio

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import com.ruru.rubato.core.audio.DecoderOffset
import com.ruru.rubato.core.audio.PulseLocator
import java.io.IOException

/**
 * MP3 開頭偏移的自我檢查（D-30）：解一次內建的參考 MP3，量脈衝落在哪，和預期的差距就是解碼器修正值。
 *
 * 參考檔還沒做：要用 LAME 編碼、在 [EXPECTED_PULSE_FRAME] 放一個脈衝，放在 `assets/[REFERENCE_ASSET]`。
 * 檔案不在時 [measure] 回 null，解碼照常用修正值 0（等於完全交給系統修）。
 */
class DecoderSelfCheck(
    private val context: Context,
    private val decoder: AudioFileDecoder = AudioFileDecoder(context),
) {
    /** 存的修正值還能不能用：解碼器名稱、Android 版本、系統版本都一樣才算（data-model `decoder_offset_v1`）。 */
    fun isStillValid(stored: DecoderOffset?): Boolean {
        val name = AudioFileDecoder.preferredDecoderName(MediaFormat.MIMETYPE_AUDIO_MPEG) ?: return false
        return stored != null && stored.isValidFor(name, Build.VERSION.SDK_INT, Build.FINGERPRINT)
    }

    /** 量一次；參考檔不在、解不出來、脈衝不夠清楚都回 null（不要存）。會花一點時間，在背景執行緒呼叫。 */
    fun measure(nowMillis: Long = System.currentTimeMillis()): DecoderOffset? {
        if (!hasReferenceAsset()) return null
        val pcm = try {
            decoder.decode(AudioSource.Asset(REFERENCE_ASSET), 0, REFERENCE_DECODE_US)
        } catch (_: IOException) {
            return null
        }
        val name = pcm.decoderName ?: return null
        val found = PulseLocator.locate(pcm.samples.duplicate(), 2) ?: return null
        return DecoderOffset(
            decoderName = name,
            sdk = Build.VERSION.SDK_INT,
            fingerprint = Build.FINGERPRINT,
            offsetFrames = PulseLocator.offsetFrames(found, EXPECTED_PULSE_FRAME),
            measuredAt = nowMillis,
        )
    }

    private fun hasReferenceAsset(): Boolean = try {
        context.assets.open(REFERENCE_ASSET).close()
        true
    } catch (_: IOException) {
        false
    }

    companion object {
        const val REFERENCE_ASSET = "audio/decoder_reference.mp3"

        /** 參考檔的脈衝放在第幾個樣本（44.1 kHz 的 0.5 秒）；做參考檔時照這個值放 */
        const val EXPECTED_PULSE_FRAME = 22_050

        private const val REFERENCE_DECODE_US = 1_000_000L
    }
}
