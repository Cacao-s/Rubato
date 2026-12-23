package com.ruru.rubato.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.R
import com.ruru.rubato.core.audio.HitSound
import com.ruru.rubato.core.judge.Grade
import java.io.IOException

/** 節奏點、背景的畫法：每套主題選一種；圖片素材（D-24）到了之後，這裡只留程式畫不出來的部分 */
enum class ThemeArt { STAR_TRAIL, FIRST_SNOW }

/**
 * 一套主題的配色與畫法。[id] 存在設定表的 `theme_id`，不帶顯示名稱；
 * 一般畫面用亮底還是暗底由 [bright] 決定（App 畫面上不出現這種說法）。
 */
class ThemeColors(
    val id: String,
    val art: ThemeArt,
    val bright: Boolean,
    val bgTop: Int,
    val bgBottom: Int,
    val judgeLine: Int,
    /** 判定線範圍外疊的一層深色（使用者 2026-12-22：範圍內維持背景，範圍外調深，不畫邊界線） */
    val outsideSweep: Int,
    val tap: Int,
    val hold: Int,
    val line: Int,
    val perfect: Int,
    val great: Int,
    val good: Int,
    val miss: Int,
    val hud: Int,
    val subtle: Int,
    val accent: Int,
    val onAccent: Int,
    /** 分數、連擊、判定文字的字型（D-26）；可變字型，字重在畫的地方指定 */
    val fontRes: Int,
)

/**
 * 目前選的主題（D-25）。設定的 `theme_id` 一變就換，所有讀 [AppTheme] 顏色的 Composable 都會跟著重組；
 * 遊玩畫面在開始時讀一次。主題包（`shared/themes/`）做好之前，配色寫在程式裡。
 */
object AppTheme {
    const val NEXT_PASS_ALPHA = 0.35f

    val starTrail = ThemeColors(
        id = "theme_1", art = ThemeArt.STAR_TRAIL, bright = false,
        bgTop = StarTrailTheme.BG_TOP, bgBottom = StarTrailTheme.BG_BOTTOM, judgeLine = StarTrailTheme.JUDGE_LINE,
        outsideSweep = StarTrailTheme.OUTSIDE_SWEEP,
        tap = StarTrailTheme.TAP, hold = StarTrailTheme.HOLD, line = StarTrailTheme.LINE,
        perfect = StarTrailTheme.PERFECT, great = StarTrailTheme.GREAT, good = StarTrailTheme.GOOD, miss = StarTrailTheme.MISS,
        hud = StarTrailTheme.HUD, subtle = StarTrailTheme.SUBTLE, accent = StarTrailTheme.ACCENT, onAccent = StarTrailTheme.BG_TOP,
        fontRes = R.font.outfit,
    )

    val firstSnow = ThemeColors(
        id = "theme_2", art = ThemeArt.FIRST_SNOW, bright = true,
        bgTop = FirstSnowTheme.BG_TOP, bgBottom = FirstSnowTheme.BG_BOTTOM, judgeLine = FirstSnowTheme.JUDGE_LINE,
        outsideSweep = FirstSnowTheme.OUTSIDE_SWEEP,
        tap = FirstSnowTheme.TAP, hold = FirstSnowTheme.HOLD, line = FirstSnowTheme.LINE,
        perfect = FirstSnowTheme.PERFECT, great = FirstSnowTheme.GREAT, good = FirstSnowTheme.GOOD, miss = FirstSnowTheme.MISS,
        hud = FirstSnowTheme.HUD, subtle = FirstSnowTheme.SUBTLE, accent = FirstSnowTheme.ACCENT, onAccent = FirstSnowTheme.ON_ACCENT,
        fontRes = R.font.josefin_sans,
    )

    /** 清單的第一個是預設主題（`theme_id` 是空的或找不到時用它） */
    val all: List<ThemeColors> = listOf(starTrail, firstSnow)

    var colors: ThemeColors by mutableStateOf(starTrail)
        private set

    fun byId(id: String?): ThemeColors = all.firstOrNull { it.id == id } ?: starTrail

    fun select(id: String?) {
        colors = byId(id)
    }

    val BG_TOP: Int get() = colors.bgTop
    val BG_BOTTOM: Int get() = colors.bgBottom
    val JUDGE_LINE: Int get() = colors.judgeLine
    val OUTSIDE_SWEEP: Int get() = colors.outsideSweep
    val TAP: Int get() = colors.tap
    val HOLD: Int get() = colors.hold
    val LINE: Int get() = colors.line
    val PERFECT: Int get() = colors.perfect
    val GREAT: Int get() = colors.great
    val GOOD: Int get() = colors.good
    val MISS: Int get() = colors.miss
    val HUD: Int get() = colors.hud
    val SUBTLE: Int get() = colors.subtle
    val ACCENT: Int get() = colors.accent

    fun gradeColor(grade: Grade): Int = when (grade) {
        Grade.PERFECT -> PERFECT
        Grade.GREAT -> GREAT
        Grade.GOOD -> GOOD
        Grade.MISS -> MISS
    }

    /** 分數、連擊、判定文字的字重（可變字型的 `wght` 軸） */
    const val FONT_WEIGHT = 600

    /** Canvas 畫字用：目前主題的字型（Outfit 或 Josefin Sans）；中文字照系統字型補 */
    fun typeface(context: Context): Typeface = context.resources.getFont(colors.fontRes)

    /** Compose 用：同一個字型，字重固定 [FONT_WEIGHT] */
    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    val fontFamily: FontFamily
        get() = FontFamily(Font(colors.fontRes, FontWeight(FONT_WEIGHT), variationSettings = FontVariation.Settings(FontVariation.weight(FONT_WEIGHT))))

    fun gradeText(grade: Grade): String = StarTrailTheme.gradeText(grade)

    /**
     * 背景圖的位置（D-24、D-25）：`assets/themes/<主題 id>/background.webp`，16:9。
     * 有檔案就用它代替程式畫的背景和兩側裝飾；沒有回 null。星軌有（`tools/themes/gen_bg_star_trails.py` 畫的），初雪用程式畫、沒有圖。
     * 遊玩在開始前解一次（2560×1440 約 14.7 MB），直接解到顯示記憶體（HARDWARE）：App 記憶體不多留一份，第一格也不用再上傳。
     * 只能畫在硬體加速的 Canvas 上（遊玩畫面的 `lockHardwareCanvas`）。
     */
    fun loadBackground(context: Context, id: String = colors.id): Bitmap? =
        decodeBackground(context, id, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE })

    /** 預設封面（MP3 沒有封面時用）：`assets/themes/<主題 id>/cover.webp`，約 256×256；沒有檔案回 null */
    fun loadCover(context: Context, id: String = colors.id): Bitmap? = try {
        context.assets.open("themes/$id/cover.webp").use { BitmapFactory.decodeStream(it) }
    } catch (_: IOException) {
        null
    }

    /** S9 的主題縮圖：同一張背景圖縮小 4 倍解（640×360，design-style〈主題包的圖片與尺寸上限〉）；沒有圖回 null */
    fun loadBackgroundThumbnail(context: Context, id: String): Bitmap? =
        decodeBackground(context, id, BitmapFactory.Options().apply { inSampleSize = 4 })

    private fun decodeBackground(context: Context, id: String, options: BitmapFactory.Options): Bitmap? = try {
        context.assets.open("themes/$id/background.webp").use { BitmapFactory.decodeStream(it, null, options) }
    } catch (_: IOException) {
        null
    }

    /**
     * 主題的打擊音效（D-25）：`assets/themes/<主題 id>/hit.wav`，16-bit PCM；沒有就回 null，用預設的短音。
     * [sampleRate] 是輸出端的取樣率。
     */
    fun loadHitSound(context: Context, sampleRate: Int, id: String = colors.id): HitSound? = try {
        val wav = parseWav16(context.assets.open("themes/$id/hit.wav").use { it.readBytes() })
        wav?.let { HitSound.fromPcm16(it.samples, it.channelCount, it.sampleRate, sampleRate) }
    } catch (_: IOException) {
        null
    }
}

class Wav16(val samples: ShortArray, val channelCount: Int, val sampleRate: Int)

/** 讀 16-bit PCM 的 WAV；格式不對回 null */
fun parseWav16(bytes: ByteArray): Wav16? {
    fun u16(i: Int) = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
    fun u32(i: Int) = u16(i) or (u16(i + 2) shl 16)
    if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" || String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
    var channels = 0
    var rate = 0
    var bits = 0
    var pos = 12
    while (pos + 8 <= bytes.size) {
        val name = String(bytes, pos, 4, Charsets.US_ASCII)
        val size = u32(pos + 4)
        val body = pos + 8
        if (name == "fmt " && body + 16 <= bytes.size) {
            if (u16(body) != 1) return null
            channels = u16(body + 2)
            rate = u32(body + 4)
            bits = u16(body + 14)
        } else if (name == "data") {
            if (channels < 1 || rate <= 0 || bits != 16) return null
            val length = minOf(size, bytes.size - body) / 2
            val out = ShortArray(length) { u16(body + it * 2).toShort() }
            return Wav16(out, channels, rate)
        }
        pos = body + size + (size and 1)
    }
    return null
}
