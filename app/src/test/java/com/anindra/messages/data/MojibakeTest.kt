package com.anindra.messages.data

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MojibakeTest {

    /** The body from #652: Wordle's share grid, whose squares arrive as the
     *  Latin-1 reading of their UTF-8 bytes. */
    private val grid = "Wordle 2,002 4/6*\n\n⬛⬛🟨⬛⬛\n🟩🟩⬛⬛🟨"

    /** The body from #304: a bank receipt that arrives as `Ù…Ø±Ù†`. */
    private val receipt = "مبلغ ۱۲۰,۰۰۰ ریال از حساب شما کسر شد"

    private fun mangled(clean: String): String =
        String(clean.toByteArray(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1)

    private fun mangledWindows1252(clean: String): String =
        String(clean.toByteArray(StandardCharsets.UTF_8), Charset.forName("windows-1252"))

    @Test
    fun readsAGridOfSquaresAgain() {
        assertEquals(grid, Mojibake.repair(mangled(grid)))
    }

    /** A grid carries no letter to test, so the proof is the C1 controls the
     *  misread leaves behind. It has to fire on those alone. */
    @Test
    fun aGridLeftALoneByTheLetterTestIsStillRepaired() {
        val broken = mangled(grid)
        assertTrue(broken.any { it.code in 0x80..0x9F })
        assertEquals(grid, Mojibake.repair(broken))
    }

    @Test
    fun readsALetterBodyAgain() {
        assertEquals(receipt, Mojibake.repair(mangled(receipt)))
    }

    @Test
    fun repairIsIdempotent() {
        assertEquals(grid, Mojibake.repair(Mojibake.repair(mangled(grid))))
        assertEquals(receipt, Mojibake.repair(Mojibake.repair(mangled(receipt))))
    }

    @Test
    fun leavesCleanTextAlone() {
        assertEquals(grid, Mojibake.repair(grid))
        assertEquals(receipt, Mojibake.repair(receipt))
        assertEquals("Hello world", Mojibake.repair("Hello world"))
        assertEquals("", Mojibake.repair(""))
    }

    /** `E9` alone is not valid UTF-8, so repairing Western text would corrupt a
     *  message rather than rescue one. */
    @Test
    fun leavesWesternTextAlone() {
        assertEquals("Café naïve", Mojibake.repair("Café naïve"))
        assertEquals("Grüße", Mojibake.repair("Grüße"))
    }

    /** No C1 control, no non-Latin letter: the mapping is a guess, and a wrong
     *  guess rewrites a message the sender typed. */
    @Test
    fun leavesWesternTextThatHappensToEncodeCleanlyAlone() {
        assertEquals("Ã©", Mojibake.repair("Ã©"))
        assertEquals("100% — 50", Mojibake.repair("100% — 50"))
    }

    /** A C1 control followed by bytes that are not UTF-8 is not this fault;
     *  the body is kept rather than replaced with U+FFFD. */
    @Test
    fun leavesABodyWhoseBytesAreNotUtf8Alone() {
        val broken = "\u009B\u00FF ti\u009F"
        assertEquals(broken, Mojibake.repair(broken))
    }

    /** #670: a Polish MMS caption arrives as its UTF-8 bytes read through
     *  Windows-1252 — `ł` becomes `Å‚`, `ą` becomes `Ä…`, `ć` `Ä‡`. */
    @Test
    fun readsWindows1252MojibakeAgain() {
        val clean = "Byłeś w Żorach, żądam więcej — ćma śpiewa ósemkę"
        val broken = mangledWindows1252(clean)
        assertTrue(broken.any { it.code > 0xFF })
        assertEquals(clean, Mojibake.repair(broken))
        assertEquals(clean, Mojibake.repair(Mojibake.repair(broken)))
        assertEquals(clean, Mojibake.repair(clean))
    }

    @Test
    fun leavesCleanWindows1252PunctuationAlone() {
        assertEquals("Café — 5 €", Mojibake.repair("Café — 5 €"))
        assertEquals("„Żółć” — 5 €", Mojibake.repair("„Żółć” — 5 €"))
    }

    private fun mangledKorean(clean: String): String =
        String(clean.toByteArray(Charset.forName("EUC-KR")), StandardCharsets.ISO_8859_1)

    /** #666: a Korean LMS body arrives as its EUC-KR bytes read one byte per
     *  char. Strict UTF-8 rejects those bytes, so the Korean table is tried. */
    @Test
    fun readsKoreanAgain() {
        val clean = "안녕하세요, 문자를 받았습니다"
        assertEquals(clean, Mojibake.repair(mangledKorean(clean)))
        assertEquals(clean, Mojibake.repair(Mojibake.repair(mangledKorean(clean))))
        assertEquals(clean, Mojibake.repair(clean))
    }

    /** One syllable is not proof: a Western accented letter followed by an
     *  ASCII byte decodes as a single plausible syllable in EUC-KR. */
    @Test
    fun leavesASingleSyllableReadingAlone() {
        val mangled = mangledKorean("밥")
        assertEquals(mangled, Mojibake.repair(mangled))
        assertEquals("Zürichsee", Mojibake.repair("Zürichsee"))
    }

    private fun mangledIn(clean: String, charset: String): String =
        String(clean.toByteArray(Charset.forName(charset)), StandardCharsets.ISO_8859_1)

    /** Runs [block] under [locale], restoring the previous default after. */
    private fun underLocale(locale: java.util.Locale, block: () -> Unit) {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(locale)
        try {
            block()
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    /** Japanese carriers send Shift_JIS: under a Japanese locale the repair
     *  tries that table before EUC-KR can claim the bytes. */
    @Test
    fun readsJapaneseAgain() {
        underLocale(java.util.Locale.JAPANESE) {
            val clean = "こんにちは、元気ですか"
            assertEquals(clean, Mojibake.repair(mangledIn(clean, "Shift_JIS")))
        }
    }

    @Test
    fun readsSimplifiedChineseAgain() {
        underLocale(java.util.Locale.SIMPLIFIED_CHINESE) {
            val clean = "你好，这是中文短信"
            assertEquals(clean, Mojibake.repair(mangledIn(clean, "GB2312")))
        }
    }

    @Test
    fun readsTraditionalChineseAgain() {
        underLocale(java.util.Locale.TRADITIONAL_CHINESE) {
            val clean = "您好，這是繁體中文"
            assertEquals(clean, Mojibake.repair(mangledIn(clean, "Big5")))
        }
    }

    /** The same Japanese bytes outside a Japanese locale are not claimed by
     *  the Korean reading: the tables stay apart by device language. */
    @Test
    fun leavesJapaneseBytesAloneOutsideJapanese() {
        val clean = "こんにちは、元気ですか"
        val mangled = mangledIn(clean, "Shift_JIS")
        assertEquals(mangled, Mojibake.repair(mangled))
    }

    @Test
    fun leavesABodyAboveLatin1Alone() {
        val mixed = mangled(grid) + "🟩"
        assertEquals(mixed, Mojibake.repair(mixed))
    }
}
