package com.ruru.rubato.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.core.Rank
import com.ruru.rubato.create.clock
import com.ruru.rubato.db.GameListItem
import com.ruru.rubato.db.ListSort
import com.ruru.rubato.edit.ChartChanged
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.prototype.DevTools
import com.ruru.rubato.settings.ScrollHintColumn
import com.ruru.rubato.settings.SettingsPage
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.Screen
import com.ruru.rubato.ui.TextButton
import com.ruru.rubato.ui.rankLabel
import java.util.Locale

@Composable
private fun ListSort.label(): String = stringResource(
    when (this) {
        ListSort.PLAYED -> R.string.s1_sort_recent
        ListSort.CREATED -> R.string.s1_sort_created
        ListSort.TITLE -> R.string.s1_sort_title
        ListSort.DIFFICULTY -> R.string.s1_sort_difficulty
    },
)

fun scoreText(score: Long): String = String.format(Locale.US, "%07d", score)

fun rankText(rank: Rank?): String = rank?.let { rankLabel(it) } ?: "－"

/** 封面（UQ-08）：執行時從 MP3 標籤讀，沒有封面或讀不到用目前主題的預設封面，預設封面也讀不到才畫 ♪ */
@Composable
fun CoverImage(songUri: String?, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val cover by produceState(CoverLoader.loaded(songUri), songUri) { value = CoverLoader.load(context, songUri) }
    val themeId = AppTheme.colors.id
    val defaultCover by produceState<ImageBitmap?>(null, themeId) { value = CoverLoader.loadDefault(context, themeId) }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = cover ?: defaultCover
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Text("♪", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** S1 我的遊戲（UQ-01：左邊清單、右邊詳細）。原型的入口收進右上角不顯眼的「⋮」除錯選單 */
@Composable
fun GamesScreen(vm: AppViewModel) {
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> vm.onLevelFilePicked(uri) }
    val pickSong = { vm.openSongPicker(PickMode.NewGame) }
    Box(Modifier.fillMaxSize()) {
        GamesContent(vm, pickSong) { importPicker.launch(arrayOf("*/*")) }
        // 浮在左邊清單的下方：不佔版面，也不蓋住右邊詳細區和底部的動作按鈕
        BottomNotice(vm.message, onDismiss = vm::dismissMessage)
    }
}

@Composable
private fun GamesContent(vm: AppViewModel, pickSong: () -> Unit, importLevel: () -> Unit) {
    val selected = vm.list.firstOrNull { it.id == vm.selectedId }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(24.dp))
            SortMenu(vm)
            Spacer(Modifier.weight(1f))
            if (vm.loadingSong) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
            OutlinedButton(onClick = pickSong, enabled = !vm.loadingSong) { Text(stringResource(R.string.s1_add)) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = importLevel) { Text(stringResource(R.string.s12_import)) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { vm.openSettings() }) { Text(stringResource(R.string.settings_title)) }
            if (DevTools.enabled) DebugMenu(vm)
        }
        if (vm.nearPermissionLimit) {
            Text(stringResource(R.string.s1_near_limit), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            vm.listError -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.s1_load_failed))
                Button(onClick = vm::reload) { Text(stringResource(R.string.common_retry)) }
            }
            !vm.listLoaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            vm.list.isEmpty() -> EmptyState(pickSong, onRestore = { vm.openSettings(SettingsPage.BACKUP) }, onImport = importLevel, enabled = !vm.loadingSong)
            else -> Row(Modifier.fillMaxSize().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(vm.list, key = { it.id }) { item ->
                        GameRow(item, vm.missingIds.contains(item.id), item.id == vm.selectedId, vm.list) { vm.selectedId = item.id }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (selected != null) GameDetail(vm, selected)
                }
            }
        }
    }
}

@Composable
private fun SortMenu(vm: AppViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(stringResource(R.string.s1_sort_label, vm.sort.label())) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in ListSort.entries) {
                DropdownMenuItem(text = { Text(option.label()) }, onClick = { vm.chooseSort(option); open = false })
            }
        }
    }
}

/** 原型的入口（試玩設定、量測、測試譜面）：之後要拿掉時整個選單刪掉就好 */
@Composable
private fun DebugMenu(vm: AppViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("⋮", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.s1_menu_play_settings)) }, onClick = { open = false; vm.go(Screen.SETTINGS) })
            DropdownMenuItem(text = { Text(stringResource(R.string.s1_menu_measure)) }, onClick = { open = false; vm.go(Screen.MEASURE) })
            DropdownMenuItem(text = { Text(stringResource(R.string.s1_menu_demo_chart)) }, onClick = { open = false; vm.playDemo() })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyState(onPick: () -> Unit, onRestore: () -> Unit, onImport: () -> Unit, enabled: Boolean) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.s1_empty_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.s1_empty_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onPick, enabled = enabled) { Text(stringResource(R.string.s1_pick_song)) }
        Spacer(Modifier.height(24.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally)) {
            Lead(stringResource(R.string.s1_empty_restore_lead), stringResource(R.string.s13_restore_title), onRestore)
            Lead(stringResource(R.string.s1_empty_import_lead), stringResource(R.string.s12_import_title), onImport)
        }
    }
}

@Composable
private fun Lead(question: String, answer: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(question, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onClick) { Text(answer) }
    }
}

@Composable
private fun GameRow(item: GameListItem, missing: Boolean, selected: Boolean, all: List<GameListItem>, onClick: () -> Unit) {
    val sameSong = all.count { it.id != item.id && it.song?.uri != null && it.song.uri == item.song?.uri } > 0
    val note = when {
        missing -> stringResource(R.string.s1_note_missing)
        sameSong -> "${clock(item.rangeStartMs)}–${clock(item.rangeEndMs)}"
        item.best == null -> stringResource(R.string.s1_note_unplayed)
        else -> null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(item.song?.uri, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.displayTitle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(item.artist, note).joinToString(" · ").ifEmpty { " " },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text("${item.difficulty}", Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(rankText(item.best?.rank), Modifier.width(36.dp), color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun GameDetail(vm: AppViewModel, item: GameListItem) {
    var confirmDelete by remember(item.id) { mutableStateOf(false) }
    val missing = vm.missingIds.contains(item.id)
    Column(Modifier.fillMaxSize()) {
        ScrollHintColumn(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                // 找不到音樂時讀不到封面，只會是預設圖：縮小一點，連「關卡改過」在內，Pixel 4 橫拿也不用捲動
                CoverImage(item.song?.uri, if (missing) 64.dp else 96.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(item.displayTitle(), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    item.artist?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(
                        stringResource(R.string.s1_range, clock(item.rangeStartMs), clock(item.rangeEndMs), clock(item.rangeEndMs - item.rangeStartMs)),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(if (missing) 8.dp else 12.dp))
            Text(stringResource(R.string.common_difficulty, item.difficulty), style = MaterialTheme.typography.titleMedium)
            val best = item.best
            if (best == null) {
                Text(stringResource(R.string.s1_best_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(
                    stringResource(R.string.s1_best, rankText(best.rank), scoreText(best.score), best.maxCombo),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (item.chartChanged) Text(stringResource(R.string.common_chart_changed), color = Color(AppTheme.GOOD))
            }
        }
        // 找不到音樂：說明和補救的「重新指定音樂」跟動作按鈕一起固定在底部，不用捲動就看得到。
        // 說明只排一行、上下不另外留白（按鈕本身的觸控範圍已經隔開），上面捲動的部分才留得下難度和最佳
        if (missing) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.s1_missing_detail),
                    color = Color(AppTheme.GOOD),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                OutlinedButton(onClick = { vm.openReassignPicker(item.id) }) {
                    Text(stringResource(R.string.s1_reassign), maxLines = 1)
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { vm.openPrepare(item.id) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_start)) }
            OutlinedButton(onClick = { vm.openEditor(item.id) }) { Text(stringResource(R.string.s1_edit)) }
            OutlinedButton(onClick = { vm.openShare(item.id) }) { Text(stringResource(R.string.s12_share)) }
            OutlinedButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.s1_delete)) }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.s1_delete_title, item.displayTitle())) },
            text = { Text(stringResource(R.string.s1_delete_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.deleteGame(item.id) }) { Text(stringResource(R.string.s1_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** 清單、對話框顯示的歌名：沒有歌名也沒有檔名時用翻譯過的字串（data-model `game`） */
@Composable
fun GameListItem.displayTitle(): String = title ?: stringResource(R.string.common_untitled)
