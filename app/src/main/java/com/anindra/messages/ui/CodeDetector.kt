package com.anindra.messages.ui

import com.anindra.messages.data.BoundedCache

/**
 * Generic code ranges in a message body (#702 follow-up): tracking
 * numbers, transaction/account references and similar digit-bearing
 * tokens that are not phone numbers, OTP codes or URLs. They get the
 * OTP treatment — underlined, tap copies — never a Call action.
 *
 * Two shapes qualify: a contiguous alphanumeric token mixing letters
 * with at least three digits (tracking and reference numbers), and a
 * pure digit run, optionally space/dash grouped, of six or more
 * digits. Dates, times and amounts are excluded by shape, and the
 * caller drops anything already claimed as a URL, OTP or phone.
 */
object CodeDetector {

    private val ALNUM = Regex("""[A-Za-z0-9]+""")
    private val DIGITS = Regex("""\d+(?:[ -]\d+)*""")
    private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
    private val DMY_DATE = Regex("""\d{1,2}-\d{1,2}-\d{2,4}""")
    private val SPACED_DATE = Regex("""\d{1,2} \d{1,2} \d{4}""")
    private val CURRENCY = Regex("""₹|€|£|\$|Rs\.?|INR|\bUSD\b|\bEUR\b""", RegexOption.IGNORE_CASE)

    private const val CACHE_ENTRIES = 512
    private val cache = BoundedCache<String, List<IntRange>>(CACHE_ENTRIES)

    fun findRanges(body: String): List<IntRange> {
        // Both shapes need a 6-character token containing digits, so shorter
        // or digit-less bodies cannot match and skip both scans.
        if (body.length < 6 || body.none { it.isDigit() }) return emptyList()
        cache.get(body)?.let { return it }
        val out = mutableListOf<IntRange>()
        fun accept(range: IntRange) {
            if (out.any { range.first <= it.last && it.first <= range.last }) return
            out += range
        }
        for (m in ALNUM.findAll(body)) {
            val token = m.value
            if (token.any { it.isDigit() } && token.any { it.isLetter() }) {
                if (token.length in 6..34 && token.count { it.isDigit() } >= 3) accept(m.range)
            }
        }
        for (m in DIGITS.findAll(body)) {
            val token = m.value
            val digits = token.count { it.isDigit() }
            if (digits !in 6..34) continue
            if (ISO_DATE.matches(token) || DMY_DATE.matches(token) || SPACED_DATE.matches(token)) continue
            if (CURRENCY.containsMatchIn(body.substring(maxOf(0, m.range.first - 8), m.range.first))) continue
            accept(m.range)
        }
        return out.sortedBy { it.first }.also { cache.put(body, it) }
    }
}
