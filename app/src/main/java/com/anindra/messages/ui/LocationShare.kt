package com.anindra.messages.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.util.Locale

/**
 * A location shared in a text.
 *
 * The link is a `geo:` URI rather than a picture of a map: it survives being
 * forwarded, it opens in whatever maps app the recipient has, and it costs one
 * SMS instead of an MMS. Nothing here touches the network — the point of the
 * feature is that a pinned map would not work on the phone that needs it.
 */
object LocationShare {

    /**
     * Five decimals is about 1.1 m — street level, but not the ~10 cm a
     * six-decimal link advertised. The recipient gets a rough area unless the
     * sender edits the dialog's field to be more precise on purpose.
     */
    internal const val DECIMALS = 5

    /** Pure formatter for the coordinates alone; [geoLink] wraps it. */
    internal fun formatCoordinates(latitude: Double, longitude: Double): String =
        String.format(Locale.ROOT, "%.${DECIMALS}f,%.${DECIMALS}f", latitude, longitude)

    fun geoLink(latitude: Double, longitude: Double): String =
        "geo:" + formatCoordinates(latitude, longitude)

    /** The same link with a human label, which is what most people will read. */
    fun geoLink(latitude: Double, longitude: Double, label: String): String {
        val clean = label.trim()
        if (clean.isEmpty()) return geoLink(latitude, longitude)
        // Encode the separators a query cannot carry. URLEncoder would turn
        // spaces into '+', which a geo: parser reads as a literal plus.
        val encoded = clean
            .replace("%", "%25")
            .replace(" ", "%20")
            .replace("?", "%3F")
            .replace("&", "%26")
            .replace("#", "%23")
        return geoLink(latitude, longitude) + "?q=" + encoded
    }

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * The last fix the device already has, if any.
     *
     * Deliberately the last known location and not a request: a single text is
     * not a reason to make the GPS spin for thirty seconds, and a stale fix that
     * the user can see and edit beats a button that appears to do nothing. The
     * dialog shows the coordinates it filled in, so a stale one is obvious.
     */
    @SuppressLint("MissingPermission")
    fun lastKnown(context: Context): Pair<Double, Double>? {
        if (!hasPermission(context)) return null
        return try {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return null
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            val fixes: List<Location> = providers.mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }
            val newest = fixes.maxByOrNull { it.time } ?: return null
            newest.latitude to newest.longitude
        } catch (_: Exception) {
            null
        }
    }

    /** How long a fresh request waits before it reports what it has. */
    const val FIX_TIMEOUT_MS = 20_000L

    /**
     * Asks the device for a fix now, reporting every one that arrives.
     *
     * The last known location is handed over first, as [LocationFixState.Locating]'s
     * previous fix, so the dialog has something on screen while the GPS answers.
     * The request stops as soon as a precise fix arrives, at the timeout with
     * whatever it has, or when the returned cancel is called (the dialog closing,
     * or Reload starting a new one). Every exit removes the listener: a leak here
     * would keep the radio awake after the message is sent.
     */
    @SuppressLint("MissingPermission")
    fun requestFix(
        context: Context,
        onState: (LocationFixState) -> Unit
    ): () -> Unit {
        if (!hasPermission(context)) {
            onState(LocationFixState.Failed)
            return {}
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (manager == null) {
            onState(LocationFixState.Failed)
            return {}
        }
        val previous = lastKnown(context)?.let { (lat, lng) ->
            LocationFix(lat, lng, accuracyMeters = 0f)
        }
        val request = OneShotFix(manager, onState)
        request.start(previous)
        android.util.Log.d("LocationFix", "requested previous=${previous != null}")
        return request::cancel
    }

    @SuppressLint("MissingPermission")
    private class OneShotFix(
        private val manager: LocationManager,
        private val onState: (LocationFixState) -> Unit,
    ) : LocationListener {

        private val handler = Handler(Looper.getMainLooper())
        private var best: LocationFix? = null
        private var done = false

        fun start(previous: LocationFix?) {
            onState(LocationFixState.Locating(previous))
            val accepted = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER
            ).count { provider ->
                runCatching {
                    manager.requestLocationUpdates(provider, 0L, 0f, this, Looper.getMainLooper())
                    true
                }.getOrDefault(false)
            }
            if (accepted == 0) {
                finish(LocationFixState.Failed)
                return
            }
            handler.postDelayed(
                {
                    android.util.Log.d("LocationFix", "timeout best=${best != null}")
                    finish(best?.let { LocationFixState.Ready(it) } ?: LocationFixState.Failed)
                },
                FIX_TIMEOUT_MS
            )
        }

        override fun onLocationChanged(location: Location) {
            val fix = LocationFix(location.latitude, location.longitude, location.accuracy)
            val current = best
            if (current == null || fix.accuracyMeters < current.accuracyMeters) best = fix
            // Report every fix: the dialog says how good it is, and a better one
            // may still be on its way.
            onState(LocationFixState.Ready(best ?: fix))
            android.util.Log.d(
                "LocationFix",
                "fix accuracy=${LocationFixRules.accuracyLabel(fix.accuracyMeters)} " +
                    "precise=${LocationFixRules.isPrecise(fix)}"
            )
            if (LocationFixRules.isPrecise(fix)) finish(null)
        }

        fun cancel() = finish(null)

        // LocationListener's other callbacks are default methods only from API
        // 30. On 29 the platform calls them straight into the object, and a
        // Kotlin implementation that leaves them out dies with
        // AbstractMethodError the moment a provider changes state — which is
        // exactly what happened on the API-29 emulator.
        override fun onProviderEnabled(provider: String) = Unit

        override fun onProviderDisabled(provider: String) = Unit

        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        private fun finish(state: LocationFixState?) {
            if (done) return
            done = true
            runCatching { manager.removeUpdates(this) }
            handler.removeCallbacksAndMessages(null)
            state?.let(onState)
        }
    }
}
