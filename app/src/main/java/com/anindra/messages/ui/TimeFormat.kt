package com.anindra.messages.ui

import android.content.Context
import com.anindra.messages.data.CalendarSystem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun is24HourFormat(context: Context): Boolean =
    android.text.format.DateFormat.is24HourFormat(context)

fun timePattern(is24Hour: Boolean): String = if (is24Hour) "HH:mm" else "h:mm a"

/** CLDR skeleton for [timePattern]: fields only, separators are locale data. */
internal fun timeSkeleton(is24Hour: Boolean): String = if (is24Hour) "HHmm" else "hmma"

private val androidTimeResolver = SkeletonResolver { locale, skeleton ->
    try {
        android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton) ?: ""
    } catch (_: Exception) {
        ""
    }
}

private val timeCache = HashMap<String, DateTimeFormatter>()

private fun timeCacheKey(locale: Locale, skeleton: String) = "${locale.toLanguageTag()}|$skeleton"

/**
 * Formatters are cached per locale, not built once for the process. The previous
 * top-level `val`s captured Locale.getDefault() during class initialisation, so
 * after a per-app language change they kept formatting in the old language.
 * Mirrors [dateFormatter] in DatePatterns.kt.
 */
internal fun timeOnlyFormatter(
    is24Hour: Boolean,
    locale: Locale,
    resolver: SkeletonResolver
): DateTimeFormatter {
    val skeleton = timeSkeleton(is24Hour)
    val key = timeCacheKey(locale, skeleton)
    synchronized(timeCache) { timeCache[key] }?.let { return it }
    // Off-device the platform resolver returns null; the literal pattern is the
    // same formatter the skeleton resolves to in the source locale.
    val pattern = resolver.resolve(locale, skeleton).takeIf { it.isNotBlank() }
        ?: timePattern(is24Hour)
    val formatter = DateTimeFormatter.ofPattern(pattern, locale)
    synchronized(timeCache) { timeCache[key] = formatter }
    return formatter
}

fun timeOnlyFormatter(is24Hour: Boolean, locale: Locale): DateTimeFormatter =
    timeOnlyFormatter(is24Hour, locale, androidTimeResolver)

fun timeOnlyFormatter(is24Hour: Boolean): DateTimeFormatter =
    timeOnlyFormatter(is24Hour, Locale.getDefault())

internal fun clearTimeFormatterCache() {
    synchronized(timeCache) { timeCache.clear() }
}

/**
 * A timestamp as "date, time", with the date in the chosen [calendar]. The
 * clock is unaffected: hours and minutes read the same in every calendar.
 */
fun formatDateTime(
    ts: Long,
    style: DateStyle,
    is24Hour: Boolean,
    calendar: CalendarSystem,
    locale: Locale = Locale.getDefault()
): String {
    val zone = ZoneId.systemDefault()
    val date = formatDate(ts, style, calendar, locale, zone)
    val time = timeOnlyFormatter(is24Hour, locale).format(Instant.ofEpochMilli(ts).atZone(zone))
    return "$date, $time"
}
