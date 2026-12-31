package com.anindra.messages

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anindra.messages.data.BackupPayload
import com.anindra.messages.data.Db
import com.anindra.messages.data.ImportMode
import com.anindra.messages.data.Repository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 32,000 messages + 1,200 MMS: backup capture and both restore modes keep every row. */
@RunWith(AndroidJUnit4::class)
class BackupScaleTest {
    private val base: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun ctxFor(dir: File): Context = object : ContextWrapper(base) {
        override fun getDatabasePath(name: String): File {
            val databases = File(dir, "databases").apply { mkdirs() }
            return File(databases, name)
        }
    }

    private fun seed(context: Context, mediaFiles: List<File>) {
        val now = System.currentTimeMillis()
        val db = Db(context)
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            for (c in 0 until 100) {
                w.execSQL(
                    "INSERT INTO conversations(id,address,name,timestamp,unread_count) VALUES(?,?,?,?,?)",
                    arrayOf<Any?>(c + 1, "+1555000${1000 + c}", "Chat $c", now, 5)
                )
            }
            var mms = 0
            val body = "x".repeat(100)
            for (i in 0 until 32000) {
                val cid = (i % 100) + 1
                val ts = now - (32000 - i) * 1000L
                if (i % 26 == 0 && mms < 1200) {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        base, "${base.packageName}.fileprovider", mediaFiles[mms]
                    ).toString()
                    w.execSQL(
                        """INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport,sys_id)
                           VALUES(?,?,?,?,?,?,?,?,?)""",
                        arrayOf<Any?>(cid, "mms$mms", ts, 0, "received", "image", uri, "mms", 0)
                    )
                    mms++
                } else {
                    w.execSQL(
                        """INSERT INTO messages(conversation_id,body,timestamp,is_me,status,media_type,media_uri,transport)
                           VALUES(?,?,?,?,?,?,?,?)""",
                        arrayOf<Any?>(cid, body, ts, i % 2, "received", "text", "", "sms")
                    )
                }
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        db.close()
    }

    @Test
    fun bigLibrarySurvivesCaptureAndBothRestoreModes() {
        val mmsDir = File(base.filesDir, "mms-import").apply { mkdirs() }
        val seedBytes = ByteArray(16 * 1024) { (it % 251).toByte() }
        val mediaFiles = (0 until 1200).map { i ->
            File(mmsDir, "scale-$i.bin").apply { writeBytes(seedBytes) }
        }

        val sourceDir = File(base.cacheDir, "scale-src-${System.nanoTime()}").apply { mkdirs() }
        val sourceCtx = ctxFor(sourceDir)
        seed(sourceCtx, mediaFiles)
        val live = sourceCtx.getDatabasePath("messages.db")
        val backup = File(sourceDir, "scale.backup.db")
        live.copyTo(backup, overwrite = true)
        val captured = BackupPayload.capture(sourceCtx, backup)
        assertEquals(1200, captured)
        // Remove the originals so the restored copies are what gets verified.
        mediaFiles.forEach { it.delete() }

        for (mode in listOf(ImportMode.MERGE, ImportMode.REPLACE)) {
            val dir = File(base.cacheDir, "scale-${mode.name}-${System.nanoTime()}").apply { mkdirs() }
            val context = ctxFor(dir)
            val repo = Repository(context)
            repo.scheduledMessagesBlocking()
            val res = repo.importDatabase(context, Uri.fromFile(backup), null, mode)
            assertTrue(
                "$mode failed: ${(res as? Repository.ImportResult.Error)?.message}",
                res is Repository.ImportResult.Success
            )
            val out = context.getDatabasePath("messages.db").path
            SQLiteDatabase.openDatabase(out, null, SQLiteDatabase.OPEN_READONLY).use { d ->
                fun one(q: String): Int = d.rawQuery(q, null).use { c -> c.moveToFirst(); c.getInt(0) }
                assertEquals("$mode conversations", 100, one("SELECT COUNT(*) FROM conversations"))
                assertEquals("$mode messages", 32000, one("SELECT COUNT(*) FROM messages"))
                assertEquals("$mode mms", 1200, one("SELECT COUNT(*) FROM messages WHERE transport='mms'"))
                d.rawQuery("SELECT media_uri FROM messages WHERE transport='mms' LIMIT 1", null).use { c ->
                    assertTrue(c.moveToFirst())
                    val bytes = base.contentResolver.openInputStream(Uri.parse(c.getString(0)))?.readBytes()
                    assertEquals("$mode attachment", 16 * 1024, bytes?.size)
                }
            }
        }
    }
}
