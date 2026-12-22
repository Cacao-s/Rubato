package com.ruru.rubato.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
 * 結果提示（design〈共通版面〉：在畫面下方出現幾秒就消失）：浮在內容上面，不佔版面，
 * 所以不會把 S1 詳細區的難度、最佳紀錄擠掉。時間到或點一下就關掉。
 */
@Composable
fun ResultNotice(message: UiText, onDismiss: (UiText) -> Unit, modifier: Modifier = Modifier) {
    val text = message.text()
    LaunchedEffect(message) {
        delay(NoticeDuration.millis(text))
        onDismiss(message)
    }
    Surface(
        onClick = { onDismiss(message) },
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 6.dp,
    ) {
        Text(text, color = Color(AppTheme.GOOD), modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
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
