package com.anindra.messages.data

import java.util.zip.CRC32

/**
 * Per-conversation notification vibration patterns (#676).
 *
 * Stored as a comma-separated list of durations in milliseconds, alternating
 * off/on starting with the initial delay, matching Android's
 * `NotificationChannel.setVibrationPattern(long[])` contract. The empty string
 * means the channel keeps Android's default vibration.
 */
object VibrationPattern {
    const val DEFAULT = ""

    val SHORT = longArrayOf(0, 80)
    val DOUBLE = longArrayOf(0, 80, 100, 80)
    val LONG = longArrayOf(0, 400)
    val HEARTBEAT = longArrayOf(0, 100, 100, 100, 400, 100, 100, 100)

    val SHORT_KEY = encode(SHORT)
    val DOUBLE_KEY = encode(DOUBLE)
    val LONG_KEY = encode(LONG)
    val HEARTBEAT_KEY = encode(HEARTBEAT)

    val PRESET_KEYS = listOf(DEFAULT, SHORT_KEY, DOUBLE_KEY, LONG_KEY, HEARTBEAT_KEY)

    private const val MAX_ENTRIES = 20
    private const val MAX_STEP_MS = 5_000L
    private const val MAX_TOTAL_MS = 30_000L

    fun encode(pattern: LongArray): String = pattern.joinToString(",")

    fun parse(input: String): LongArray? {
        val parts = input.trim().split(Regex("[,\\s;]+")).filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > MAX_ENTRIES || parts.size % 2 != 0) return null
        val values = LongArray(parts.size)
        for ((index, part) in parts.withIndex()) {
            val value = part.toLongOrNull() ?: return null
            if (index == 0) {
                if (value !in 0..MAX_STEP_MS) return null
            } else if (value !in 1..MAX_STEP_MS) {
                return null
            }
            values[index] = value
        }
        if (values.sum() > MAX_TOTAL_MS) return null
        return values
    }

    fun canonical(input: String): String? = parse(input)?.let(::encode)

    /** The pattern the channel is seeded with, or null for Android's default. */
    fun decode(stored: String): LongArray? =
        if (stored.isBlank()) null else parse(stored)

    /**
     * Channel-id suffix for a custom pattern. A channel's vibration is immutable
     * after creation, so changing the pattern moves the chat to a new channel
     * while the old one is removed. Blank (default) has no suffix, keeping the
     * chat's original stable id.
     */
    fun channelSuffix(stored: String): String = when {
        stored.isBlank() -> ""
        stored == SHORT_KEY -> "vpshort"
        stored == DOUBLE_KEY -> "vpdouble"
        stored == LONG_KEY -> "vplong"
        stored == HEARTBEAT_KEY -> "vpheart"
        else -> "vpc" + CRC32().apply { update(stored.toByteArray(Charsets.UTF_8)) }
            .value.toString(16).padStart(8, '0')
    }
}
