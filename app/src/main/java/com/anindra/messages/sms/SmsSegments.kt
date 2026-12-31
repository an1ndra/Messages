package com.anindra.messages.sms

/**
 * How one draft splits into SMS segments (#646).
 *
 * The split is decided by the encoding, not by the carrier: a text that fits
 * the GSM 7-bit alphabet (3GPP TS 23.038) carries 160 septets in its only
 * segment and 153 in each further one, because a concatenated message spends
 * six bytes on its reassembly header. Anything outside that alphabet — an
 * emoji, a Persian letter — goes out as UCS-2 at 70 units, then 67. That is
 * the same arithmetic [android.telephony.SmsManager.divideMessage] applies
 * when the message is sent, on every network that speaks SMS: the encoding
 * the draft needs is the encoding the phone will use.
 *
 * Showing the count is deliberately narrower than counting correctly. It was
 * asked for in #646 by a pay-per-message user on Vodafone UK (PLMN 23415 in
 * GB, Lebara UK on Vodafone's network) and in #685/#769 by a Yemen Mobile
 * user (PLMN 42111 in YE). The same brand sells messaging differently in
 * other countries, so the count is shown only for these provider-and-country
 * pairs ([countEnabledFor]).
 */
object SmsSegments {

    const val GSM_SINGLE = 160
    const val GSM_CONCAT = 153
    const val UCS2_SINGLE = 70
    const val UCS2_CONCAT = 67

    /** At or below this many units left in the current segment the composer
     *  starts showing the count; past one segment it never hides again. */
    const val SHOW_REMAINING = 10

    /** Provider-and-country pairs the count is for (#646, #769). Both halves
     *  must match: the same PLMN in another country is a different product,
     *  and another provider in that country is not the requested service. */
    private val COUNT_PROVIDERS = setOf(
        "23415" to "gb",
        "42111" to "ye"
    )

    fun countEnabledFor(mccMnc: String?, countryIso: String?): Boolean {
        val iso = countryIso?.lowercase(java.util.Locale.ROOT) ?: return false
        return mccMnc != null && (mccMnc to iso) in COUNT_PROVIDERS
    }

    data class Count(
        val segments: Int,
        val remaining: Int,
        val units: Int,
        val gsm7Bit: Boolean
    )

    /** Concatenated-segment capacities. The first segment stays standard
     *  (160 GSM / 70 UCS-2); carriers that spend more than the usual six-byte
     *  reassembly header get fewer characters in every continuation. */
    data class Limits(
        val gsmConcat: Int = GSM_CONCAT,
        val ucs2Concat: Int = UCS2_CONCAT
    )

    private val PROVIDER_LIMITS = mapOf(
        // #685: Yemen Mobile (42111/ye) bills 146 GSM / 64 UCS-2 per
        // continuation instead of 153 / 67.
        ("42111" to "ye") to Limits(gsmConcat = 146, ucs2Concat = 64)
    )

    fun limitsFor(mccMnc: String?, countryIso: String?): Limits {
        val iso = countryIso?.lowercase(java.util.Locale.ROOT) ?: return Limits()
        return mccMnc?.let { PROVIDER_LIMITS[it to iso] } ?: Limits()
    }

    fun count(
        text: String,
        mccMnc: String? = null,
        countryIso: String? = null
    ): Count {
        val limits = limitsFor(mccMnc, countryIso)
        var septets = 0
        var gsm = true
        for (c in text) {
            when {
                c in GSM_BASIC -> septets++
                c in GSM_EXTENSION -> septets += 2
                else -> {
                    gsm = false
                    break
                }
            }
        }
        return if (gsm) {
            val segments = segmentsFor(septets, GSM_SINGLE, limits.gsmConcat)
            Count(
                segments,
                capacity(segments, GSM_SINGLE, limits.gsmConcat) - septets,
                septets,
                true
            )
        } else {
            val units = text.length
            val segments = segmentsFor(units, UCS2_SINGLE, limits.ucs2Concat)
            Count(
                segments,
                capacity(segments, UCS2_SINGLE, limits.ucs2Concat) - units,
                units,
                false
            )
        }
    }

    fun shouldShow(count: Count): Boolean =
        count.segments > 1 || count.remaining <= SHOW_REMAINING

    private fun segmentsFor(units: Int, single: Int, concat: Int): Int =
        if (units <= single) 1 else 1 + (units - single + concat - 1) / concat

    private fun capacity(segments: Int, single: Int, concat: Int): Int =
        single + (segments - 1) * concat

    private val GSM_BASIC: Set<Char> = (
        "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡" +
            ('A'..'Z').toList().joinToString("") +
            "ÄÖÑÜ§¿" +
            ('a'..'z').toList().joinToString("") +
            "äöñüà"
        ).toSet()

    private val GSM_EXTENSION: Set<Char> =
        setOf('\u000C', '^', '{', '}', '\\', '[', '~', ']', '|', '€')
}
