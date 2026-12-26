package com.ruru.rubato.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.db.BestOutcome
import com.ruru.rubato.library.CoverImage
import com.ruru.rubato.library.rankText
import com.ruru.rubato.library.scoreText
import com.ruru.rubato.library.speedText
import androidx.compose.ui.res.stringResource
import com.ruru.rubato.R
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.settings.ScrollHintColumn

/** S7 結算：分數、評級、最大連擊、各判定次數、和最佳紀錄比（F4） */
@Composable
fun ResultScreen(vm: AppViewModel) {
    val result = vm.result ?: return
    val song = result.song
    val summary = result.summary
    val reveal = rememberRankReveal()
    BackHandler { vm.go(Screen.GAMES) }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 12.dp),
    ) {
        // 英數字用主題字型（D-26）；整行套用，中文字型裡沒有，會自動用系統字型
        val font = AppTheme.fontFamily
        val best = result.best
        val newLabel = when (best?.outcome) {
            BestOutcome.FIRST -> stringResource(R.string.s7_new)
            BestOutcome.NEW_RECORD -> stringResource(R.string.s7_new_record)
            else -> null
        }
        val bestLine = best?.let { b ->
            when (b.outcome) {
                BestOutcome.FIRST -> null
                BestOutcome.NEW_RECORD -> b.previous?.let { stringResource(R.string.s7_previous_best, rankText(it.rank), scoreText(it.score)) }
                else -> stringResource(R.string.s7_best, rankText(b.current.rank), scoreText(b.current.score))
            }
        }
        ScrollHintColumn(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                CoverImage(result.songUri, 48.dp)
                Spacer(Modifier.width(12.dp))
                Text(song.displayTitle, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val facts = listOfNotNull(
                    stringResource(R.string.common_difficulty, song.difficulty),
                    stringResource(R.string.common_speed, speedText(song.speed)).takeIf { song.speed != PlaySpeed.NORMAL },
                )
                for (fact in facts) {
                    Text(fact, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 16.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                RankStage(summary.rank, reveal, Modifier.size(200.dp, 164.dp))
                Spacer(Modifier.width(32.dp))
                // 照 design S7 的線框：NEW 跟分數同一行，之前最佳放在判定次數下面，矮螢幕也放得下
                Column {
                    Row {
                        CountingScore(summary.score, reveal, Modifier.alignByBaseline())
                        newLabel?.let {
                            Spacer(Modifier.width(24.dp))
                            Text(
                                it,
                                color = Color(AppTheme.ACCENT),
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = font,
                                modifier = Modifier.alignByBaseline().graphicsLayer { alpha = reveal.landing.value.coerceIn(0f, 1f) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.s7_max_combo, summary.maxCombo), style = MaterialTheme.typography.titleLarge, fontFamily = font)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        GradeCount(stringResource(R.string.s7_perfect), summary.perfect, AppTheme.PERFECT)
                        GradeCount(stringResource(R.string.s7_great), summary.great, AppTheme.GREAT)
                        GradeCount(stringResource(R.string.s7_good), summary.good, AppTheme.GOOD)
                        GradeCount(stringResource(R.string.s7_miss), summary.miss, AppTheme.MISS)
                    }
                    if (bestLine != null) {
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Text(bestLine, style = MaterialTheme.typography.titleMedium, fontFamily = font, modifier = Modifier.alignByBaseline())
                            if (best.chartChanged) {
                                Text(
                                    "  ${stringResource(R.string.common_chart_changed)}",
                                    color = Color(AppTheme.GOOD),
                                    modifier = Modifier.alignByBaseline(),
                                )
                            }
                        }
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
private fun CountingScore(score: Long, reveal: RankReveal, modifier: Modifier) {
    val style = MaterialTheme.typography.headlineMedium.copy(fontFamily = AppTheme.fontFamily, fontFeatureSettings = "tnum")
    val final = stringResource(R.string.s7_score, scoreText(score))
    Box(modifier.clearAndSetSemantics { contentDescription = final }) {
        val shown = (score * reveal.count.value.toDouble()).toLong()
        Text(stringResource(R.string.s7_score, scoreText(0)), style = style, modifier = Modifier.alpha(0f))
        Text(stringResource(R.string.s7_score, scoreText(shown)), style = style)
    }
}

@Composable
private fun GradeCount(label: String, count: Int, color: Int) {
    Column {
        Text(label, color = Color(color), fontFamily = AppTheme.fontFamily)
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
