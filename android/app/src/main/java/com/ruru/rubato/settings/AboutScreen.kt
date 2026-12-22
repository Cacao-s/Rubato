package com.ruru.rubato.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruru.rubato.R
import com.ruru.rubato.ui.PageHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一份開放原始碼授權：[title]、[source] 是授權檔的前兩行（名稱版本、網址） */
data class LicenseItem(val fileName: String, val title: String, val source: String)

/** 授權檔放在 `shared/licenses/`，建置時打包進 App 的 `assets/licenses/`（D-08）；清單照檔案自動長出來 */
object LicenseCatalog {
    const val DIR = "licenses"

    fun list(context: Context): List<LicenseItem> =
        (context.assets.list(DIR) ?: emptyArray())
            .filter { it.endsWith(".txt") }
            .sorted()
            .map { name ->
                context.assets.open("$DIR/$name").bufferedReader().useLines { lines ->
                    val head = lines.take(2).toList()
                    LicenseItem(name, shortTitle(head.getOrNull(0).orEmpty()).ifBlank { name }, head.getOrNull(1).orEmpty())
                }
            }

    /** 授權檔第一行常附出處細節（commit、套件座標），清單只顯示名稱與版本 */
    internal fun shortTitle(firstLine: String): String = firstLine.substringBefore(" (").substringBefore(", ").trim()

    fun read(context: Context, fileName: String): List<String> =
        context.assets.open("$DIR/$fileName").bufferedReader().use { it.readLines() }
}

/** S17 關於與授權（design S17、D-08） */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val items = remember { LicenseCatalog.list(context) }
    val chosen = items.firstOrNull { it.fileName == selected }
    if (chosen != null) {
        LicenseTextScreen(chosen, onBack = { selected = null })
        return
    }
    val version = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader(stringResource(R.string.about_title), onBack)
        // 橫拿高度很矮：App 資訊放左欄，授權清單放右欄、從頁首下面一路用到底，一次看得到比較多項
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(0.4f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.app_tagline), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.about_version, version), modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.about_privacy))
            }
            Column(Modifier.weight(0.6f).fillMaxHeight()) {
                Row {
                    Text(
                        stringResource(R.string.about_licenses),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.about_licenses_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
                // 清單捲動時項目在這條線下面被切掉，不會疊到標題和提示上
                HorizontalDivider(Modifier.padding(top = 4.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(items, key = { it.fileName }) { item ->
                        Column(Modifier.fillMaxWidth().clickable { selected = item.fileName }.padding(vertical = 8.dp)) {
                            Text(item.title)
                            if (item.source.isNotBlank()) {
                                Text(
                                    item.source,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

/** 一份授權的全文；LiteRT 的第三方聲明約 2 MB，用 LazyColumn 一行一行長出來 */
@Composable
private fun LicenseTextScreen(item: LicenseItem, onBack: () -> Unit) {
    val context = LocalContext.current
    var lines by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(item.fileName) {
        lines = withContext(Dispatchers.IO) { LicenseCatalog.read(context, item.fileName) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader(item.title, onBack)
        val text = lines
        if (text == null) {
            Text(stringResource(R.string.about_loading))
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(text.size) { index ->
                    Text(text[index].ifEmpty { " " }, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
    }
}
