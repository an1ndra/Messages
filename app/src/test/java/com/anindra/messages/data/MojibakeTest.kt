package com.anindra.messages.data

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

    @Test
    fun leavesABodyAboveLatin1Alone() {
        val mixed = mangled(grid) + "🟩"
        assertEquals(mixed, Mojibake.repair(mixed))
    }
}
