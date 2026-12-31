package com.anindra.messages.ui

/**
 * Phone-number ranges in a message body (#702), the counterpart to
 * [OtpDetector] for numbers you can call rather than copy.
 *
 * Detection is shape-first, validation second: a candidate must look like
 * a phone number (optional +, separators between digit groups, 7-15
 * digits, the E.164 ceiling) and then pass the caller's region-aware
 * validator, so dates, amounts and card numbers never reach the call
 * action. Anything not validated as a phone number is not returned here;
 * OTP codes stay OTP territory.
 */
object PhoneNumberDetector {

    private val CANDIDATE = Regex("""\+?\(?\d[\d .()/-]{5,}\d(?:\s*(?:ext\.?|x)\s*\d{1,5})?""", RegexOption.IGNORE_CASE)
    private val CARD = Regex("""\d{4}[\s-]\d{4}[\s-]\d{4}[\s-]\d{4}""")
    private val EXT_TAIL = Regex("""\s*(?:ext\.?|x)\s*\d{1,5}$""", RegexOption.IGNORE_CASE)
    private val SEPARATORS = Regex("""[\s.\-]+""")

    fun digitsOf(candidate: String): String =
        (if (candidate.trimStart().startsWith("+")) "+" else "") +
            candidate.filter { it.isDigit() }.let { digits ->
                val ext = EXT_TAIL.find(candidate)?.value?.filter { it.isDigit() }
                if (ext.isNullOrEmpty()) digits else digits.dropLast(ext.length)
            }

    fun findRanges(body: String, isValidPhone: (String) -> Boolean): List<IntRange> {
        val out = mutableListOf<IntRange>()
        for (m in CANDIDATE.findAll(body)) {
            val raw = m.value
            val trimmed = raw.trim()
            val start = m.range.first + (raw.length - raw.trimStart().length)
            val range = start..(start + trimmed.length - 1)
            if (out.any { range.first <= it.last && it.first <= range.last }) continue
            // Glued to a letter or digit on either side this is one token of
            // something else (a tracking string, an account id), not a number
            // that happens to contain a phone-shaped run.
            if (body.getOrNull(range.first - 1)?.isLetterOrDigit() == true) continue
            if (body.getOrNull(range.last + 1)?.isLetterOrDigit() == true) continue
            if (!looksLikePhone(trimmed, body, range)) continue
            if (!isValidPhone(digitsOf(trimmed))) continue
            out += range
        }
        return out
    }

    private fun looksLikePhone(candidate: String, body: String, range: IntRange): Boolean {
        if (candidate.contains('/') || candidate.contains(':')) return false
        val extValue = EXT_TAIL.find(candidate)?.value
        val extDigits = extValue?.filter { it.isDigit() }
        val withoutExt = if (extValue == null) candidate else candidate.removeSuffix(extValue)
        if (CARD.matches(withoutExt)) return false
        val digitCount = candidate.count { it.isDigit() }.let { all ->
            if (extDigits.isNullOrEmpty()) all else all - extDigits.length
        }
        if (digitCount !in 7..15) return false
        val hasPlus = candidate.startsWith("+")
        val hasParen = candidate.contains('(')
        val groups = withoutExt
            .trim().removePrefix("+").split(SEPARATORS).filter { it.isNotEmpty() }
        val grouped = groups.size >= 2 && groups.all { it.length in 2..5 || it.length == 1 }
        if (!hasPlus && !hasParen && !grouped && digitCount < 10) return false
        if (candidate.contains('.')) {
            val last = candidate.substringAfterLast('.')
            if (last.filter { it.isDigit() }.length == 2 && candidate.count { it == '.' } >= 1 &&
                beforeHasCurrency(body, range.first)
            ) return false
        }
        return true
    }

    private val CURRENCY = Regex("""₹|€|£|\$|Rs\.?|INR|\bUSD\b|\bEUR\b""", RegexOption.IGNORE_CASE)

    private fun beforeHasCurrency(body: String, start: Int): Boolean =
        CURRENCY.containsMatchIn(body.substring(maxOf(0, start - 8), start))
}
