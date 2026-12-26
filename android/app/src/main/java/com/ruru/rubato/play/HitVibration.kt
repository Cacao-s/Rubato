package com.ruru.rubato.play

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors

/** The short vibrations that go with the hit sounds. */
interface HitVibration {
    /** [soft] is a following point of a line, everything else is a press. Any thread. */
    fun hit(soft: Boolean)
}

/** One vibration for everything hit at the same moment; a press wins over the points of a line. */
fun PlayGame.HitCount.vibrate(on: HitVibration?) {
    if (normal + soft > 0) on?.hit(soft = normal == 0)
}

class LiveVibration private constructor(private val vibrator: Vibrator) : HitVibration {
    private val press = effect(VibrationEffect.EFFECT_CLICK, ms = 14, amplitude = 200)
    private val point = effect(VibrationEffect.EFFECT_TICK, ms = 8, amplitude = 90)

    override fun hit(soft: Boolean) = worker.execute { play(if (soft) point else press) }

    private fun effect(predefined: Int, ms: Long, amplitude: Int): VibrationEffect =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            VibrationEffect.createPredefined(predefined)
        } else {
            VibrationEffect.createOneShot(ms, if (vibrator.hasAmplitudeControl()) amplitude else VibrationEffect.DEFAULT_AMPLITUDE)
        }

    private fun play(effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
        }
    }

    companion object {
        private val worker = Executors.newSingleThreadExecutor { Thread(it, "hit-vibration").apply { isDaemon = true } }

        /** Null when the device cannot vibrate, like most tablets. */
        fun ifSupported(context: Context): LiveVibration? {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            return vibrator?.takeIf { it.hasVibrator() }?.let(::LiveVibration)
        }
    }
}
