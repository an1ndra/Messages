package com.anindra.messages.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The telephony provider names the MMS subject column `sub`. Reading or
 * projecting `subject` leaves subject-only MMS blank, so the import drops them.
 */
class MmsSubjectColumnTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private val reader: String by lazy {
        File(main, "java/com/anindra/messages/data/MmsProviderReader.kt").readText()
    }

    @Test
    fun theSubjectIsReadFromThePlatformSubColumn() {
        assertTrue(
            "the MMS cursor must read the subject from the platform `sub` column",
            reader.contains("getColumnIndex(\"sub\")")
        )
        assertTrue(
            "the MMS projection must request the platform `sub` column first",
            reader.contains("query(base + \"sub\")")
        )
    }

    @Test
    fun thePlainProjectionRemainsTheLastFallback() {
        val start = reader.indexOf("private fun messageCursor(")
        assertTrue("messageCursor not found", start > 0)
        val body = reader.substring(start, reader.indexOf("\n    private fun ", start + 1))
        assertTrue(
            "a provider without the subject column still gets the plain projection",
            body.contains("?: query(base)")
        )
        assertFalse(
            "the projection must not ask only for the non-platform `subject` name",
            body.contains("arrayOf(\"_id\", \"thread_id\", \"date\", \"msg_box\", \"m_type\", \"read\", \"sub_id\", \"subject\")")
        )
    }
}
