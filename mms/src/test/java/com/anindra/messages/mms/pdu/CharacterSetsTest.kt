package com.anindra.messages.mms.pdu

import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The WAP charset table must agree with the encodings carriers actually use.
 * Any entry that silently resolves to UTF-8 corrupts text when it is decoded.
 */
class CharacterSetsTest {

    private fun roundTrip(code: Int, text: String, charset: String) {
        val bytes = text.toByteArray(Charset.forName(charset))
        assertEquals("MIBenum $code", text, String(bytes, CharacterSets.charsetFor(code)))
    }

    @Test
    fun resolvesTheWapTextCharsets() {
        roundTrip(18, "こんにちは", "EUC-JP")
        roundTrip(37, "안녕하세요", "ISO-2022-KR")
        roundTrip(38, "안녕하세요", "EUC-KR")
        roundTrip(39, "こんにちは", "ISO-2022-JP")
        roundTrip(40, "こんにちは", "ISO-2022-JP-2")
        roundTrip(113, "你好世界", "GBK")
        roundTrip(114, "你好世界", "GB18030")
        roundTrip(2025, "你好世界", "GB2312")
        roundTrip(2101, "您好世界", "Big5-HKSCS")
    }

    @Test
    fun resolvesTheUnicodeCharsets() {
        roundTrip(1000, "안녕하세요", "UTF-16BE")
        roundTrip(1013, "안녕하세요", "UTF-16BE")
        roundTrip(1014, "안녕하세요", "UTF-16LE")
        roundTrip(1015, "안녕하세요", "UTF-16")
    }

    @Test
    fun unknownCharsetStillFallsBackToUtf8() {
        val bytes = "héllo".toByteArray(Charset.forName("UTF-8"))
        assertEquals("héllo", String(bytes, CharacterSets.charsetFor(0x7FFF)))
        assertEquals("héllo", String(bytes, CharacterSets.charsetFor(CharacterSets.ANY_CHARSET)))
    }
}
