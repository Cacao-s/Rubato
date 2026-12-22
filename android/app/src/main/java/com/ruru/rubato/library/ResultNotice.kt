package com.ruru.rubato.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.ui.UiText
import kotlinx.coroutines.delay

/**
 * 一則結果提示。[problem] 是失敗或要注意的事，用提醒色；成功（還原完成、已匯出、音樂換好了）用一般文字色，
 * 不要看起來像錯誤。[detail] 附在後面，例如寫不進檔案時的系統訊息。
 * 每次顯示都建一個新的物件：同一句話再出現一次也會重新計時。
 */
@Immutable
class Notice(val text: UiText, val problem: Boolean, val detail: String? = null)

/**
 * 結果提示（design〈共通版面〉：在畫面下方出現幾秒就消失）：浮在內容上面，不佔版面，
 * 所以不會把 S1 詳細區的難度、最佳紀錄擠掉。時間到或點一下就關掉。
 */
@Composable
fun ResultNotice(notice: Notice, onDismiss: (Notice) -> Unit, modifier: Modifier = Modifier) {
    val text = notice.text.text() + notice.detail?.let { "（$it）" }.orEmpty()
    LaunchedEffect(notice) {
        delay(NoticeDuration.millis(text))
        onDismiss(notice)
    }
    Surface(
        onClick = { onDismiss(notice) },
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 6.dp,
    ) {
        Text(
            text,
            color = if (notice.problem) Color(AppTheme.GOOD) else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/**
 * 結果提示放在畫面下方、寬度一半（S1、S2、S13 共用）。預設靠左；
 * 左半邊底部有主要按鈕的畫面（S13 的「匯出」）傳 [end] = true 改靠右，免得蓋住按鈕。
 */
@Composable
fun BoxScope.BottomNotice(notice: Notice?, end: Boolean = false, onDismiss: (Notice) -> Unit) {
    if (notice == null) return
    val place = if (end) {
        Modifier.align(Alignment.BottomEnd).padding(start = 12.dp, end = 24.dp, bottom = 12.dp)
    } else {
        Modifier.align(Alignment.BottomStart).padding(start = 24.dp, end = 12.dp, bottom = 12.dp)
    }
    ResultNotice(notice, onDismiss = onDismiss, modifier = Modifier.fillMaxWidth(0.5f).then(place))
}

/** 提示停多久：照字數算，中文一個字比英文字母讀得慢，分開算；最短 4 秒、最長 10 秒 */
object NoticeDuration {
    const val MIN_MS = 4_000L
    const val MAX_MS = 10_000L
    private const val BASE_MS = 1_000L
    private const val IDEOGRAPH_MS = 140L
    private const val OTHER_MS = 45L

    fun millis(text: String): Long {
        var total = BASE_MS
        for (c in text) total += if (Character.isIdeographic(c.code)) IDEOGRAPH_MS else OTHER_MS
        return total.coerceIn(MIN_MS, MAX_MS)
    }
}
