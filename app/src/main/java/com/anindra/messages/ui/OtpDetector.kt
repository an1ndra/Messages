package com.anindra.messages.ui

import com.anindra.messages.data.BoundedCache

object OtpDetector {

    // ── Tier 1: STRONG keywords (high precision, low false-positives) ──
    private val STRONG_KEYWORD = Regex(
        """(?i)\b(otp|one[\s-]?time|verification|verify|passcode|2fa|security[\s-]?code)\b"""
    )

    // ── Tier 2: WEAK keywords (need tighter context before trusting) ──
    private val WEAK_KEYWORD = Regex(
        """(?i)\b(code|pin|token|password)\b"""
    )

    // ── Alphanumeric OTP: letters and digits mixed, 4-8 chars ──
    private val ALPHA_NUM_OTP = Regex(
        """(?<![A-Za-z0-9])((?=[A-Za-z0-9]*[A-Za-z])(?=[A-Za-z0-9]*\d)[A-Za-z0-9]{4,8})(?![A-Za-z0-9])"""
    )

    // ── Google prefixed code: "G-12345" — only the digits are the code ──
    private val GOOGLE_PREFIXED = Regex("""(?<![A-Za-z0-9])[Gg]-(\d{4,8})(?!\d)""")

    // ── Digit patterns ──
    private val GROUPED_6 = Regex("""(?<![\d-])(\d{3})[ -](\d{3})(?![\d-])""")
    private val GROUPED_8 = Regex("""(?<![\d-])(\d{4})[ -](\d{4})(?![\d-])""")
    private val GROUPED = listOf(GROUPED_6, GROUPED_8)
    private val BARE_6 = Regex("""(?<!\d)(\d{6})(?!\d)""")
    private val BARE_4_8 = Regex("""(?<!\d)(\d{4,8})(?!\d)""")
    private val YEAR = Regex("""(19|20)\d{2}""")

    // ── Filter: exclude money prefixes ──
    private val MONEY_PREFIX = Regex("""(?:₹|€|£|\$|Rs\.?|INR)\P{L}*""", RegexOption.IGNORE_CASE)

    // ── Per-rule patterns, compiled once instead of on every bubble ──
    private val STRONG_BEFORE = Regex(
        """(?i)\b(otp|one[\s-]?time|verification|verify|passcode|2fa|security[\s-]?code)\b\D{1,8}(\d{4,8})(?!\d)"""
    )
    private val STRONG_AFTER = Regex(
        """(?i)(?<!\d)(\d{4,8})(?:\s*(?:is|:))?\s+(?:(?:your|the|my|google|app|login|bank)\s+){0,3}(?:verification[\s-]?code|one[\s-]?time[\s-]?code|otp|passcode|2fa|security[\s-]?code|verify)\b"""
    )
    private val STRONG_NEARBY = Regex(
        """(?i)(?<!\d)(\d{4,8})(?!\d)[^\p{L}\d]{0,3}(?:\p{L}{2,10}\s+){0,2}(?:otp|one[\s-]?time|verification|verify|passcode|2fa|security[\s-]?code)\b"""
    )
    private val WEAK_TIGHT = Regex("""(?i)\b(code|pin|token|password)\b\D{1,3}(\d{4,8})(?!\d)""")
    private val WEAK_LOOSE = Regex("""(?i)\b(code|pin|token|password)\b\D{1,5}(\d{4,8})(?!\d)""")
    private val WEAK_AFTER = Regex(
        """(?i)(?<!\d)(\d{4,8})\s*(?:is|:)\s+(?:(?:your|the|my)\s+){0,2}(?:code|pin|token|password)\b"""
    )
    private val NEARBY_YEAR_KEYWORD = Regex("""(?i)(otp|code|pin|verification|passcode|2fa)""")

    private const val CACHE_ENTRIES = 512
    private val cache = BoundedCache<String, List<IntRange>>(CACHE_ENTRIES)

    // ── Key: keyword → distance to nearby digit group ──
    private data class Candidate(val range: IntRange, val distance: Int)

    fun findRanges(body: String): List<IntRange> {
        if (body.isEmpty()) return emptyList()
        cache.get(body)?.let { return it }

        val hasStrong = STRONG_KEYWORD.containsMatchIn(body)
        val hasWeak = WEAK_KEYWORD.containsMatchIn(body)
        val result = if (!hasStrong && !hasWeak) {
            // Every rule below needs one of the two keywords; ordinary chat
            // bubbles skip the scans entirely.
            emptyList()
        } else {
            val candidates = mutableListOf<Candidate>()

            if (hasStrong) {
                // ── 1. STRONG keyword + digit window (tight) ──
                _strongKeywordBefore(body, candidates)
                _strongKeywordAfter(body, candidates)
                _strongKeywordNearby(body, candidates)
                _strongKeywordGrouped(body, candidates)
                _googlePrefixed(body, candidates)
            }

            if (hasWeak) {
                // ── 2. WEAK keyword requires co-occurrence with STRONG or tighter window ──
                _weakKeywordTight(body, candidates, hasStrong)
                _weakKeywordAfter(body, candidates)
            }

            if (hasStrong) {
                // ── 3. Fallback: strong keyword + bare 6-digit ──
                _strongFallbackBare6(body, candidates)

                // ── 4. Fallback: alphanumeric OTP (only with strong keyword) ──
                _alphanumericFallback(body, candidates)
            }

            // ── Deduplicate + pick closest to any keyword ──
            _resolveCandidates(body, candidates)
        }
        cache.put(body, result)
        return result
    }

    // ── Strong: "Your otp 1234" ──
    private fun _strongKeywordBefore(body: String, out: MutableList<Candidate>) {
        for (m in STRONG_BEFORE.findAll(body)) {
            val range = m.groups[2]?.range ?: continue
            val dist = range.first - m.range.first
            out += Candidate(range, dist)
        }
    }

    // ── Strong: "1234 is your verification code" ──
    private fun _strongKeywordAfter(body: String, out: MutableList<Candidate>) {
        for (m in STRONG_AFTER.findAll(body)) {
            val range = m.groups[1]?.range ?: continue
            val dist = m.range.last - range.last
            out += Candidate(range, dist)
        }
    }

    // ── Strong: "Use 1234 to verify your number" ──
    //    The code comes first and the keyword a word or two later, which the
    //    "is/:" forms above do not cover: a bank that writes "Use 1234 to
    //    verify your mobile number" left the code undetected.
    private fun _strongKeywordNearby(body: String, out: MutableList<Candidate>) {
        for (m in STRONG_NEARBY.findAll(body)) {
            val range = m.groups[1]?.range ?: continue
            val dist = m.range.last - range.last
            out += Candidate(range, dist)
        }
    }

    // ── Google: "G-12345" is a prefix, not part of the code ──
    private fun _googlePrefixed(body: String, out: MutableList<Candidate>) {
        for (m in GOOGLE_PREFIXED.findAll(body)) {
            val range = m.groups[1]?.range ?: continue
            out += Candidate(range, range.first - m.range.first)
        }
    }

    // ── Strong: any keyword present → also scan grouped digits ──
    private fun _strongKeywordGrouped(body: String, out: MutableList<Candidate>) {
        for (regex in GROUPED) {
            for (m in regex.findAll(body)) {
                out += Candidate(m.range, 999) // grouped = loose proximity
            }
        }
    }

    // ── Weak keyword: require STRONG keyword co-occurrence OR tight window (3 chars) ──
    private fun _weakKeywordTight(
        body: String,
        out: MutableList<Candidate>,
        hasStrong: Boolean
    ) {
        // Tight window: keyword within 3 chars of digits
        val tightMatches = WEAK_TIGHT.findAll(body).toList()
        for (m in tightMatches) {
            val range = m.groups[2]?.range ?: continue
            val dist = range.first - m.range.first
            out += Candidate(range, dist)
        }
        // If no tight match found but strong keyword exists, also accept weak matches with 5-char window
        if (hasStrong && tightMatches.isEmpty()) {
            for (m in WEAK_LOOSE.findAll(body)) {
                val range = m.groups[2]?.range ?: continue
                out += Candidate(range, 5)
            }
        }
    }

    // ── Weak keyword AFTER digits, but only with an explicit connector
    //    ("1122 is your PIN", "1122: your code"). Without the connector this
    //    would fire on ordinary prose like "Copyright 2024 code review". ──
    private fun _weakKeywordAfter(body: String, out: MutableList<Candidate>) {
        for (m in WEAK_AFTER.findAll(body)) {
            val range = m.groups[1]?.range ?: continue
            val dist = m.range.last - range.last
            out += Candidate(range, dist)
        }
    }

    // ── Fallback: strong keyword + bare 6 digits ──
    private fun _strongFallbackBare6(body: String, out: MutableList<Candidate>) {
        if (out.isNotEmpty()) return
        for (m in BARE_6.findAll(body)) {
            out += Candidate(m.range, 999)
        }
    }

    // ── Fallback: alphanumeric OTP with strong keyword ──
    private fun _alphanumericFallback(body: String, out: MutableList<Candidate>) {
        if (out.isNotEmpty()) return
        for (m in ALPHA_NUM_OTP.findAll(body)) {
            out += Candidate(m.range, 999)
        }
    }

    // ── Resolve: deduplicate, filter false-positives, pick closest to keyword ──
    private fun _resolveCandidates(body: String, raw: List<Candidate>): List<IntRange> {
        if (raw.isEmpty()) return emptyList()

        // Sort by distance (closest to keyword first), then by position
        val sorted = raw.sortedBy { it.distance }.distinctBy { it.range }

        // Drop candidates fully contained in a larger one (e.g. the bare "4433"
        // inside the grouped "4433-2211") so only the fullest match survives.
        val ranges = sorted.map { it.range }
        val nonOverlapping = sorted.filter { c ->
            ranges.none { o -> o != c.range && o.first <= c.range.first && o.last >= c.range.last }
        }

        return nonOverlapping.filter { c ->
            val digits = body.substring(c.range)
            // Exclude years (19xx/20xx) unless keyword nearby
            if (digits.length == 4 && YEAR.matches(digits)) {
                val nearbyKeyword = NEARBY_YEAR_KEYWORD.containsMatchIn(
                    body.substring(maxOf(0, c.range.first - 20), c.range.first)
                )
                if (!nearbyKeyword) return@filter false
            }
            // Exclude money patterns
            val beforeRange = maxOf(0, c.range.first - 6)
            if (MONEY_PREFIX.containsMatchIn(body.substring(beforeRange, c.range.first))) return@filter false
            true
        }.map { it.range }
    }
}
