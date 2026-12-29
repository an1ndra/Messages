package com.anindra.messages.data

import java.io.StringReader
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #780: QUIK's backup walks every Message, including MMS rows whose text lives
 * in parts it does not export, leaving an empty body. Importing those produced
 * a chat full of blank bubbles; they must be skipped.
 */
class QuikEmptyBodyTest {

    @Test
    fun emptyAndWhitespaceBodiesAreSkippedButTextMessagesSurvive() {
        val json = """
            {
              "messageCount": 4,
              "messages": [
                {"type": 1, "address": "+33612345678", "date": 1790279506000, "body": "Bonjour"},
                {"type": 1, "address": "+33612345678", "date": 1790279507000, "body": ""},
                {"type": 2, "address": "+33612345678", "date": 1790279508000, "body": "   \n"},
                {"type": 1, "address": "+33612345678", "date": 1790279509000, "body": "Merci 😀"}
              ]
            }
        """.trimIndent()
        val out = mutableListOf<String>()
        val count = QuikBackup.streamRecords(StringReader(json)) { out += it }
        assertEquals(2, count)
        assertEquals(listOf("Bonjour", "Merci 😀"), out.map { JSONObject(it).getString("body") })
    }
}
