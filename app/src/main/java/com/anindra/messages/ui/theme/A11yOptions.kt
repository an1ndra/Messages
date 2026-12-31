package com.anindra.messages.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.staticCompositionLocalOf
import com.anindra.messages.data.SettingsStore

/**
 * Accessibility mode options. [enabled] is the master gate for the derived
 * flags: while it is false they are no-ops so the app renders exactly as it
 * does without accessibility mode. [fontScale] is the exception — it is a
 * plain text-size preference, so it applies whether or not the master switch
 * is on (a user who picked 115% and never found the master toggle still gets
 * larger text).
 */
data class A11yOptions(
    val enabled: Boolean = false,
    val fontScalePercent: Int = DEFAULT_PERCENT,
    val bold: Boolean = false,
    val highContrast: Boolean = false,
    val reduceMotion: Boolean = false,
    val largeTouchTargets: Boolean = false
) {
    /** App text multiplier applied on top of the system font scale. */
    val fontScale: Float
        get() = fontScalePercent.coerceIn(MIN_PERCENT, MAX_PERCENT) / 100f

    val boldEnabled: Boolean get() = enabled && bold
    val highContrastEnabled: Boolean get() = enabled && highContrast
    val reduceMotionEnabled: Boolean get() = enabled && reduceMotion
    val largeTouchTargetsEnabled: Boolean get() = enabled && largeTouchTargets

    companion object {
        const val MIN_PERCENT = 85
        const val MAX_PERCENT = 130
        const val DEFAULT_PERCENT = 100
        val PERCENT_OPTIONS = listOf(85, 100, 115, 130)
        val DISABLED = A11yOptions()
    }
}

/** True when animations are off system-wide (animator duration scale 0). */
internal fun reduceMotionOrSystemDisabled(reduceMotionEnabled: Boolean, animatorDurationScale: Float): Boolean =
    reduceMotionEnabled || animatorDurationScale == 0f

/** The system animator duration scale: 0 when the user turned animations off. */
fun systemAnimatorDurationScale(context: Context): Float = try {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    )
} catch (_: Exception) {
    1f
}

/**
 * Reduce-motion as the theme should apply it: the app preference, or the
 * system-wide animation switch. Theme.kt (which owns the wiring) should read
 * this instead of [A11yOptions.reduceMotionEnabled] alone.
 */
fun A11yOptions.effectiveReduceMotion(context: Context): Boolean =
    reduceMotionOrSystemDisabled(reduceMotionEnabled, systemAnimatorDurationScale(context))

val LocalReduceMotion = staticCompositionLocalOf { false }
val LocalLargeTouchTargets = staticCompositionLocalOf { false }

/** The accessibility options as stored, for code that has no AppViewModel. */
internal fun SettingsStore.a11yOptions(): A11yOptions = A11yOptions(
    enabled = a11yEnabled,
    fontScalePercent = a11yFontScalePercent,
    bold = a11yBold,
    highContrast = a11yHighContrast,
    reduceMotion = a11yReduceMotion,
    largeTouchTargets = a11yLargeTouch
)
