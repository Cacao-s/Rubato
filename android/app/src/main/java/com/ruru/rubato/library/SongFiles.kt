package com.ruru.rubato.library

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.edit.SongSources
import com.ruru.rubato.play.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 歌讀不讀得到（S1、S14 執行時查，不存，data-model〈歌和遊戲的對應〉）；App 內建的歌（`asset`）永遠讀得到 */
object SongAccess {
    fun isReadable(context: Context, songUri: String?): Boolean {
        if (songUri == null) return false
        return when (val source = SongSources.decode(songUri)) {
            is AudioSource.Asset -> true
            is AudioSource.ContentUri -> try {
                context.contentResolver.openAssetFileDescriptor(source.uri, "r")?.use { true } ?: false
            } catch (_: Exception) {
                false
            }
            is AudioSource.FilePath -> java.io.File(source.path).canRead()
        }
    }
}

/** 封面（UQ-08）：執行時從歌的標籤讀，沒有就回 null，畫面用預設圖。讀過的（包含沒有封面）留著，總共不超過 [CACHE_BYTES] */
object CoverLoader {
    private const val MAX_EDGE = 320
    private const val CACHE_BYTES = 16 shl 20

    private class Cover(val image: ImageBitmap?)

    private val readers = Dispatchers.IO.limitedParallelism(4)
    private val covers = object : LruCache<String, Cover>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Cover) = value.image?.asAndroidBitmap()?.allocationByteCount ?: 100
    }

    fun loaded(songUri: String?): ImageBitmap? = songUri?.let { covers[it]?.image }

    suspend fun load(context: Context, songUri: String?): ImageBitmap? = songUri?.let { load(it) { read(context, it) } }

    suspend fun loadDefault(context: Context, themeId: String): ImageBitmap? = load("theme:$themeId") { AppTheme.loadCover(context, themeId) }

    private suspend fun load(key: String, read: () -> Bitmap?): ImageBitmap? {
        covers[key]?.let { return it.image }
        return withContext(readers) {
            try {
                (covers[key] ?: Cover(read()?.asImageBitmap()).also { covers.put(key, it) }).image
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun read(context: Context, songUri: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            when (val source = SongSources.decode(songUri)) {
                is AudioSource.Asset -> context.assets.openFd(source.path).use {
                    retriever.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                is AudioSource.ContentUri -> retriever.setDataSource(context, source.uri)
                is AudioSource.FilePath -> retriever.setDataSource(source.path)
            }
            val bytes = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= MAX_EDGE && bounds.outHeight / (sample * 2) >= MAX_EDGE) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }
}

/** 檔案挑選器選的歌要長期存取權限（D-09）；每個 App 有上限：Android 10 以下 128 筆、11 以上 512 筆 */
object UriPermissions {
    val limit: Int get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) 512 else 128

    /** 接近上限就提醒（S2：建議改用音樂清單） */
    fun isNearLimit(context: Context): Boolean = used(context) >= limit * 9 / 10

    fun used(context: Context): Int = context.contentResolver.persistedUriPermissions.size

    /** 回傳 false 是沒拿到（上限滿了或這個來源不給長期權限）；還是可以建立遊戲，只是之後可能找不到音樂 */
    fun take(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        false
    }

    /** 沒有別的遊戲在用這個位置時釋放（刪除、重新指定之後） */
    fun release(context: Context, songUri: String?) {
        if (songUri == null || songUri.startsWith("asset:")) return
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(songUri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
    }
}

/** 歌對不上（D-70、design S16）：歌名或長度和關卡記的不一樣，或聽過兩份音樂，不是同一首 */
data class SongMismatch(val titleDiffers: Boolean, val durationDiffers: Boolean, val soundDiffers: Boolean = false)

object SongMatch {
    /** 長度差超過這個值就提醒；容許值試玩定（design S16），先用 2 秒 */
    const val DURATION_TOLERANCE_MS = 2_000L

    /** 歌名只比兩邊都有標籤的（去前後空白、不分大小寫）；有一邊沒有，就只比長度 */
    fun check(oldTitle: String?, oldDurationMs: Long, newTagTitle: String?, newDurationMs: Long): SongMismatch? {
        val titleDiffers = oldTitle != null && newTagTitle != null && !oldTitle.trim().equals(newTagTitle.trim(), ignoreCase = true)
        val durationDiffers = abs(oldDurationMs - newDurationMs) > DURATION_TOLERANCE_MS
        return if (titleDiffers || durationDiffers) SongMismatch(titleDiffers, durationDiffers) else null
    }
}

/** 選的檔案是不是關卡當初用的那首歌；[Fits] 的 [Fits.offsetMs] 是節奏點要往後移多少 */
sealed interface SongVerdict {
    data class Fits(override val offsetMs: Long) : SongVerdict
    data class Differs(override val mismatch: SongMismatch) : SongVerdict

    val mismatch: SongMismatch? get() = null
    val offsetMs: Long get() = 0

    companion object {
        const val SURELY_SAME = 0.85
        const val LIKELY_SAME = 0.7
        const val SURELY_DIFFERENT = 0.5
        const val ALIGNED_MS = 10L

        /** [metadata] 是歌名、長度比出來的結果；[heard] 是 null 表示沒有指紋可以比 */
        fun of(metadata: SongMismatch?, heard: SongPrint.Match?): SongVerdict {
            val byName = metadata?.let(::Differs) ?: Fits(0)
            if (heard == null) return byName
            if (heard.likeness >= if (metadata == null) LIKELY_SAME else SURELY_SAME) {
                return Fits(if (abs(heard.offsetMs) <= ALIGNED_MS) 0 else heard.offsetMs)
            }
            if (heard.likeness >= SURELY_DIFFERENT) return byName
            return Differs(SongMismatch(metadata?.titleDiffers == true, metadata?.durationDiffers == true, soundDiffers = true))
        }
    }
}
