package com.ruru.rubato.library

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ruru.rubato.R
import com.ruru.rubato.audio.SongTypes
import com.ruru.rubato.create.clock
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.PageHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * S2 選歌（design S2）：音樂清單（MediaStore）加「從檔案挑選…」（D-09）。
 * 新增遊戲、重新指定音樂、幫匯入的關卡找歌三種用途共用，標題不同；後兩種把同名的歌排最上面。
 */
@Composable
fun SongPickScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val mode = vm.pickMode
    var granted by remember { mutableStateOf(AudioPermission.isGranted(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = AudioPermission.isGranted(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        asked = true
        granted = ok
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> vm.onSongPicked(uri) }
    val pickFile = { filePicker.launch(SongTypes.PICKER) }

    val title = when (mode) {
        PickMode.NewGame -> stringResource(R.string.s2_title_new)
        is PickMode.Reassign -> stringResource(R.string.s2_title_reassign, labelTitle(mode.label))
        is PickMode.ImportFind -> stringResource(R.string.s2_title_import, labelTitle(mode.label), clock(mode.label.durationMs))
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { PageHeader(title, vm::closeSongPicker) }
                if (vm.loadingSong) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            if (vm.nearPermissionLimit) {
                Text(stringResource(R.string.s2_near_limit), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    enabled = granted,
                    placeholder = { Text(stringResource(R.string.s2_search_hint)) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(12.dp))
                OutlinedButton(onClick = pickFile, enabled = !vm.loadingSong) { Text(stringResource(R.string.s2_pick_file)) }
            }
            when {
                !granted && !asked -> Explain(
                    text = stringResource(R.string.s2_permission_explain),
                    primary = stringResource(R.string.s2_permission_continue) to { permissionLauncher.launch(AudioPermission.name) },
                    secondary = stringResource(R.string.s2_pick_file_short) to pickFile,
                )
                !granted -> Explain(
                    text = stringResource(R.string.s2_permission_denied),
                    primary = stringResource(R.string.s2_open_settings) to {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    secondary = stringResource(R.string.s2_pick_file_short) to pickFile,
                )
                else -> SongList(vm, query, mode, pickFile)
            }
        }
        BottomNotice(vm.message, onDismiss = vm::dismissMessage)
    }
}

@Composable
private fun labelTitle(label: com.ruru.rubato.db.SongLabel): String =
    label.title ?: label.fileName?.substringBeforeLast('.') ?: stringResource(R.string.common_untitled)

@Composable
private fun Explain(text: String, primary: Pair<String, () -> Unit>, secondary: Pair<String, () -> Unit>) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, modifier = Modifier.padding(horizontal = 24.dp))
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = primary.second) { Text(primary.first) }
            OutlinedButton(onClick = secondary.second) { Text(secondary.first) }
        }
    }
}

@Composable
private fun ColumnScope.SongList(vm: AppViewModel, query: String, mode: PickMode, pickFile: () -> Unit) {
    val context = LocalContext.current
    val songs by produceState<List<DeviceSong>?>(null) {
        value = try {
            withContext(Dispatchers.IO) { MediaStoreSongs.query(context) }
        } catch (_: Exception) {
            emptyList()
        }
    }
    val loaded = songs
    if (loaded == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (loaded.isEmpty()) {
        Explain(
            text = stringResource(R.string.s2_no_songs),
            primary = stringResource(R.string.s2_pick_file_short) to pickFile,
            secondary = stringResource(R.string.s2_back) to vm::closeSongPicker,
        )
        return
    }
    val created = remember(vm.list) { vm.list.mapNotNull { it.song?.uri }.toSet() }
    val rows = remember(loaded, query, created, mode) { SongListing.rows(loaded, query, created, mode.hint) }
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.s2_no_result), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(rows, key = { it.song.uri }) { row ->
            SongRow(row, enabled = !vm.loadingSong) { vm.onSongPicked(Uri.parse(row.song.uri), SongKind.MEDIA_STORE) }
        }
    }
    Text(
        stringResource(R.string.s2_listed),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun SongRow(row: SongListing.Row, enabled: Boolean, onClick: () -> Unit) {
    val song = row.song
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(song.uri, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.displayTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                song.artist.orEmpty().ifEmpty { " " },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (row.maybe) {
            Text(stringResource(R.string.s2_maybe), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp))
        }
        Text(clock(song.durationMs), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        Text(
            if (row.created) stringResource(R.string.s2_created) else "",
            modifier = Modifier.width(64.dp),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
