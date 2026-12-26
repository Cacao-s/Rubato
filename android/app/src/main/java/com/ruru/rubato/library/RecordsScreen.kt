package com.ruru.rubato.library

import android.content.Context
import android.icu.text.DateFormat
import android.icu.text.DisplayContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruru.rubato.R
import com.ruru.rubato.db.PlayRecord
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.PageHeader
import java.util.Date

/** S18 遊玩紀錄 */
@Composable
fun RecordsScreen(records: RecordsModel, onStart: () -> Unit, onRetry: () -> Unit, onBack: () -> Unit) {
    val shown = records.shown
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PageHeader(stringResource(R.string.s18_title), onBack) }
            ScopeChip(records, RecordsModel.Scope.GAME, R.string.s18_scope_game)
            Spacer(Modifier.width(8.dp))
            ScopeChip(records, RecordsModel.Scope.ALL, R.string.s18_scope_all)
        }
        when {
            records.failed -> Message(stringResource(R.string.s18_load_failed), null, stringResource(R.string.common_retry), onRetry)
            shown == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            shown.isEmpty() -> Message(stringResource(R.string.s18_empty_title), stringResource(R.string.s18_empty_hint), stringResource(R.string.common_start), onStart)
            else -> {
                val showsSong = records.scope == RecordsModel.Scope.ALL
                Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!showsSong) {
                        Text(
                            records.game.displayTitle(),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                        )
                    }
                    Text(
                        stringResource(R.string.s18_count, shown.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
                key(records.scope) { RecordList(shown, showsSong) }
            }
        }
    }
}

@Composable
private fun ScopeChip(records: RecordsModel, scope: RecordsModel.Scope, label: Int) {
    FilterChip(selected = records.scope == scope, onClick = { records.scope = scope }, label = { Text(stringResource(label), maxLines = 1) })
}

@Composable
private fun Message(title: String, hint: String?, button: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        if (hint != null) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onClick) { Text(button) }
    }
}

@Composable
private fun RecordList(records: List<PlayRecord>, showsSong: Boolean) {
    val times = rememberTimes()
    val font = AppTheme.fontFamily
    val typography = MaterialTheme.typography
    val number = remember(font, typography) { typography.titleMedium.copy(fontFamily = font, fontFeatureSettings = "tnum") }
    val small = remember(font, typography) { typography.labelSmall.copy(fontFamily = font) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = maxWidth / LocalDensity.current.fontScale < 620.dp
        LazyColumn(state = rememberLazyListState(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(records, key = { it.id }) { record ->
                RecordRow(record, showsSong, times.text(record.playedAt), narrow, number, small)
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            }
        }
    }
}

@Composable
private fun RecordRow(record: PlayRecord, showsSong: Boolean, time: String, narrow: Boolean, number: TextStyle, small: TextStyle) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Identity(record, showsSong, time, Modifier.weight(1f))
            Score(record, number)
            if (!narrow) Counts(record, number, small, narrow)
        }
        if (narrow) Counts(record, number, small, narrow)
    }
}

@Composable
private fun Identity(record: PlayRecord, showsSong: Boolean, time: String, modifier: Modifier) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val style = if (showsSong) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (showsSong) {
            CoverImage(record.songUri, 44.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column {
            if (showsSong) Text(record.title ?: stringResource(R.string.common_untitled), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    time,
                    style = style,
                    color = if (showsSong) subtle else Color.Unspecified,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(speedText(record.speed), style = style, color = subtle, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Score(record: PlayRecord, number: TextStyle) {
    val rank = rankText(record.summary.rank)
    val spoken = "${stringResource(R.string.stat_rank)} $rank"
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            rank,
            style = number,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = textDp(28)).semantics { contentDescription = spoken },
        )
        Text(scoreText(record.summary.score), style = number, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.widthIn(min = textDp(78)))
    }
}

@Composable
private fun Counts(record: PlayRecord, number: TextStyle, small: TextStyle, narrow: Boolean) {
    val summary = record.summary
    Row(if (narrow) Modifier.fillMaxWidth() else Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val column: (Int) -> Modifier = { width -> if (narrow) Modifier.weight(width.toFloat()) else Modifier }
        Count(stringResource(R.string.stat_max_combo), summary.maxCombo, MaterialTheme.colorScheme.onSurfaceVariant, 64, column(64), number, small)
        Count(stringResource(R.string.s7_perfect), summary.perfect, Color(AppTheme.PERFECT), 46, column(46), number, small)
        Count(stringResource(R.string.s7_great), summary.great, Color(AppTheme.GREAT), 46, column(46), number, small)
        Count(stringResource(R.string.s7_good), summary.good, Color(AppTheme.GOOD), 46, column(46), number, small)
        Count(stringResource(R.string.s7_miss), summary.miss, Color(AppTheme.MISS), 46, column(46), number, small)
    }
}

@Composable
private fun Count(label: String, value: Int, color: Color, width: Int, modifier: Modifier, number: TextStyle, small: TextStyle) {
    Column(modifier.widthIn(min = textDp(width))) {
        Text(label, style = small, color = color, maxLines = 1, softWrap = false)
        Text("$value", style = number, maxLines = 1)
    }
}

@Composable
private fun textDp(size: Int): Dp = with(LocalDensity.current) { TEXT_SP.sp.toDp() * (size / TEXT_SP) }

private class Times(private val context: Context) {
    private val day = DateFormat.getDateInstance(DateFormat.RELATIVE_SHORT, context.resources.configuration.locales[0])
        .apply { setContext(DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE) }
    private val clock = android.text.format.DateFormat.getTimeFormat(context)

    fun text(ms: Long): String = Date(ms).let { "${day.format(it)} ${clock.format(it)}" }
}

@Composable
private fun rememberTimes(): Times {
    val context = LocalContext.current
    return remember(context, LocalConfiguration.current) { Times(context) }
}

private const val TEXT_SP = 16f
