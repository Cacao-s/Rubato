package com.ruru.rubato.play

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.R
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.settings.outputName
import com.ruru.rubato.ui.UiText

data class OutputLatency(val offsetMs: Int, val basis: Basis) {
    enum class Basis { MEASURED, PRESET, TOUCH_ONLY }
}

class PlayOutput(private var device: OutputDevice?, private val latencyOf: (OutputDevice?) -> OutputLatency) {
    private var played = device

    var latency: OutputLatency = latencyOf(device)
        private set

    var uncalibrated: OutputDevice? by mutableStateOf(null)
        private set

    val calibratedReason: UiText? get() =
        if (latency.basis == OutputLatency.Basis.MEASURED) UiText(R.string.s6_reason_output_calibrated, outputName(device)) else null

    val changedReason: UiText? get() =
        calibratedReason ?: if (uncalibrated == null) UiText(R.string.s6_reason_output_changed, outputName(device)) else null

    fun switchTo(next: OutputDevice?): Boolean {
        val moved = next != device
        device = next
        refresh()
        return moved
    }

    fun refresh() {
        latency = latencyOf(device)
        uncalibrated = device.takeIf { latency.basis == OutputLatency.Basis.PRESET && it != played }
    }

    fun played() {
        played = device
        refresh()
    }
}
