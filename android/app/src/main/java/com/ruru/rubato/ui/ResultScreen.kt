package com.ruru.rubato.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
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
import com.ruru.rubato.play.StarTrailTheme
import java.util.Locale

/** 簡化版 S7 結算：分數、評級、最大連擊、各判定次數（F4）。先不存最佳紀錄、不放動畫 */
@Composable
fun ResultScreen(vm: AppViewModel) {
    val result = vm.result ?: return
    val song = result.song
    val summary = result.summary
    BackHandler { vm.go(Screen.HOME) }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(song.displayTitle, style = MaterialTheme.typography.titleLarge, maxLines = 1, modifier = Modifier.weight(1f))
            Text("難度 ${song.difficulty}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(140.dp)
                    .border(3.dp, Color(StarTrailTheme.ACCENT), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(rankLabel(summary.rank), fontSize = 64.sp, fontWeight = FontWeight.Bold, color = Color(StarTrailTheme.ACCENT))
            }
            Spacer(Modifier.width(40.dp))
            Column {
                Text("分數  ${String.format(Locale.US, "%07d", summary.score)}", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text("最大連擊  ${summary.maxCombo}", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    GradeCount("Perfect", summary.perfect, StarTrailTheme.PERFECT)
                    GradeCount("Great", summary.great, StarTrailTheme.GREAT)
                    GradeCount("Good", summary.good, StarTrailTheme.GOOD)
                    GradeCount("Miss", summary.miss, StarTrailTheme.MISS)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedButton(onClick = { vm.go(Screen.HOME) }) { Text("回首頁") }
            OutlinedButton(onClick = { vm.go(Screen.MEASURE) }) { Text("看量測") }
            OutlinedButton(onClick = { vm.openEditor(song) }) { Text("修改") }
            Button(onClick = vm::replay) { Text("再玩一次") }
        }
    }
}

@Composable
private fun GradeCount(label: String, count: Int, color: Int) {
    Column {
        Text(label, color = Color(color))
        Text("$count", style = MaterialTheme.typography.titleLarge)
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
