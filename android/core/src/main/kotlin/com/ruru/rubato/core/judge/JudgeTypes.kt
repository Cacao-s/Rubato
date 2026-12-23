package com.ruru.rubato.core.judge

import com.ruru.rubato.core.geometry.Geometry
import kotlin.math.abs

/** 判定四級（F3、WD-10）；`code` 是代碼（D-14），`scorePercent` 是拿到的分數比例（F4） */
enum class Grade(val code: String, val scorePercent: Int) {
    PERFECT("perfect", 100),
    GREAT("great", 70),
    GOOD("good", 30),
    MISS("miss", 0),
}

/**
 * 判定參數。時間範圍上架版定案（使用者 2026-12-23）：Perfect ±50、Great ±100、Good ±150 毫秒，常數在 [JudgeConfig.PERFECT_MS] 等（D-13）；
 * 按的範圍、放開的寬容仍是「試玩原型再定」的預設值（F3、design〈待補〉）。
 * 時間是毫秒，距離是遊玩區高度單位（D-13）。
 */
data class JudgeConfig(
    /** Perfect：差距在 ±這麼多毫秒內 */
    val perfectMs: Double = PERFECT_MS,
    /** Great */
    val greatMs: Double = GREAT_MS,
    /** Good；超過就不算按到，時間過了 Good 還沒按是 Miss */
    val goodMs: Double = GOOD_MS,
    /** 按下要落在節奏點中心這個距離內（design：1.3 r，原型） */
    val hitRadius: Double = Geometry.HIT_RADIUS,
    /** 畫線後面的點：判定線經過時，手指離那個點這個距離內才算跟上（AI 定，試玩原型再定） */
    val lineFollowRadius: Double = Geometry.NOTE_RADIUS * 2,
    /** 長按在結束前這麼多毫秒內放開仍算按完（F3 寫「消失前放開算 Miss」，預設 0；試玩原型再定） */
    val holdReleaseToleranceMs: Double = 0.0,
    /** 畫線在轉折點分成兩條：前一條結束後這麼久內，沒放開的手指在下一條線頭上就算按下（AI 定，試玩原型再定） */
    val lineChainWindowMs: Double = 500.0,
) {
    init {
        require(perfectMs >= 0 && perfectMs <= greatMs && greatMs <= goodMs) {
            "windows must satisfy 0 <= perfect <= great <= good"
        }
        require(hitRadius > 0 && lineFollowRadius > 0) { "radii must be > 0" }
        require(holdReleaseToleranceMs >= 0 && lineChainWindowMs >= 0) { "tolerances must be >= 0" }
    }

    companion object {
        /** 上架版定案的判定時間範圍（毫秒，使用者 2026-12-23）：Perfect ±50 */
        const val PERFECT_MS = 50.0
        /** Great ±100 */
        const val GREAT_MS = 100.0
        /** Good ±150 */
        const val GOOD_MS = 150.0
    }

    /** 按下的時間差（按下 − 判定時間）換成判定；超過 Good 回 null（不算按到這個點） */
    fun gradeFor(offsetMs: Double): Grade? {
        val distance = abs(offsetMs)
        return when {
            distance <= perfectMs -> Grade.PERFECT
            distance <= greatMs -> Grade.GREAT
            distance <= goodMs -> Grade.GOOD
            else -> null
        }
    }
}

enum class TouchAction {
    DOWN,
    MOVE,
    UP,

    /** 系統取消觸控（暫停時的 ACTION_CANCEL）：只結束手指追蹤，不判 Miss（design S6） */
    CANCEL,
}

/**
 * 觸控事件。`timeMs` 是判定用的歌曲時間（`songTimeAt(觸控時間)` 扣掉延遲校正，data-model〈延遲校正怎麼套用〉），
 * `x`、`y` 是遊玩區比例座標；`pointerId` 區分同時按的每一根手指。
 */
data class TouchEvent(
    val timeMs: Double,
    val pointerId: Int,
    val action: TouchAction,
    val x: Double,
    val y: Double,
)

/**
 * 一個判定單位的結果。`noteIndex` 是傳進來的節奏點清單的索引；`pointIndex` 0 是點擊、長按、線頭，
 * 1 以後是畫線後面的第幾個點。`offsetMs` 是按下 − 判定時間，Miss 和畫線後面的點是 null。
 */
data class Judgment(
    val noteIndex: Int,
    val pointIndex: Int,
    val grade: Grade,
    val timeMs: Double,
    val offsetMs: Double?,
)

/** 判定過程中送給畫面的事件 */
sealed interface JudgeEvent {
    /** 一個判定單位定了（照這個順序算連擊） */
    data class Judged(val judgment: Judgment) : JudgeEvent

    /** 長按按下：記下頭的判定（打擊音效在這時響）；這個判定單位要到長按結束才定，判定文字、連擊也等那時才出（design） */
    data class HoldPressed(val noteIndex: Int, val grade: Grade, val offsetMs: Double, val timeMs: Double) : JudgeEvent

    /** 暫停時正在按的長按、畫線：先前的判定作廢，倒回後重新判定（F3、design S6） */
    data class Voided(val noteIndex: Int, val judgments: List<Judgment>) : JudgeEvent
}

enum class NoteState {
    /** 還沒判定 */
    PENDING,

    /** 長按按著、畫線跟著中 */
    ACTIVE,

    /** 判定完 */
    DONE,
}
