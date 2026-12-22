package com.ruru.rubato.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.core.Rank
import com.ruru.rubato.create.clock
import com.ruru.rubato.db.GameListItem
import com.ruru.rubato.db.ListSort
import com.ruru.rubato.edit.ChartChanged
import com.ruru.rubato.play.StarTrailTheme
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.Screen
import com.ruru.rubato.ui.rankLabel
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun ListSort.label(): String = when (this) {
    ListSort.PLAYED -> "最近玩過"
    ListSort.CREATED -> "最近建立"
    ListSort.TITLE -> "歌名"
    ListSort.DIFFICULTY -> "難度"
}

fun scoreText(score: Long): String = String.format(Locale.US, "%07d", score)

fun rankText(rank: Rank?): String = rank?.let { rankLabel(it) } ?: "－"

/** 封面（UQ-08）：執行時從 MP3 標籤讀，沒有封面或讀不到用預設圖 */
@Composable
fun CoverImage(songUri: String?, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val cover by produceState<ImageBitmap?>(null, songUri) {
        value = withContext(Dispatchers.IO) { CoverLoader.load(context, songUri) }
    }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = cover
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> vm.onSongPicked(uri) }
    val pickSong = { vm.beginNew(); picker.launch(arrayOf("audio/*")) }
    val selected = vm.list.firstOrNull { it.id == vm.selectedId }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Rubato", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(24.dp))
            SortMenu(vm)
            Spacer(Modifier.weight(1f))
            if (vm.loadingSong) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
            OutlinedButton(onClick = pickSong, enabled = !vm.loadingSong) { Text("＋ 新增") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { vm.go(Screen.APP_SETTINGS) }) { Text(androidx.compose.ui.res.stringResource(R.string.settings_title)) }
            DebugMenu(vm)
        }
        vm.message?.let { Text(it, color = Color(StarTrailTheme.GOOD), modifier = Modifier.padding(vertical = 4.dp)) }
        if (vm.nearPermissionLimit) {
            Text("從檔案挑的歌快到手機的上限，建議改用音樂清單", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when {
            vm.listError -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("讀取遊戲清單失敗")
                Button(onClick = vm::reload) { Text("重試") }
            }
            !vm.listLoaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            vm.list.isEmpty() -> EmptyState(pickSong)
            else -> Row(Modifier.fillMaxSize().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(vm.list, key = { it.id }) { item ->
                        GameRow(item, vm.missingIds.contains(item.id), item.id == vm.selectedId, vm.list) { vm.selectedId = item.id }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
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
        TextButton(onClick = { open = true }) { Text("排序：${vm.sort.label()} ▾") }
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
            DropdownMenuItem(text = { Text("試玩設定") }, onClick = { open = false; vm.go(Screen.SETTINGS) })
            DropdownMenuItem(text = { Text("量測") }, onClick = { open = false; vm.go(Screen.MEASURE) })
            DropdownMenuItem(text = { Text("測試譜面（無聲，含畫線）") }, onClick = { open = false; vm.playDemo() })
        }
    }
}

@Composable
private fun EmptyState(onPick: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("還沒有遊戲", style = MaterialTheme.typography.headlineSmall)
        Text("從手機挑一首 MP3，App 會自動做成關卡", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onPick) { Text("＋ 選一首歌") }
    }
}

@Composable
private fun GameRow(item: GameListItem, missing: Boolean, selected: Boolean, all: List<GameListItem>, onClick: () -> Unit) {
    val sameSong = all.count { it.id != item.id && it.song?.uri != null && it.song.uri == item.song?.uri } > 0
    val note = when {
        missing -> "找不到音樂"
        item.best == null -> "還沒玩過"
        sameSong -> "${clock(item.rangeStartMs)}–${clock(item.rangeEndMs)}"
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
            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> vm.onSongPicked(uri) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }
    val missing = vm.missingIds.contains(item.id)
    Row(verticalAlignment = Alignment.Top) {
        CoverImage(item.song?.uri, 96.dp)
        Spacer(Modifier.width(16.dp))
        Column {
            Text(item.title, style = MaterialTheme.typography.titleLarge)
            item.artist?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(
                "範圍 ${clock(item.rangeStartMs)}–${clock(item.rangeEndMs)}（${clock(item.rangeEndMs - item.rangeStartMs)}）",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    Text("難度 ${item.difficulty}", style = MaterialTheme.typography.titleMedium)
    val best = item.best
    if (best == null) {
        Text("最佳 －　還沒玩過", color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text("最佳 ${rankText(best.rank)}　${scoreText(best.score)}　最大連擊 ${best.maxCombo}", style = MaterialTheme.typography.titleMedium)
        if (item.chartChanged) Text(ChartChanged.LABEL, color = Color(StarTrailTheme.GOOD))
    }
    if (missing) {
        Spacer(Modifier.height(8.dp))
        Text("找不到這首歌的檔案，還是可以玩，只是沒有聲音", color = Color(StarTrailTheme.GOOD))
        OutlinedButton(onClick = { vm.beginReassign(item.id); picker.launch(arrayOf("audio/*")) }) { Text("重新指定音樂") }
    }
    Spacer(Modifier.height(12.dp))
    Button(onClick = { vm.openPrepare(item.id) }, modifier = Modifier.fillMaxWidth()) { Text("開始") }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.openEditor(item.id) }) { Text("修改") }
        OutlinedButton(onClick = { confirmDelete = true }) { Text("刪除") }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("刪除「${item.title}」？") },
            text = { Text("關卡和最佳紀錄都會刪掉，手機裡的歌不會刪") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteGame(item.id) }) { Text("刪除") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

/** S16 歌對不上（D-70）：關卡記的和選的歌名、長度不同，可以照樣使用 */
@Composable
fun ReassignDialog(vm: AppViewModel) {
    val prompt = vm.reassignPrompt ?: return
    val old = prompt.game.song
    val title = if (prompt.mismatch.titleDiffers) "這首歌好像不一樣" else "長度不一樣"
    AlertDialog(
        onDismissRequest = vm::cancelReassign,
        title = { Text(title) },
        text = {
            Column {
                Text("關卡記的：${old?.title ?: "－"}　${old?.let { clock(it.durationMs) } ?: "－"}")
                Text("你選的：${prompt.info.tagTitle ?: "－"}　${clock(prompt.info.durationMs)}")
                Spacer(Modifier.height(8.dp))
                Text("版本不同時，節奏點會對不上拍子。")
            }
        },
        confirmButton = { TextButton(onClick = vm::confirmReassign) { Text("照樣使用") } },
        dismissButton = { TextButton(onClick = vm::cancelReassign) { Text("換一首") } },
    )
}
