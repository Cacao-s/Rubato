package com.ruru.rubato.prototype

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.view.Display
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ruru.rubato.core.geometry.TPre
import com.ruru.rubato.play.StarTrailTheme
import com.ruru.rubato.ui.PageHeader

/** 試玩設定頁：**只給試玩原型用**，數字定案後拿掉或藏起來 */
@Composable
fun PrototypeSettingsScreen(settings: PrototypeSettings, onChange: (PrototypeSettings) -> Unit, onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        PageHeader("試玩設定", onBack)
        Text("只給試玩原型用，數字定了之後會拿掉或藏起來。改了下一局生效。", color = Color(StarTrailTheme.ACCENT))
        Spacer(Modifier.height(16.dp))

        Section("節奏點提前幾趟出現（T_pre）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in TPre.entries) {
                FilterChip(
                    selected = settings.tPre == option,
                    onClick = { onChange(settings.copy(tPre = option)) },
                    label = { Text(PrototypeSettings.T_PRE_LABELS.getValue(option)) },
                )
            }
        }

        Section("判定時間範圍（±ms）")
        MsSlider("Perfect", settings.perfectMs, 10..200, step = 5) { onChange(settings.withWindows(perfect = it)) }
        MsSlider("Great", settings.greatMs, 20..300, step = 5) { onChange(settings.withWindows(great = it)) }
        MsSlider("Good", settings.goodMs, 30..400, step = 5) { onChange(settings.withWindows(good = it)) }

        Section("手動延遲補償（ms）")
        Text(
            "判定時間 ＝ 聽到的歌曲時間 − 補償。遊玩畫面的「平均偏差」是正數（按得晚）就加大，負數就減小。沒有聲音（測試譜面）時一樣套用。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MsSlider("補償", settings.compensationMs, -300..500, step = 5, signed = true) { onChange(settings.copy(compensationMs = it)) }

        Section("畫面更新率")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (mode in RefreshMode.entries) {
                FilterChip(
                    selected = settings.refreshMode == mode,
                    onClick = { onChange(settings.copy(refreshMode = mode)) },
                    label = { Text(mode.label) },
                )
            }
        }

        Section("顯示")
        SwitchRow("遊玩時顯示 FPS 和時間統計", settings.showStats) { onChange(settings.copy(showStats = it)) }
        SwitchRow("接藍牙耳機時打擊音效也響", settings.hitOnBluetooth) { onChange(settings.copy(hitOnBluetooth = it)) }

        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = { onChange(PrototypeSettings()) }) { Text("恢復預設") }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(16.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun MsSlider(label: String, value: Int, range: IntRange, step: Int, signed: Boolean = false, onChange: (Int) -> Unit) {
    fun snap(v: Int) = (Math.round(v.toFloat() / step) * step).coerceIn(range.first, range.last)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(72.dp))
        OutlinedButton(onClick = { onChange(snap(value - step)) }) { Text("－") }
        Text(
            (if (signed && value > 0) "+" else "") + "$value ms",
            modifier = Modifier.width(96.dp).padding(horizontal = 8.dp),
        )
        OutlinedButton(onClick = { onChange(snap(value + step)) }) { Text("＋") }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(snap(it.toInt())) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.padding(start = 16.dp).fillMaxWidth(),
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = checked, onCheckedChange = onChange)
        Text(label, modifier = Modifier.padding(start = 12.dp))
    }
}

/** 量測畫面：**只給試玩原型用**。最近一次的解碼、分析、產生、遊玩數字，和這台手機的音訊、螢幕資訊 */
@Composable
fun MeasurementScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        PageHeader("量測", onBack)
        Text(
            "只給試玩原型用。同樣的數字也寫在 logcat：adb logcat -s ${Measurements.TAG}",
            color = Color(StarTrailTheme.ACCENT),
        )

        Section("這台手機")
        deviceLines(context).forEach { Line(it) }

        Section("解碼（MP3 → PCM）")
        val decode = Measurements.decode
        if (decode == null) {
            Line("還沒有。選一首 MP3 產生關卡後就有。")
        } else {
            Line("「${decode.song}」 ${decode.ms} ms，${fmt(decode.audioSeconds)} 秒的聲音（${fmt(decode.audioSeconds * 1000 / decode.ms.coerceAtLeast(1))} 倍速）")
            Line("取樣率 ${decode.sampleRate} Hz · 解碼器 ${decode.decoder ?: "-"}")
        }

        Section("分析（重取樣、起音、節拍）")
        val analysis = Measurements.analysis
        if (analysis == null) {
            Line("還沒有。")
        } else {
            Line("合計 ${analysis.totalMs} ms，${fmt(analysis.audioSeconds)} 秒的聲音")
            Line("重取樣 ${analysis.resampleMs} ms · SuperFlux ${analysis.onsetMs} ms · 節拍 ${analysis.beatMs} ms")
            Line("BPM ${fmt(analysis.bpm)} · 拍 ${analysis.beats} 個 · 起音 ${analysis.onsets} 個")
        }

        Section("AI 模型（Basic Pitch、YAMNet）")
        val model = Measurements.model
        if (model == null) {
            Line("還沒有。")
        } else {
            val t = model.timing
            Line("合計 ${model.totalMs} ms，${fmt(model.audioSeconds)} 秒的聲音")
            Line("Basic Pitch 推論 ${t.basicPitchMs} ms（${t.basicPitchWindows} 段）· 後處理 ${t.postProcessMs} ms · YAMNet ${t.yamnetMs} ms（${t.yamnetWindows} 段）")
            Line("音符 ${model.notes} 個 · 人聲段落 ${model.voiceSegments} 段")
            if (model.problems.isNotEmpty()) Line("沒跑成：${model.problems.joinToString("；")}")
        }

        Section("規則（排節奏點）")
        val generate = Measurements.generate
        if (generate == null) {
            Line("還沒有。")
        } else {
            Line("${generate.ms} ms · 節奏點 ${generate.notes} 個（候選池另 ${generate.candidates} 個）· 難度 ${generate.difficulty} · 一趟 ${generate.beatsPerPass} 拍（${generate.sweepMs} ms）")
        }

        Section("遊玩（最近一次暫停或結束時）")
        val play = Measurements.play
        if (play == null) {
            Line("還沒有。玩一局（或暫停一次）後就有。")
        } else {
            val f = play.frames
            Line("[${play.label}] ${f.frames} 格、${fmt(f.seconds)} 秒、平均 ${fmt(f.fps)} FPS · 螢幕 ${fmt(play.displayHz.toDouble())} Hz（要求 ${play.requestedHz?.let { fmt(it.toDouble()) } ?: "-"} Hz）")
            Line("每格繪製 平均 ${fmt(f.drawAvgMs)} · p50 ${fmt(f.drawP50Ms)} · p95 ${fmt(f.drawP95Ms)} · p99 ${fmt(f.drawP99Ms)} · 最多 ${fmt(f.drawMaxMs)} ms")
            Line("含等緩衝和交出 平均 ${fmt(f.totalAvgMs)} · p95 ${fmt(f.totalP95Ms)} · 最多 ${fmt(f.totalMaxMs)} ms · 掉格 ${f.dropped}")
            Line("顯示時間來源 ${play.frameApi}")
            Line("時鐘 ${play.clockState} · 輸出 ${play.output} · ${if (play.hasMusic) "有聲音" else "沒有聲音（系統時鐘）"}")
            Line("打擊音效 ${if (play.hitLowLatency) "拿到低延遲路徑" else "沒拿到低延遲路徑"} · ${play.hitSampleRate} Hz · 緩衝 ${play.hitBufferFrames} frames · 一批 ${fmt(play.hitBurstMs)} ms")
            Line("按下平均偏差 ${play.meanOffsetMs?.let { (if (it >= 0) "+" else "") + fmt(it) } ?: "-"} ms（${play.offsetCount} 次，正數＝按得晚）")
            Line("按到 ${play.hits} 次 · 觸控送到 App 平均 ${fmt(play.deliveryAvgMs)} ms、最多 ${fmt(play.deliveryMaxMs)} ms")
            Line("打擊音效輸出延遲（時間戳推算）${play.hitOutputLatencyMs?.let { fmt(it) } ?: "-"} ms")
            Line("按下到響（估計）${play.estimatedTapToSoundMs?.let { fmt(it) } ?: "-"} ms")
            Line("設定：T_pre ${PrototypeSettings.T_PRE_LABELS[play.settings.tPre]} · 判定 ±${play.settings.perfectMs}/${play.settings.greatMs}/${play.settings.goodMs} ms · 補償 ${play.settings.compensationMs} ms · ${play.settings.refreshMode.label}")
        }

        Section("打擊音效延遲怎麼估")
        Line("App 內估計：按下到響 ≈ 觸控送到 App 的時間（事件時間到收到的差）＋ 打擊音效的輸出延遲（AudioTrack 時間戳推算）＋ 平均半批混音。")
        Line("算不到的部分：觸控面板掃描（約 10～30 ms，看機型）、藍牙耳機內部的延遲。所以估計值只會比實際小。")
        Line("實測：用另一支手機錄影或錄音（慢動作更好），在測試譜面用指甲敲螢幕，量「叩」聲到打擊音效的時間差，就是整段延遲。")
        Line("判定準不準：跟著判定線或節拍按，看「按下平均偏差」：+20 ms 代表平均按晚 20 ms，把試玩設定的延遲補償加 20。")
    }
}

@Composable
private fun Line(text: String) {
    Text(text, modifier = Modifier.padding(vertical = 2.dp))
}

private fun deviceLines(context: Context): List<String> {
    val audio = context.getSystemService(AudioManager::class.java)
    val rate = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE) ?: "-"
    val burst = audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER) ?: "-"
    val pm = context.packageManager
    val lowLatency = pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY)
    val pro = pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_PRO)
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    val modes = display?.supportedModes?.map { fmt(it.refreshRate.toDouble()) }?.distinct()?.joinToString("、") ?: "-"
    return listOf(
        "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）",
        "音訊輸出 $rate Hz · 一批 $burst frames · 低延遲旗標 ${if (lowLatency) "有" else "沒有"} · pro ${if (pro) "有" else "沒有"}",
        "螢幕更新率 目前 ${display?.let { fmt(it.refreshRate.toDouble()) } ?: "-"} Hz · 支援 $modes Hz",
    )
}

private fun fmt(value: Double): String = Measurements.fmt(value)
