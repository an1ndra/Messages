package com.anindra.messages.ui

import java.util.Locale

/** One position the device reported, with what it claims to be worth. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    /** Metres of uncertainty, as the provider reported it. */
    val accuracyMeters: Float
)

/**
 * What the location dialog knows while it works.
 *
 * [Locating] keeps the previous fix so a reload does not blank the dialog: the
 * coordinates a person can already see stay put while a better one is sought,
 * which is the difference between "refreshing" and "starting over".
 */
sealed interface LocationFixState {
    object Idle : LocationFixState
    data class Locating(val previous: LocationFix? = null) : LocationFixState
    data class Ready(val fix: LocationFix) : LocationFixState
    object Failed : LocationFixState
}

/**
 * The judgement calls about a fix, kept out of the dialog so they can be tested
 * without a device that has a sky above it.
 */
object LocationFixRules {

    /**
     * Good enough to find a door. Coarser than this and the link drops the
     * reader in a suburb, which is worth saying before it is sent rather than
     * after it is read.
     */
    const val PRECISE_METERS = 20f

    /** A fix the provider says is at least this good. */
    fun isPrecise(fix: LocationFix): Boolean =
        fix.accuracyMeters > 0f && fix.accuracyMeters <= PRECISE_METERS

    /**
     * The accuracy as a distance a person reads without converting: "8 m",
     * "120 m", "1.4 km". A provider that reports nothing usable (`0` or a
     * negative radius) reads as unknown rather than as perfect.
     */
    fun accuracyLabel(accuracyMeters: Float): String = when {
        accuracyMeters <= 0f -> "—"
        accuracyMeters < 1_000f -> "${Math.round(accuracyMeters)} m"
        else -> String.format(Locale.ROOT, "%.1f km", accuracyMeters / 1_000f)
    }

    /** Six decimals is about 10 cm, which is finer than any phone's fix. */
    fun formatCoordinate(value: Double): String =
        String.format(Locale.ROOT, "%.6f", value)

    /** The fix carried by a state, if any, so a reload can keep it on screen. */
    fun fixOf(state: LocationFixState): LocationFix? = when (state) {
        is LocationFixState.Ready -> state.fix
        is LocationFixState.Locating -> state.previous
        else -> null
    }
}
