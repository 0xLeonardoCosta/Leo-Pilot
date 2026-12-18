package com.leopilot.app.util

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Bipes e vibração para avisos durante o voo (toca mesmo com o app em primeiro plano no volume de alarme). */
object Alarm {
    private var tone: ToneGenerator? = null
    private var vibrator: Vibrator? = null
    private val scope = CoroutineScope(Dispatchers.Default)

    fun init(context: Context) {
        tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
        @Suppress("DEPRECATION")
        vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun beep(times: Int = 1) = scope.launch {
        repeat(times) {
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
            delay(300)
        }
    }

    /** Alarme forte: obstáculo, bateria, perda de controle. */
    fun alarm() = scope.launch {
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400), -1))
        repeat(3) {
            tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 500)
            delay(650)
        }
    }
}
