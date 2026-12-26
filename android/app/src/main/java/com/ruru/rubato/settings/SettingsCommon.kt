package com.ruru.rubato.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.ui.UiSound
import com.ruru.rubato.ui.UiText
import java.util.Locale

/** 校正值顯示成帶正負號的數字，例如 `+24`、`-30`（design S9、S10：數字越大，判定越往後） */
fun formatOffset(ms: Int): String = String.format(Locale.ROOT, "%+d", ms)

/** 輸出裝置顯示的名字：手機喇叭不顯示型號；其他是「種類 產品名稱」（design S9、S10） */
fun outputName(device: OutputDevice?): UiText {
    if (device == null) return UiText(R.string.output_unknown)
    val kind = UiText(
        when (device.kind) {
            OutputKind.SPEAKER -> R.string.output_speaker
            OutputKind.WIRED -> R.string.output_wired
            OutputKind.BLUETOOTH -> R.string.output_bluetooth
            OutputKind.USB -> R.string.output_usb
            OutputKind.OTHER -> R.string.output_other
        },
    )
    return if (device.kind == OutputKind.SPEAKER || device.name.isBlank()) kind else UiText(R.string.output_named, kind, device.name)
}

@Composable
fun outputLabel(device: OutputDevice?): String = outputName(device).text()

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
}

/** 進下一頁的一列：右邊是現在的值 */
@Composable
fun DisclosureRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button) {
                UiSound.button()
                onClick()
            }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(painterResource(R.drawable.ic_open), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 0.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * 內容放不下就自己捲動。底下還有東西時，捲動區下緣畫一條細線，右下角寫「往下還有 ▼」。
 * 提示放在捲動區外面、不蓋內容；靠右、帶字，不會被看成某一項的選取記號。
 */
@Composable
fun ScrollHintColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Layout(
        contents = listOf(
            { Column(Modifier.fillMaxWidth().verticalScroll(scroll), content = content) },
            { ScrollHintBar(scroll.canScrollForward) },
        ),
        modifier = modifier,
    ) { (body, bar), constraints ->
        // 放得下就不留這條；放不下才留，捲到底時只把字藏起來，免得版面跳一下。
        // 用內容本身的高度判斷，不看捲動狀態：捲動狀態剛建立時當成放不下，提示條一佔位置就真的放不下，會一直留著
        val loose = constraints.copy(minHeight = 0)
        val fits = !constraints.hasBoundedHeight || body[0].maxIntrinsicHeight(constraints.maxWidth) <= constraints.maxHeight
        if (fits) {
            val content = body[0].measure(loose)
            layout(constraints.constrainWidth(content.width), constraints.constrainHeight(content.height)) { content.place(0, 0) }
        } else {
            val hint = bar[0].measure(loose)
            val content = body[0].measure(loose.copy(maxHeight = (constraints.maxHeight - hint.height).coerceAtLeast(0)))
            layout(constraints.constrainWidth(content.width), constraints.maxHeight) {
                content.place(0, 0)
                hint.place(0, constraints.maxHeight - hint.height)
            }
        }
    }
}

@Composable
private fun ScrollHintBar(more: Boolean) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = if (more) MaterialTheme.colorScheme.outline.copy(alpha = 0.5f) else Color.Transparent)
        Box(Modifier.fillMaxWidth().heightIn(min = 20.dp).then(if (more) Modifier else Modifier.alpha(0f).clearAndSetSemantics { }), contentAlignment = Alignment.CenterEnd) {
            Text("${stringResource(R.string.common_more_below)} ▼", color = color, style = MaterialTheme.typography.labelMedium)
        }
    }
}
