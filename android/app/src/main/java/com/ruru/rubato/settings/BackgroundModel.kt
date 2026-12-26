package com.ruru.rubato.settings

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.db.BackgroundStore
import com.ruru.rubato.play.PlayPicture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 玩家自己的背景圖：在 S19 選，在 S5 畫 */
class BackgroundModel(private val scope: CoroutineScope, private val settings: SettingsState, private val store: BackgroundStore) {
    /** S19 用的小圖，沒有模糊；沒有圖是 null */
    var preview: Bitmap? by mutableStateOf(null)
        private set

    /** [loadPreview] 看過了沒 */
    var loaded: Boolean by mutableStateOf(false)
        private set
    var busy: Boolean by mutableStateOf(false)
        private set

    /** 上次選的檔案不是圖片，或存不進去 */
    var failed: Boolean by mutableStateOf(false)
        private set

    /** 遊玩畫面要畫的圖；null 是照主題的背景 */
    var picture: PlayPicture? = null
        private set
    private var preparedBlur: Int? = null

    fun loadPreview(): Job = scope.launch {
        preview = attempt { store.load()?.let { PictureCodec.image(it, PictureCodec.PREVIEW_MAX_EDGE) } }
        loaded = true
    }

    /** 存成所有遊戲的背景，並且打開 */
    fun choose(photo: () -> ByteArray?): Job = scope.launch {
        busy = true
        try {
            val image = attempt {
                photo()?.let(PictureCodec::stored)?.let { jpeg ->
                    store.save(jpeg)
                    PictureCodec.image(jpeg, PictureCodec.PREVIEW_MAX_EDGE)
                }
            }
            failed = image == null
            if (image == null) return@launch
            preview = image
            release()
            settings.setBackground(settings.game.background.copy(on = true))
        } finally {
            busy = false
        }
    }

    fun remove(): Job = scope.launch {
        attempt { store.delete() } ?: return@launch
        settings.setBackground(settings.game.background.copy(on = false))
        preview = null
        failed = false
        release()
    }

    fun forgetFailure() {
        failed = false
    }

    /** 讀圖、模糊都在這裡做完，遊玩畫面只管畫 */
    suspend fun prepare() {
        val wanted = settings.game.background
        if (!wanted.on) return release()
        val dim = wanted.dim / 100f
        if (preparedBlur == wanted.blur) {
            picture = picture?.let { PlayPicture(it.image, dim) }
            return
        }
        val image = attempt {
            store.load()?.let { PictureCodec.image(it, PictureCodec.STORED_MAX_EDGE) }?.let { PictureCodec.blurred(it, wanted.blur) }
                ?.let { it.copy(Bitmap.Config.HARDWARE, false) ?: it }
        }
        picture = image?.let { PlayPicture(it, dim) }
        preparedBlur = image?.let { wanted.blur }
    }

    private fun release() {
        picture = null
        preparedBlur = null
    }

    /** 兩張圖都放掉 */
    fun reset() {
        release()
        preview = null
        loaded = false
    }

    private suspend fun <T> attempt(body: () -> T): T? = withContext(Dispatchers.Default) {
        try {
            body()
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
