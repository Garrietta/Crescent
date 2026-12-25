package com.garrietta.crescent.input

import android.content.Context
import android.media.AudioManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View
import com.garrietta.crescent.data.Prefs
import com.garrietta.crescent.keyboard.KeyKind

/** The tap you feel and hear. Effects are made once, so a key press allocates nothing. */
class Feedback(context: Context, private val prefs: Prefs) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val touch = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
    private var effect: VibrationEffect? = null
    private var level = -1

    private var haptics = true
    private var sound = false

    /** Reads the settings; called when the keyboard opens. */
    fun refresh() {
        haptics = prefs.haptics
        sound = prefs.sound
        val l = prefs.hapticLevel
        if (l != level) {
            level = l
            effect = if (l <= 0 || vibrator?.hasVibrator() != true) null
            else if (vibrator.hasAmplitudeControl()) VibrationEffect.createOneShot(12L, (l * 255 / 100).coerceIn(8, 255))
            else VibrationEffect.createOneShot((4 + l / 7).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)
        }
    }

    fun key(v: View, kind: KeyKind) {
        if (haptics) buzz(v, HapticFeedbackConstants.KEYBOARD_TAP)
        if (sound) audio?.playSoundEffect(
            when (kind) {
                KeyKind.DELETE -> AudioManager.FX_KEYPRESS_DELETE
                KeyKind.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KeyKind.ENTER -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }, -1f,
        )
    }

    /** A step along something: the cursor, a word picked, a tool under the thumb. */
    fun step(v: View) {
        if (haptics) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun buzz(v: View, system: Int) {
        val e = effect
        if (e == null) v.performHapticFeedback(system) else try {
            vibrator?.vibrate(e, touch)
        } catch (_: Exception) {
            v.performHapticFeedback(system)
        }
    }
}
