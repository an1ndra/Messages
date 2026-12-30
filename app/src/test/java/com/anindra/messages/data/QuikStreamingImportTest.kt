package com.anindra.messages.data

import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #780: a real QUIK backup can be a single very large pretty-printed JSON
 * object. Reading it whole into a String/JSONObject failed on large files, and
 * picking it through the sms-ie entry turned every pretty-printed line into an
 * "unreadable record". Streaming the messages array fixes both.
 */
class QuikStreamingImportTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    @Test
    fun streamRecordsReadsPrettyPrintedQuikBackupWithSpecialBodies() {
        val json = """
            {
              "messageCount": 3,
              "messages": [
                {
                  "type": 1,
                  "address": "+33612345678",
                  "date": 1790279506000,
                  "dateSent": 0,
                  "read": false,
                  "status": 0,
                  "body": "Bonjour \"Piyush\" {braces} [brackets] \\ slash",
                  "protocol": 0,
                  "serviceCenter": null,
                  "locked": false,
                  "subId": -1
                },
                {
                  "type": 2,
                  "address": "+33612345678",
                  "date": 1790279507000,
                  "dateSent": 1790279506500,
                  "read": true,
                  "status": 0,
                  "body": "line one\nline two 😀",
                  "protocol": 0,
                  "serviceCenter": null,
                  "locked": true,
                  "subId": 1
                },
                {
                  "type": 1,
                  "address": "",
                  "date": 0,
                  "body": "unusable record skipped"
                }
              ]
            }
        """.trimIndent()
        val out = mutableListOf<String>()
        val count = QuikBackup.streamRecords(StringReader(json)) { out += it }
        assertEquals(2, count)
        assertEquals(2, out.size)
        val first = JSONObject(out[0])
        assertEquals("+33612345678", first.getString("address"))
        assertEquals("Bonjour \"Piyush\" {braces} [brackets] \\ slash", first.getString("body"))
        assertEquals(1, first.getInt("type"))
        assertEquals(0, first.getInt("read"))
        val second = JSONObject(out[1])
        assertEquals("line one\nline two 😀", second.getString("body"))
        assertEquals(2, second.getInt("type"))
        assertEquals(1, second.getInt("read"))
        assertEquals(1, second.getInt("locked"))
        assertEquals(1790279506500L, second.getLong("date_sent"))
    }

    @Test
    fun streamRecordsHandlesLargeBackupsAndLeadingBom() {
        val messages = (1..5000).joinToString(",\n") { i ->
            """{"type":${if (i % 2 == 0) 2 else 1},"address":"+1555${i.toString().padStart(7, '0')}","date":${1600000000000L + i},"read":true,"body":"message $i"}"""
        }
        val json = "\uFEFF{\n\"messageCount\":5000,\n\"messages\":[$messages]\n}"
        var count = 0
        val first = mutableListOf<String>()
        QuikBackup.streamRecords(StringReader(json)) { line ->
            if (first.size < 2) first += line
            count++
        }
        assertEquals(5000, count)
        assertEquals(2, first.size)

        val staged = SmsIeReader.stageQuik(
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)),
            Files.createTempDirectory("quik-stream-test").toFile()
        )
        assertNotNull(staged)
        staged!!.use {
            assertEquals(5000, it.messageFile.readLines().size)
        }
    }

    @Test
    fun invalidQuikBackupIsRejectedWithoutCrashing() {
        val dir = Files.createTempDirectory("quik-stream-bad").toFile()
        assertNull(SmsIeReader.stageQuik(ByteArrayInputStream("not json".toByteArray()), dir))
        assertNull(SmsIeReader.stageQuik(ByteArrayInputStream("[1,2,3]".toByteArray()), dir))
        val empty = SmsIeReader.stageQuik(
            ByteArrayInputStream("""{"messageCount":0,"messages":[]}""".toByteArray()),
            dir
        )
        assertNotNull(empty)
        empty!!.use { assertEquals(0L, it.messageFile.length()) }
    }

    @Test
    fun smsIeEntryRoutesAQuikBackupToTheQuikImporter() {
        val repo = source("data/Repository.kt")
        assertTrue(
            "the sms-ie entry must detect a QUIK backup before staging it",
            repo.contains("if (looksLikeQuikBackup(context, uri))") &&
                repo.contains("return importQuikFrom(context, uri, mode, onProgress)")
        )
        assertTrue(
            "QUIK import must stage through the streaming reader, not getText + JSONObject",
            repo.contains("SmsIeReader.stageQuik(stream, context.cacheDir)") &&
                !repo.contains("stream.bufferedReader().readText()")
        )
        assertTrue(
            "the messaging array must be streamed one object at a time",
            source("data/QuikBackup.kt").contains("fun streamRecords(reader: Reader, write: (String) -> Unit): Int")
        )
    }

    @Test
    fun replaceImportChecksForAReadableRecordBeforeClearingTheDatabase() {
        val repo = source("data/Repository.kt")
        val importStaged = repo.substringAfter("fun importStaged(")
        val guard = importStaged.indexOf("SmsIeReader.anyRecord(staged)")
        val clear = importStaged.indexOf("clearAllMessages()")
        assertTrue("Replace must verify a readable record before clearing", guard in 0 until clear)
        assertTrue(
            "An unreadable file must return an empty report instead of wiping",
            importStaged.substring(guard, clear).contains("if (!hasReadable)")
        )
    }
}
