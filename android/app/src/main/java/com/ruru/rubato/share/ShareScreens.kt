package com.ruru.rubato.share

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.library.displayTitle
import com.ruru.rubato.create.clock
import com.ruru.rubato.db.GameDerived
import com.ruru.rubato.library.BottomNotice
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.TextButton
import kotlinx.coroutines.launch

/** S12 分享（對話框，從 S1 的「分享」進來）：「傳給朋友」開系統分享畫面，「存成檔案」開系統儲存畫面（F11） */
@Composable
fun ShareDialog(vm: AppViewModel) {
    val game = vm.sharing ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(LevelTransfer.MIME)) { uri ->
        vm.saveLevelTo(game.id, uri)
    }
    AlertDialog(
        onDismissRequest = vm::closeShare,
        title = { Text(stringResource(R.string.s12_share_title, game.displayTitle())) },
        text = { Text(stringResource(R.string.s12_share_body)) },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        vm.shareIntent(game.id)?.let(context::startActivity)
                        vm.closeShare()
                    }
                },
            ) { Text(stringResource(R.string.s12_send)) }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        val name = vm.levelFileName(game.id)
                        if (name == null) vm.closeShare() else saver.launch(name)
                    }
                },
            ) { Text(stringResource(R.string.s12_save_file)) }
        },
    )
}

/** S12 匯入（畫面）：讀進來的朋友的關卡，加上選自己手機裡的歌（UQ-05：也可以先匯入，之後再選歌） */
@Composable
fun ImportScreen(vm: AppViewModel) {
    val draft = vm.importDraft ?: return
    val level = draft.level
    val derived = androidx.compose.runtime.remember(level) { GameDerived.of(level.chart, level.rangeStartMs, level.rangeEndMs) }
    val song = level.song
    val created = draft.createdId
    val none = stringResource(R.string.s16_no_title)
    // 結果提示（已加入我的遊戲、匯入失敗）浮在左下角，幾秒後自己消失，和 S1、S2、S13 一樣（design〈共通版面〉）
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
            PageHeader(stringResource(R.string.s12_import_title), vm::closeImport)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.s12_friend_level), style = MaterialTheme.typography.titleMedium)
                Text(
                    listOfNotNull(
                        song.title ?: song.fileName?.substringBeforeLast('.') ?: none,
                        song.artist,
                        stringResource(R.string.s12_original_length, clock(song.durationMs)),
                    ).joinToString(" · "),
                )
                Text(
                    stringResource(
                        R.string.s12_range_line,
                        clock(level.rangeStartMs),
                        clock(level.rangeEndMs),
                        clock(level.rangeEndMs - level.rangeStartMs),
                        derived.difficulty,
                        derived.maxSimul,
                    ),
                )
                Text(
                    stringResource(
                        R.string.s12_counts_line,
                        derived.tap + derived.hold + derived.line,
                        derived.tap,
                        derived.hold,
                        derived.line,
                    ),
                )
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.s12_your_song), style = MaterialTheme.typography.titleMedium)
                val picked = draft.song
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    if (picked == null) {
                        Text(stringResource(R.string.s12_not_picked), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val verdict = when {
                            draft.listening -> R.string.s12_listening
                            draft.verdict?.mismatch?.soundDiffers == true -> R.string.s12_match_sound
                            draft.verdict?.mismatch != null -> R.string.s12_match_differs
                            (draft.verdict?.offsetMs ?: 0L) != 0L -> R.string.s12_match_aligned
                            else -> R.string.s12_match_ok
                        }
                        Text(
                            stringResource(
                                R.string.s12_picked,
                                picked.title ?: picked.fileName?.substringBeforeLast('.') ?: none,
                                clock(picked.durationMs),
                                stringResource(verdict),
                            ),
                        )
                    }
                    if (created == null) {
                        OutlinedButton(onClick = vm::openImportSongPicker, enabled = !draft.busy) {
                            Text(stringResource(if (picked == null) R.string.s12_pick_song else R.string.common_other_song))
                        }
                    }
                }
                draft.sameSongTitle?.let { Text(stringResource(R.string.s12_same_song, it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Spacer(Modifier.height(16.dp))
                // 匯入前後的按鈕都靠右，左下角留給結果提示
                if (created != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                        OutlinedButton(onClick = vm::closeImport) { Text(stringResource(R.string.common_back_to_games)) }
                        Button(onClick = { vm.importedPlay(created) }) { Text(stringResource(R.string.common_start)) }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(onClick = { vm.confirmImport(withSong = false) }, enabled = !draft.busy) {
                            Text(stringResource(R.string.s12_import_later))
                        }
                        Spacer(Modifier.padding(horizontal = 6.dp))
                        Button(onClick = { vm.confirmImport(withSong = true) }, enabled = picked != null && !draft.busy && !draft.listening) {
                            Text(stringResource(R.string.s12_import_button))
                        }
                    }
                }
            }
        }
        BottomNotice(vm.message, onDismiss = vm::dismissMessage)
    }
}
