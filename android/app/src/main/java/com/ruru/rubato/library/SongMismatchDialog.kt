package com.ruru.rubato.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.create.clock
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.TextButton

/** S16 歌對不上（D-70、design S16）：關卡記的和選的歌名、長度不同，可以照樣使用。重新指定音樂和匯入找歌共用 */
@Composable
fun SongMismatchDialog(vm: AppViewModel) {
    val prompt = vm.mismatchPrompt ?: return
    val dash = stringResource(R.string.s16_no_title)
    val title = stringResource(
        when {
            prompt.mismatch.soundDiffers -> R.string.s16_title_sound
            prompt.mismatch.titleDiffers -> R.string.s16_title_song
            else -> R.string.s16_title_length
        },
    )
    AlertDialog(
        onDismissRequest = vm::cancelMismatch,
        title = { Text(title) },
        text = {
            Column {
                Text(stringResource(R.string.s16_old, prompt.old.title ?: dash, clock(prompt.old.durationMs)))
                Text(stringResource(R.string.s16_new, prompt.info.tagTitle ?: dash, clock(prompt.info.durationMs)))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.s16_warning))
            }
        },
        confirmButton = { TextButton(onClick = vm::confirmMismatch) { Text(stringResource(R.string.s16_use_anyway)) } },
        dismissButton = { TextButton(onClick = vm::cancelMismatch) { Text(stringResource(R.string.common_other_song)) } },
    )
}
