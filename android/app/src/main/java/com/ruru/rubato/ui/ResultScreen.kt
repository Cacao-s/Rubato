package com.ruru.rubato.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ruru.rubato.core.Rank
import com.ruru.rubato.db.BestOutcome
import com.ruru.rubato.library.CoverImage
import com.ruru.rubato.library.rankText
import com.ruru.rubato.library.scoreText
import androidx.compose.ui.res.stringResource
import com.ruru.rubato.R
import com.ruru.rubato.play.AppTheme
import java.util.Locale

/** S7 結算：分數、評級、最大連擊、各判定次數、和最佳紀錄比（F4）。先不放動畫 */
@Composable
fun ResultScreen(vm: AppViewModel) {
    val result = vm.result ?: return
    val song = result.song
    val summary = result.summary
    BackHandler { vm.go(Screen.GAMES) }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            CoverImage(result.songUri, 48.dp)
            Spacer(Modifier.width(12.dp))
            Text(song.displayTitle, style = MaterialTheme.typography.titleLarge, maxLines = 1, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.common_difficulty, song.difficulty), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(112.dp)
                    .border(3.dp, Color(AppTheme.ACCENT), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(rankLabel(summary.rank), fontFamily = AppTheme.fontFamily, fontSize = 52.sp, fontWeight = FontWeight.Bold, color = Color(AppTheme.ACCENT))
            }
            Spacer(Modifier.width(40.dp))
            Column {
                Text(stringResource(R.string.s7_score, String.format(Locale.US, "%07d", summary.score)), style = MaterialTheme.typography.headlineMedium, fontFamily = AppTheme.fontFamily)
                Spacer(Modifier.height(8.dp))
                result.best?.let { best ->
                    when (best.outcome) {
                        BestOutcome.FIRST -> Text(stringResource(R.string.s7_new), color = Color(AppTheme.ACCENT), style = MaterialTheme.typography.titleLarge)
                        BestOutcome.NEW_RECORD -> Text(stringResource(R.string.s7_new_record), color = Color(AppTheme.ACCENT), style = MaterialTheme.typography.titleLarge)
                        else -> Unit
                    }
                }
                Text(stringResource(R.string.s7_max_combo, summary.maxCombo), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    GradeCount(stringResource(R.string.s7_perfect), summary.perfect, AppTheme.PERFECT)
                    GradeCount(stringResource(R.string.s7_great), summary.great, AppTheme.GREAT)
                    GradeCount(stringResource(R.string.s7_good), summary.good, AppTheme.GOOD)
                    GradeCount(stringResource(R.string.s7_miss), summary.miss, AppTheme.MISS)
                }
            }
        }
        result.best?.let { best ->
            Spacer(Modifier.height(12.dp))
            val shown = when (best.outcome) {
                BestOutcome.NEW_RECORD -> best.previous?.let { stringResource(R.string.s7_previous_best, rankText(it.rank), scoreText(it.score)) }
                BestOutcome.FIRST -> null
                else -> stringResource(R.string.s7_best, rankText(best.current.rank), scoreText(best.current.score))
            }
            if (shown != null) {
                Row {
                    Text(shown, style = MaterialTheme.typography.titleMedium)
                    if (best.chartChanged) Text("  ${stringResource(R.string.common_chart_changed)}", color = Color(AppTheme.GOOD))
                }
            }
        }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedButton(onClick = { vm.go(Screen.GAMES) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_back_to_games), maxLines = 1) }
            result.gameId?.let { id -> OutlinedButton(onClick = { vm.openEditor(id) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_edit_level), maxLines = 1) } }
            Button(onClick = vm::replay, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.s7_replay), maxLines = 1) }
        }
    }
}

@Composable
private fun GradeCount(label: String, count: Int, color: Int) {
    Column {
        Text(label, color = Color(color))
        Text("$count", style = MaterialTheme.typography.titleLarge, fontFamily = AppTheme.fontFamily)
    }
}

fun rankLabel(rank: Rank): String = when (rank) {
    Rank.S_PLUS -> "S+"
    Rank.S -> "S"
    Rank.A_PLUS -> "A+"
    Rank.A -> "A"
    Rank.B_PLUS -> "B+"
    Rank.B -> "B"
    Rank.C_PLUS -> "C+"
    Rank.C -> "C"
}
