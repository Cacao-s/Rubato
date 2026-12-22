package com.ruru.rubato.prepare

import com.ruru.rubato.core.audio.OutputDevice

/** S14 開始前要提醒的事（design S14、〈觸控測試與提醒〉） */
sealed interface PrepareAlert {
    /** 找不到音樂：沒有聲音照樣玩，補償用固定的觸控常數（F8、M-27） */
    data object MissingMusic : PrepareAlert

    /** 這個輸出裝置沒校正過（UQ-03）：可以去校正，或跳過用預設值 */
    data class Uncalibrated(val device: OutputDevice) : PrepareAlert

    /** 同時點數超過手機偵測得到的根數；[fingers] 為 null 是還沒測過（拿系統保證的根數比） */
    data class TouchLimit(val simultaneous: Int, val fingers: Int?, val guaranteed: Int) : PrepareAlert
}

/** 使用者在這一次 S14 已經處理掉的提醒 */
data class PrepareAnswers(
    val missingMusicAccepted: Boolean = false,
    val calibrationSkipped: Boolean = false,
    val touchAccepted: Boolean = false,
)

object PrepareChecks {
    /**
     * 目前還要提醒什麼，依序：找不到音樂、沒校正、觸控。沒有就是可以直接進 S5。
     * - 沒有聲音時校正值用不到，不提醒校正（M-27）。
     * - 觸控：測過就和測到的比，同一個遊戲同一版同一根數提醒過就不再提醒；沒測過就和系統保證的 2 或 5 根比。
     */
    fun alerts(
        hasMusic: Boolean,
        output: OutputDevice?,
        calibrated: Boolean,
        simultaneous: Int,
        touchMax: Int?,
        guaranteedFingers: Int,
        alreadyWarned: Boolean,
        answers: PrepareAnswers,
    ): List<PrepareAlert> = buildList {
        if (!hasMusic && !answers.missingMusicAccepted) add(PrepareAlert.MissingMusic)
        if (hasMusic && output != null && !calibrated && !answers.calibrationSkipped) add(PrepareAlert.Uncalibrated(output))
        val limit = touchMax ?: guaranteedFingers
        if (simultaneous > limit && !answers.touchAccepted && !(touchMax != null && alreadyWarned)) {
            add(PrepareAlert.TouchLimit(simultaneous, touchMax, guaranteedFingers))
        }
    }
}
