package com.anindra.messages.mms.pdu

/**
 * The IANA MIBenum values MMS uses for `Encoded-string-value`, and the MIME
 * charset names they map to. The table is sparse: only the encodings MMS
 * actually specifies are listed, and anything else falls back to UTF-8 on
 * decode rather than failing the whole PDU.
 */
object CharacterSets {
    const val ANY_CHARSET = 0x00
    const val US_ASCII = 0x03
    const val ISO_8859_1 = 0x04
    const val ISO_8859_2 = 0x05
    const val ISO_8859_3 = 0x06
    const val ISO_8859_4 = 0x07
    const val ISO_8859_5 = 0x08
    const val ISO_8859_6 = 0x09
    const val ISO_8859_7 = 0x0A
    const val ISO_8859_8 = 0x0B
    const val ISO_8859_9 = 0x0C
    const val SHIFT_JIS = 0x11
    const val EUC_JP = 0x12
    const val ISO_2022_KR = 0x25
    const val EUC_KR = 0x26
    const val ISO_2022_JP = 0x27
    const val ISO_2022_JP_2 = 0x28
    const val UTF_8 = 0x6A
    const val GBK = 0x71
    const val GB18030 = 0x72
    const val GB2312 = 0x7E9
    const val BIG5 = 0x07EA
    const val BIG5_HKSCS = 0x835
    const val UCS2 = 0x03E8
    const val UTF_16BE = 0x03F5
    const val UTF_16LE = 0x03F6
    const val UTF_16 = 0x03F7

    const val DEFAULT_CHARSET = UTF_8

    const val NAME_ANY = "*"
    const val NAME_US_ASCII = "us-ascii"
    const val NAME_ISO_8859_1 = "iso-8859-1"
    const val NAME_ISO_8859_2 = "iso-8859-2"
    const val NAME_ISO_8859_3 = "iso-8859-3"
    const val NAME_ISO_8859_4 = "iso-8859-4"
    const val NAME_ISO_8859_5 = "iso-8859-5"
    const val NAME_ISO_8859_6 = "iso-8859-6"
    const val NAME_ISO_8859_7 = "iso-8859-7"
    const val NAME_ISO_8859_8 = "iso-8859-8"
    const val NAME_ISO_8859_9 = "iso-8859-9"
    const val NAME_SHIFT_JIS = "shift_JIS"
    const val NAME_EUC_JP = "euc-jp"
    const val NAME_ISO_2022_KR = "iso-2022-kr"
    const val NAME_EUC_KR = "euc-kr"
    const val NAME_ISO_2022_JP = "iso-2022-jp"
    const val NAME_ISO_2022_JP_2 = "iso-2022-jp-2"
    const val NAME_UTF_8 = "utf-8"
    const val NAME_GBK = "gbk"
    const val NAME_GB18030 = "gb18030"
    const val NAME_GB2312 = "gb2312"
    const val NAME_BIG5 = "big5"
    const val NAME_BIG5_HKSCS = "big5-hkscs"
    const val NAME_UCS2 = "utf-16be"
    const val NAME_UTF_16BE = "utf-16be"
    const val NAME_UTF_16LE = "utf-16le"
    const val NAME_UTF_16 = "utf-16"

    const val DEFAULT_CHARSET_NAME = NAME_UTF_8

    private val MIBENUM_TO_NAME = mapOf(
        ANY_CHARSET to NAME_ANY,
        US_ASCII to NAME_US_ASCII,
        ISO_8859_1 to NAME_ISO_8859_1,
        ISO_8859_2 to NAME_ISO_8859_2,
        ISO_8859_3 to NAME_ISO_8859_3,
        ISO_8859_4 to NAME_ISO_8859_4,
        ISO_8859_5 to NAME_ISO_8859_5,
        ISO_8859_6 to NAME_ISO_8859_6,
        ISO_8859_7 to NAME_ISO_8859_7,
        ISO_8859_8 to NAME_ISO_8859_8,
        ISO_8859_9 to NAME_ISO_8859_9,
        SHIFT_JIS to NAME_SHIFT_JIS,
        EUC_JP to NAME_EUC_JP,
        ISO_2022_KR to NAME_ISO_2022_KR,
        EUC_KR to NAME_EUC_KR,
        ISO_2022_JP to NAME_ISO_2022_JP,
        ISO_2022_JP_2 to NAME_ISO_2022_JP_2,
        UTF_8 to NAME_UTF_8,
        GBK to NAME_GBK,
        GB18030 to NAME_GB18030,
        GB2312 to NAME_GB2312,
        BIG5 to NAME_BIG5,
        BIG5_HKSCS to NAME_BIG5_HKSCS,
        UCS2 to NAME_UCS2,
        UTF_16BE to NAME_UTF_16BE,
        UTF_16LE to NAME_UTF_16LE,
        UTF_16 to NAME_UTF_16,
    )

    private val NAME_TO_MIBENUM = MIBENUM_TO_NAME.entries.associate { (k, v) -> v to k }

    fun mimeName(mibEnum: Int): String =
        MIBENUM_TO_NAME[mibEnum] ?: DEFAULT_CHARSET_NAME

    fun mibEnum(mimeName: String): Int =
        NAME_TO_MIBENUM[mimeName.trim().lowercase()] ?: DEFAULT_CHARSET

    /**
     * Resolves a known MIBenum to its Charset, or null for a value this table
     * does not carry. `ANY_CHARSET` means the sender did not declare one, so it
     * resolves to UTF-8.
     */
    fun charsetOrNull(mibEnum: Int): java.nio.charset.Charset? {
        if (mibEnum == ANY_CHARSET) return java.nio.charset.StandardCharsets.UTF_8
        val name = MIBENUM_TO_NAME[mibEnum] ?: return null
        return runCatching { java.nio.charset.Charset.forName(name) }.getOrNull()
    }

    /**
     * Resolves the Charset for a MIBenum, falling back to UTF-8 for a value this
     * table does not carry. A carrier declaring a charset we lack must not stop
     * the message from being read.
     */
    fun charsetFor(mibEnum: Int): java.nio.charset.Charset =
        charsetOrNull(mibEnum) ?: java.nio.charset.StandardCharsets.UTF_8
}
