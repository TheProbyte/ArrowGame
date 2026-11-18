package com.theprobyte.arrowgame

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Haptics composed from the vibrator's primitives where the device supports them
 * (API 30+), falling back to standard view feedback.
 */
class Haptics(context: Context) {
    var enabled = true

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private fun supports(vararg primitives: Int): Boolean =
        Build.VERSION.SDK_INT >= 31 && vibrator?.hasVibrator() == true &&
            vibrator.areAllPrimitivesSupported(*primitives)

    private val lowTick = supports(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
    private val thud = supports(VibrationEffect.Composition.PRIMITIVE_THUD)
    private val tick = supports(VibrationEffect.Composition.PRIMITIVE_TICK)

    /**
     * An arrow escaped. [strength] 0..1 grows with a flow run; long arrows roll out with
     * a soft texture of ticks; the last arrow lands with a deeper thud.
     */
    fun escape(view: View, strength: Float = 0f, length: Int = 2, last: Boolean = false) {
        if (!enabled) return
        if (lowTick) compose {
            addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, (0.45f + 0.35f * strength).coerceAtMost(1f))
            if (length >= 6) {
                repeat(minOf(5, length / 2)) { addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.22f, 28) }
            }
            if (last) {
                if (thud) addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.55f, 60)
                if (tick) addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.7f, 90)
            }
        } else view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** A sliding arrow hit its blocker. */
    fun impact(view: View) {
        if (!enabled) return
        if (thud) compose { addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.45f) }
        else view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** Long-press preview opened. */
    fun preview(view: View) {
        if (!enabled) return
        if (tick) compose { addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.5f) }
        else view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** Board cleared: a soft rising flutter. */
    fun clear(view: View) {
        if (!enabled) return
        if (tick) compose {
            addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.25f)
            addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.4f, 70)
            addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f, 70)
        } else view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    private inline fun compose(block: VibrationEffect.Composition.() -> Unit) {
        if (Build.VERSION.SDK_INT < 30) return
        val c = VibrationEffect.startComposition()
        c.block()
        vibrator?.vibrate(c.compose())
    }
}
