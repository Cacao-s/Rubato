package com.ruru.rubato.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import java.util.Locale

/** 校正值顯示成帶正負號的數字，例如 `+24`、`-30`（design S9、S10：數字越大，判定越往後） */
fun formatOffset(ms: Int): String = String.format(Locale.ROOT, "%+d", ms)

/** 輸出裝置顯示的名字：手機喇叭不顯示型號；其他是「種類 產品名稱」（design S9、S10） */
@Composable
fun outputLabel(device: OutputDevice?): String {
    if (device == null) return stringResource(R.string.output_unknown)
    val kind = stringResource(
        when (device.kind) {
            OutputKind.SPEAKER -> R.string.output_speaker
            OutputKind.WIRED -> R.string.output_wired
            OutputKind.BLUETOOTH -> R.string.output_bluetooth
            OutputKind.USB -> R.string.output_usb
            OutputKind.OTHER -> R.string.output_other
        },
    )
    return if (device.kind == OutputKind.SPEAKER || device.name.isBlank()) kind else "$kind ${device.name}"
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
