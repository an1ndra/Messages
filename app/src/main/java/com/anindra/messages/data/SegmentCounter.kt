package com.anindra.messages.data

/** Wire encoding of one SMS text. */
enum class SmsEncoding { GSM7, UCS2 }

/**
 * What sending [text] costs: which encoding it is forced into, how many
 * septets or UCS-2 code units it occupies, and how many physical segments
 * that makes once the concatenation header is paid for.
 */
data class SegmentInfo(
    val encoding: SmsEncoding,
    val units: Int,
    val segments: Int,
    val perSegmentLimit: Int,
    val remainingInSegment: Int
)

/**
 * Segment counting for the composer, computed locally with the same rules
 * `android.telephony.SmsMessage.calculateLength` applies: GSM 03.38
 * septets (160 single / 153 per concatenated segment, extension characters
 * costing two) and UTF-16 code units when any character falls outside the
 * GSM alphabet (70 single / 67 concatenated).
 *
 * Pure and unit-testable: delegating to SmsMessage would need a device, and
 * the composer has to show the count as the user types.
 */
object SegmentCounter {

    const val GSM7_SINGLE = 160
    const val GSM7_CONCAT = 153
    const val UCS2_SINGLE = 70
    const val UCS2_CONCAT = 67

    /** GSM 03.38 basic alphabet, septets 0x00-0x7F minus the escape. */
    private val GSM_BASIC: Set<Char> = buildSet {
        fun addAll(text: String) = text.forEach { add(it) }
        addAll("@£$¥èéùìòÇ\nØø\rÅå")
        addAll("Δ_ΦΓΛΩΠΨΣΘΞÆæßÉ")
        add(' ')
        addAll("!\"#¤%&'()*+,-./")
        for (c in '0'..'9') add(c)
        addAll(":;<=>?")
        add('¡')
        for (c in 'A'..'Z') add(c)
        addAll("ÄÖÑÜ§")
        add('¿')
        for (c in 'a'..'z') add(c)
        addAll("äöñüà")
    }

    /** GSM 03.38 extension alphabet: each costs an escape septet plus itself. */
    private val GSM_EXTENSION: Set<Char> = setOf('^', '{', '}', '\\', '[', '~', ']', '|', '€')

    fun isGsm7Char(ch: Char): Boolean = ch in GSM_BASIC || ch in GSM_EXTENSION

    /** True when every character fits the GSM alphabet, so no UCS-2 switch. */
    fun isGsm7(text: String): Boolean = text.all(::isGsm7Char)

    fun encodingFor(text: String): SmsEncoding =
        if (isGsm7(text)) SmsEncoding.GSM7 else SmsEncoding.UCS2

    /** Septet count for [text], or null when it needs UCS-2. */
    fun gsmSeptets(text: String): Int? {
        var units = 0
        for (ch in text) {
            units += when (ch) {
                in GSM_BASIC -> 1
                in GSM_EXTENSION -> 2
                else -> return null
            }
        }
        return units
    }

    fun analyze(text: String): SegmentInfo {
        val septets = gsmSeptets(text)
        return if (septets != null) {
            segmentInfo(SmsEncoding.GSM7, septets, GSM7_SINGLE, GSM7_CONCAT)
        } else {
            // Kotlin String.length counts UTF-16 code units, which is what
            // UCS-2 segmentation counts (a surrogate pair counts twice).
            segmentInfo(SmsEncoding.UCS2, text.length, UCS2_SINGLE, UCS2_CONCAT)
        }
    }

    private fun segmentInfo(
        encoding: SmsEncoding,
        units: Int,
        single: Int,
        concat: Int
    ): SegmentInfo {
        if (units == 0) return SegmentInfo(encoding, 0, 0, single, single)
        if (units <= single) {
            return SegmentInfo(encoding, units, 1, single, single - units)
        }
        val segments = (units + concat - 1) / concat
        val intoLast = units % concat
        val remaining = if (intoLast == 0) concat else concat - intoLast
        return SegmentInfo(encoding, units, segments, concat, remaining)
    }
}
