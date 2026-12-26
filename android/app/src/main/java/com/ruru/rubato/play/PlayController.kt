package com.ruru.rubato.play

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.mutableStateOf
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioInterruptionMonitor
import com.ruru.rubato.audio.GameAudio
import com.ruru.rubato.audio.MusicPlayer
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.GainEnvelope
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.judge.TouchAction
import com.ruru.rubato.core.judge.TouchEvent
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.prototype.FrameStats
import com.ruru.rubato.prototype.Measurements
import com.ruru.rubato.prototype.PrototypeSettings
import com.ruru.rubato.settings.RefreshChoice
import com.ruru.rubato.ui.UiText
import kotlin.math.abs

/** 要玩的一首：譜面、範圍、解碼好的歌（null 是沒有聲音，WD-05） */
class PlayableSong(
    val title: String,
    val artist: String?,
    val pcm: DecodedPcm?,
    val chart: Chart,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val difficulty: Int,
    val speed: PlaySpeed = PlaySpeed.NORMAL,
) {
    val displayTitle: String get() = if (artist.isNullOrBlank()) title else "$title - $artist"

    fun withoutMusic() = PlayableSong(title, artist, null, chart, rangeStartMs, rangeEndMs, difficulty, speed)
}

/** S5、S6 的狀態 */
sealed interface PlayPhase {
    data object Loading : PlayPhase
    data object Playing : PlayPhase

    /** [reason]：自動暫停的原因（手動暫停是 null）；[notice]：按繼續失敗的提示 */
    data class Paused(val reason: UiText?, val notice: UiText? = null) : PlayPhase

    /** 一開始就拿不到聲音（通話中，F3） */
    data class Blocked(val notice: UiText) : PlayPhase
    data object Finished : PlayPhase
}

/**
 * 一局遊玩（S5）和暫停（S6）的控制：音訊（[GameAudio]）、判定與分數（[PlayGame]）、畫面執行緒每格要的東西。
 *
 * - 主執行緒：觸控、暫停、繼續、重來、結束、系統打斷（D-37）。
 * - 畫面執行緒：[renderFrame]。
 * - 觸控在主執行緒直接判定（不等畫面那一格），按到的當下就放打擊音效（UQ-22、D-22 風險）；畫面下一格才看到結果。
 */
class PlayController(
    context: Context,
    val song: PlayableSong,
    val settings: PrototypeSettings,
    val options: PlayOptions,
    val isTrial: Boolean = false,
    private val vibration: HitVibration? = null,
    picture: PlayPicture? = null,
    latencyOf: (OutputDevice?) -> OutputLatency,
    private val onFinished: (ScoreSummary) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val output = PlayOutput(OutputDeviceTracker(context).current(), latencyOf)

    val uncalibrated: OutputDevice? get() = output.uncalibrated

    val game = PlayGame(
        chart = song.chart,
        rangeStartMs = song.rangeStartMs,
        rangeEndMs = song.rangeEndMs,
        judgeConfig = settings.judgeConfig(),
        tPre = settings.tPre,
        compensationMs = output.latency.offsetMs.toDouble(),
    )

    /** 前導淡入到範圍開始，範圍結束後淡出 1 秒（design S5〈狀態〉） */
    val audio = GameAudio(
        context,
        song.pcm,
        GainEnvelope.fadeInOut(
            inStartUs = (game.leadStartMs * 1000).toLong(),
            inEndUs = song.rangeStartMs * 1000,
            outStartUs = song.rangeEndMs * 1000,
            outEndUs = (game.endMs * 1000).toLong(),
        ),
        ::onInterrupted,
    ).also {
        AppTheme.loadHitSound(context, it.hitSounds.sampleRate)?.let { sound -> it.hitSounds.sound = sound }
        it.hitSounds.enabled = options.hitSound
        it.hitSounds.playOnBluetooth = options.hitOnBluetooth
    }

    private val phaseState = mutableStateOf<PlayPhase>(PlayPhase.Loading)

    /** 畫面執行緒停住時叫醒它（[PlayView] 接上 [RenderLoop.wake]） */
    @Volatile
    var onRenderNeeded: (() -> Unit)? = null

    /** 一變就叫畫面執行緒畫一格：暫停、結束時畫面停住，畫完那一格就不再重畫（修正 I） */
    var phase: PlayPhase
        get() = phaseState.value
        private set(value) {
            phaseState.value = value
            onRenderNeeded?.invoke()
        }

    /** 暫停那一刻的歌曲時間（S6 顯示進度、繼續後倒數到這裡） */
    var pausedAtMs: Double = Double.NEGATIVE_INFINITY
        private set

    private var resumeFromMs = game.leadStartMs
    private val scene = PlayScene(game, silent = song.pcm == null)
    private val renderer = PlayRenderer(if (picture == null) AppTheme.loadBackground(context) else null, AppTheme.typeface(context), picture)
    private val renderCues = PlayGame.HitCount()
    private val touchCues = PlayGame.HitCount()
    private val judgeNow: () -> Double = { audio.songTimeAt(System.nanoTime()) / 1000.0 - game.compensationMs - JUDGE_LAG_MS }

    val frameStats = FrameStats()

    @Volatile
    private var finishPosted = false

    @Volatile
    private var display: Display? = null

    @Volatile
    var frameApi: String = "-"

    @Volatile
    private var requestedHz: Float? = null

    @Volatile
    private var periodNanos: Long = 16_666_667L

    @Volatile
    private var hits = 0

    @Volatile
    private var deliverySumNanos = 0L

    @Volatile
    private var deliveryMaxNanos = 0L

    private var nextStatsAtNanos = 0L

    /** 畫面執行緒：上一格畫完就停住了 */
    private var resting = false

    /** 最近一次看到的時鐘狀態（暫停後時鐘會變 IDLE，量測要記暫停前的） */
    @Volatile
    private var lastClockState = "-"

    val vsyncPeriodNanos: () -> Long = { periodNanos }

    /** 開場：從前導的開頭播（範圍開始前 T_pre ＋ 1 秒，不倒數） */
    fun start() = restart()

    /** 重來：從前導重新開始，這一局不記成績（design S6） */
    fun restart() {
        game.restart()
        finishPosted = false
        resumeFromMs = game.leadStartMs
        pausedAtMs = Double.NEGATIVE_INFINITY
        play()
    }

    /** 繼續：倒回 [ResumeRule] 算好的位置重播，倒數到暫停的地方（design S6） */
    fun resume() {
        if (phase is PlayPhase.Paused) play()
    }

    private fun play() {
        if (!audio.playFrom((resumeFromMs * 1000).toLong())) {
            // 通話中拿不到聲音（F3）
            phase = when (val current = phase) {
                is PlayPhase.Paused -> current.copy(notice = UiText(R.string.s5_call_notice))
                else -> PlayPhase.Blocked(UiText(R.string.s5_call_notice))
            }
            return
        }
        output.played()
        applyLatency()
        game.resume(resumeFromMs - game.compensationMs - JUDGE_LAG_MS, pausedAtMs)
        phase = PlayPhase.Playing
    }

    fun pause(reason: UiText? = null) {
        if (phase != PlayPhase.Playing) return
        val active = game.pause()
        audio.pause()
        val now = audio.songTimeAt(System.nanoTime()) / 1000.0
        pausedAtMs = now
        resumeFromMs = ResumeRule.resumeFromMs(now, game.sweep.passMs, game.tPre, active, game.leadStartMs)
        phase = PlayPhase.Paused(reason)
        recordPlay("暫停")
    }

    /** 系統返回鍵：遊玩中 → 暫停；暫停中 → 繼續（design〈導覽結構〉） */
    fun onBack() {
        when (phase) {
            PlayPhase.Playing -> pause()
            is PlayPhase.Paused -> resume()
            else -> Unit
        }
    }

    /** 結束（不記成績，F3） */
    fun quit() {
        audio.pause()
        if (phase != PlayPhase.Finished) recordPlay("提前結束")
        phase = PlayPhase.Finished
    }

    /** 畫面上畫在遊玩區裡的文字（難度、無聲標示）依目前語言，由 S5 的 Composable 傳進來 */
    fun setSceneLabels(difficulty: String, silentLabel: String, trialLabel: String) {
        scene.difficultyLabel = difficulty
        scene.silentLabel = silentLabel
        scene.trialLabel = if (isTrial) trialLabel else ""
    }

    fun onHostPaused() = audio.onHostPaused()

    fun release() = audio.release()

    private fun finish() {
        if (phase != PlayPhase.Playing) return
        val summary = game.finish()
        audio.pause()
        pausedAtMs = song.rangeEndMs.toDouble()
        phase = PlayPhase.Finished
        recordPlay("結束")
        onFinished(summary)
    }

    internal fun onInterrupted(interruption: AudioInterruptionMonitor.Interruption) {
        val moved = output.switchTo(interruption.output)
        val reason = when (interruption.reason) {
            AudioInterruptionMonitor.Reason.FOCUS_LOSS -> UiText(R.string.s6_reason_focus_loss)
            AudioInterruptionMonitor.Reason.FOCUS_LOSS_TRANSIENT -> UiText(R.string.s6_reason_call)
            AudioInterruptionMonitor.Reason.BECOMING_NOISY -> UiText(R.string.s6_reason_noisy)
            AudioInterruptionMonitor.Reason.OUTPUT_CHANGED -> output.changedReason
            AudioInterruptionMonitor.Reason.HOST_PAUSED,
            AudioInterruptionMonitor.Reason.SURFACE_DESTROYED,
            -> UiText(R.string.s6_reason_left)
        }
        if (moved && phase is PlayPhase.Paused) phase = PlayPhase.Paused(output.changedReason) else pause(reason)
        applyLatency()
    }

    fun calibrationClosed() {
        val asked = uncalibrated != null
        output.refresh()
        applyLatency()
        val reason = output.calibratedReason
        if (asked && reason != null && phase is PlayPhase.Paused) phase = PlayPhase.Paused(reason)
    }

    private fun applyLatency() {
        game.compensationMs = output.latency.offsetMs.toDouble()
    }

    // ---- 畫面（主執行緒） ----

    /** Surface 建好：依試玩設定要求更新率（D-65），記下螢幕給畫面執行緒換算 vsync 週期 */
    fun onSurfaceCreated(view: SurfaceView) {
        val display = view.display ?: return
        this.display = display
        periodNanos = periodOf(display.refreshRate)
        val current = display.mode
        val candidates = display.supportedModes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }
        val target = when (options.refresh) {
            RefreshChoice.MAX -> candidates.maxByOrNull { it.refreshRate }
            RefreshChoice.SAVER -> candidates.minByOrNull { abs(it.refreshRate - 60f) }
        } ?: return
        requestedHz = target.refreshRate
        (view.context as? Activity)?.window?.let { window ->
            val attributes = window.attributes
            if (attributes.preferredDisplayModeId != target.modeId) {
                attributes.preferredDisplayModeId = target.modeId
                window.attributes = attributes
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                view.holder.surface.setFrameRate(target.refreshRate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            } catch (_: RuntimeException) {
            }
        }
    }

    fun watchSurface(holder: SurfaceHolder) = audio.watchSurface(holder)

    fun onSurfaceDestroyed() = frameStats.breakSequence()

    // ---- 觸控（主執行緒，D-22） ----

    fun onTouch(event: MotionEvent, layout: PlayLayout?) {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            // 系統把觸控收走（例如系統手勢、手掌誤觸）：先暫停，那時正在按的點倒回後重新判定（design S6）
            pause(UiText(R.string.s6_reason_touch_cancelled))
            return
        }
        if (phase != PlayPhase.Playing || layout == null) return
        val events = ArrayList<TouchEvent>(event.pointerCount * (event.historySize + 1))
        for (h in 0 until event.historySize) {
            val time = judgeTime(historicalNanos(event, h))
            for (p in 0 until event.pointerCount) {
                events += TouchEvent(
                    time, event.getPointerId(p), TouchAction.MOVE,
                    layout.playX(event.getHistoricalX(p, h)), layout.playY(event.getHistoricalY(p, h)),
                )
            }
        }
        val eventNanos = eventNanos(event)
        val time = judgeTime(eventNanos)
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> events += pointerEvent(event, event.actionIndex, time, TouchAction.DOWN, layout)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> events += pointerEvent(event, event.actionIndex, time, TouchAction.UP, layout)
            MotionEvent.ACTION_MOVE -> for (p in 0 until event.pointerCount) events += pointerEvent(event, p, time, TouchAction.MOVE, layout)
            else -> Unit
        }
        touchCues.clear()
        game.onTouch(events, touchCues)
        playCues(touchCues)
        if (touchCues.normal > 0 && (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)) {
            val delivery = System.nanoTime() - eventNanos
            hits++
            deliverySumNanos += delivery
            if (delivery > deliveryMaxNanos) deliveryMaxNanos = delivery
        }
    }

    private fun pointerEvent(event: MotionEvent, index: Int, time: Double, action: TouchAction, layout: PlayLayout) =
        TouchEvent(time, event.getPointerId(index), action, layout.playX(event.getX(index)), layout.playY(event.getY(index)))

    /** 判定時間 ＝ songTimeAt(觸控時間) − 延遲補償（data-model〈延遲校正怎麼套用〉） */
    private fun judgeTime(nanos: Long): Double = audio.songTimeAt(nanos) / 1000.0 - game.compensationMs

    private fun eventNanos(event: MotionEvent): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) event.eventTimeNanos else event.eventTime * 1_000_000L

    private fun historicalNanos(event: MotionEvent, h: Int): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            event.getHistoricalEventTimeNanos(h)
        } else {
            event.getHistoricalEventTime(h) * 1_000_000L
        }

    private fun playCues(cues: PlayGame.HitCount) {
        repeat(minOf(cues.normal, 2)) { audio.hit(1f) }
        if (cues.soft > 0) audio.hit(SOFT_HIT_GAIN)
        cues.vibrate(vibration)
    }

    // ---- 畫面執行緒 ----

    /**
     * 每格：用預計顯示的時間問歌曲時間（D-21）、讓判定時間往前走、拿狀態、畫。
     * 回傳要不要畫下一格：遊玩中要；暫停、結束、拿不到聲音時畫面不會動，畫完這一格就停（修正 I）。
     */
    fun renderFrame(holder: SurfaceHolder, layout: PlayLayout, frameTimeNanos: Long, presentNanos: Long): Boolean {
        val live = phase == PlayPhase.Playing
        if (resting) {
            // 停住的那段不算掉格
            frameStats.breakSequence()
            resting = false
        }
        val t0 = System.nanoTime()
        scene.displayMs = audio.songTimeAt(presentNanos) / 1000.0
        renderCues.clear()
        game.advance(judgeNow, renderCues)
        playCues(renderCues)
        game.snapshot(scene.frame, scene.displayMs)
        if (scene.frame.running && scene.displayMs >= game.endMs && !finishPosted) {
            finishPosted = true
            mainHandler.post(::finish)
        }
        updateStats(t0)
        val prepared = System.nanoTime()
        val canvas = try {
            holder.lockHardwareCanvas()
        } catch (_: RuntimeException) {
            null
        } ?: return true
        val locked = System.nanoTime()
        var drawn = locked
        try {
            renderer.draw(canvas, layout, scene)
        } finally {
            drawn = System.nanoTime()
            try {
                holder.unlockCanvasAndPost(canvas)
            } catch (_: RuntimeException) {
            }
        }
        val posted = System.nanoTime()
        frameStats.onFrame(frameTimeNanos, periodNanos, (prepared - t0) + (drawn - locked), posted - t0)
        resting = !live
        return live
    }

    private fun updateStats(now: Long) {
        if (now < nextStatsAtNanos) return
        nextStatsAtNanos = now + STATS_INTERVAL_NANOS
        display?.let { periodNanos = periodOf(it.refreshRate) }
        val clock = (audio.player as? MusicPlayer)?.clockState?.name ?: if (audio.hasMusic) "-" else "系統時鐘（無聲）"
        if (phase == PlayPhase.Playing) lastClockState = clock
        if (!settings.showStats) {
            scene.stats = emptyList()
            return
        }
        val hz = 1e9 / periodNanos
        val outputCode = audio.outputDevice?.kind?.code ?: "-"
        val hitOut = audio.hitSounds.outputLatencyMs?.let { Measurements.fmt(it) } ?: "-"
        val delivery = if (hits > 0) Measurements.fmt(deliverySumNanos / 1e6 / hits) else "-"
        val lowLatency = if (audio.hitSounds.grantedLowLatency) "低延遲" else "一般"
        val offset = game.meanOffset()?.let { (mean, n) -> "${if (mean >= 0) "+" else ""}${Measurements.fmt(mean)}ms（$n 次）" } ?: "-"
        // 只放在左上（暫停鍵右邊到中間之前），不要蓋到上方中間的連擊
        scene.stats = listOf(
            frameStats.recent,
            "螢幕 ${Measurements.fmt(hz)}Hz · 時鐘 $clock · 輸出 $outputCode",
            "打擊音效 $lowLatency · 輸出 ${hitOut}ms · 觸控送達 ${delivery}ms",
            "平均偏差 $offset · 補償 ${game.compensationMs.toInt()}ms",
        )
    }

    private fun recordPlay(label: String) {
        val hitSounds = audio.hitSounds
        Measurements.record(
            Measurements.Play(
                label = label,
                frames = frameStats.summary(),
                displayHz = display?.refreshRate ?: 0f,
                requestedHz = requestedHz,
                frameApi = frameApi,
                hits = hits,
                meanOffsetMs = game.meanOffset()?.first,
                offsetCount = game.meanOffset()?.second ?: 0,
                deliveryAvgMs = if (hits > 0) deliverySumNanos / 1e6 / hits else 0.0,
                deliveryMaxMs = deliveryMaxNanos / 1e6,
                hitOutputLatencyMs = hitSounds.outputLatencyMs,
                hitBurstMs = hitSounds.framesPerBurst * 1000.0 / hitSounds.sampleRate,
                hitLowLatency = hitSounds.grantedLowLatency,
                hitSampleRate = hitSounds.sampleRate,
                hitBufferFrames = hitSounds.bufferFrames,
                clockState = lastClockState,
                output = audio.outputDevice?.let { "${it.kind.code}:${it.name}" } ?: "-",
                hasMusic = audio.hasMusic,
                musicUnderruns = (audio.player as? MusicPlayer)?.underrunCount,
                musicBufferMs = (audio.player as? MusicPlayer)?.bufferMs,
                musicMaxWriteBlockMs = (audio.player as? MusicPlayer)?.maxWriteBlockMs,
                settings = settings,
                compensationMs = output.latency.offsetMs,
                refresh = options.refresh.code,
            ),
        )
    }

    private fun periodOf(refreshRate: Float): Long =
        if (refreshRate > 1f) (1e9 / refreshRate).toLong() else 16_666_667L

    companion object {
        /**
         * 畫面執行緒讓判定時間往前走時，比「現在」再晚這麼多：觸控事件送到主執行緒要一點時間，
         * 不能在還沒收到的觸控之前就把點判成 Miss。Miss 因此晚這麼多才出現（AI 定，原型）。
         */
        const val JUDGE_LAG_MS = 50.0

        /** 畫線經過的點：比點擊小約 4 dB（design-style〈打擊音效〉） */
        const val SOFT_HIT_GAIN = 0.63f

        private const val STATS_INTERVAL_NANOS = 500_000_000L
    }
}
