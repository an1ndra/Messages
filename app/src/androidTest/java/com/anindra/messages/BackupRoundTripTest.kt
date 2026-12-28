package com.anindra.messages

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anindra.messages.data.BackupPayload
import com.anindra.messages.data.Db
import com.anindra.messages.data.ImportMode
import com.anindra.messages.data.Repository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end backup -> restore round trip on a real SQLite database and real
 * attachment/avatar files. Covers both restore paths (merge and replace):
 * every field the old merge dropped, group membership, scheduled messages,
 * filing rules, attachments, avatars and settings must survive.
 */
@RunWith(AndroidJUnit4::class)
class BackupRoundTripTest {

    private val base: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun ctxFor(dir: File): Context = object : ContextWrapper(base) {
        override fun getDatabasePath(name: String): File {
            val databases = File(dir, "databases").apply { mkdirs() }
            return File(databases, name)
        }
    }

    private fun copyLiveToBackup(live: File, backup: File) {
        live.copyTo(backup, overwrite = true)
    }

    private fun seed(context: Context, ownerPath: File) {
        val files = base.filesDir
        val photo = File(File(files, "mms-import").apply { mkdirs() }, "roundtrip-photo.jpg")
        photo.writeBytes(ByteArray(3 * 1024 * 1024) { (it % 251).toByte() })
        val voice = File(File(files, "mms-import").apply { mkdirs() }, "roundtrip-voice.m4a")
        voice.writeBytes(byteArrayOf(5, 6, 7))
        val avatar = File(File(files, "group-avatars").apply { mkdirs() }, "roundtrip-group.jpg")
        avatar.writeBytes(byteArrayOf(9, 9))
        File(File(files, "owner").apply { mkdirs() }, "avatar").writeBytes(byteArrayOf(8, 8, 8))

        val photoUri = androidx.core.content.FileProvider.getUriForFile(
            base, "${base.packageName}.fileprovider", photo
        ).toString()
        val voiceUri = Uri.fromFile(voice).toString()
        val now = System.currentTimeMillis()

        val db = Db(context)
        val w = db.writableDatabase
        w.execSQL(
            """INSERT INTO conversations(id,address,name,snippet,timestamp,unread_count,last_is_me,archived,blocked,blocked_at,pinned,draft,draft_date,deleted_at,deleted_reason,group_title,group_title_custom,provider_thread_id,group_avatar,category)
               VALUES(1,'+15550001111','Group name','Hi',?,2,1,1,1,?,1,'draft txt',?,0,'manual','My Group',1,777,?,'social')""",
            arrayOf<Any?>(now, now - 100, now - 50, avatar.absolutePath)
        )
        w.execSQL("INSERT INTO conversation_recipients(conversation_id,address) VALUES(1,'+15550001111'),(1,'+15550002222')")
        w.execSQL("INSERT INTO conversation_notifications(conversation_id,notifications_enabled,sound) VALUES(1,0,'custom')")
        w.execSQL("INSERT INTO blocked_numbers(number,timestamp) VALUES('+15559990000',?)", arrayOf<Any?>(now))
        w.execSQL("INSERT INTO category_rules(kind,pattern,category) VALUES('word','invoice','bills')")
        w.execSQL(
            "INSERT INTO scheduled_messages(id,address,body,timestamp,conversation_id,sub_id) VALUES(5,'+15550001111','later',?,1,2)",
            arrayOf<Any?>(now + 86_400_000)
        )
        w.execSQL(
            """INSERT INTO messages(id,conversation_id,body,timestamp,is_me,status,media_type,media_uri,reactions,sys_id,transport,delivered_at,locked,sub_id,deleted_at,blocked_reason,starred,address)
               VALUES(10,1,'pic',?,0,'received','image',?,'',555,'mms',?,0,-1,0,'',1,'+15550002222')""",
            arrayOf<Any?>(now, photoUri, now + 10)
        )
        w.execSQL(
            """INSERT INTO messages(id,conversation_id,body,timestamp,is_me,status,media_type,media_uri,reactions,sys_id,transport,delivered_at,locked,sub_id,deleted_at,blocked_reason,starred,address)
               VALUES(11,1,'voice',?,1,'sent','audio',?,'👍',0,'mms',?,1,2,0,'',0,'')""",
            arrayOf<Any?>(now + 1000, voiceUri, now + 1010)
        )
        w.execSQL(
            """INSERT INTO messages(id,conversation_id,body,timestamp,is_me,status,media_type,media_uri,reactions,sys_id,transport,delivered_at,locked,sub_id,deleted_at,blocked_reason,starred,address)
               VALUES(12,1,'plain',?,0,'received','text','','',0,'sms',0,0,-1,0,'',0,'+15550002222')""",
            arrayOf<Any?>(now + 2000)
        )
        w.execSQL("INSERT INTO message_provider_ids(message_id,transport,sys_id) VALUES(10,'mms',555)")
        db.close()

        base.getSharedPreferences("messages_settings", Context.MODE_PRIVATE).edit()
            .putString("test_backup_restore_marker", "kept")
            .putString("backup_tree_uri", "content://excluded/tree")
            .apply()
        base.getSharedPreferences("messages_owner_avatar", Context.MODE_PRIVATE).edit()
            .putString("path", ownerPath.absolutePath).apply()
    }

    private fun assertRestored(context: Context, mode: ImportMode) {
        val path = context.getDatabasePath("messages.db").path
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT * FROM conversations WHERE address='+15550001111'", null).use { c ->
                assertTrue("conversation restored", c.moveToFirst())
                fun col(name: String) = c.getColumnIndex(name)
                assertEquals("My Group", c.getString(col("group_title")))
                assertEquals(1, c.getInt(col("group_title_custom")))
                assertEquals(777L, c.getLong(col("provider_thread_id")))
                assertEquals("social", c.getString(col("category")))
                assertEquals("draft txt", c.getString(col("draft")))
                assertEquals("manual", c.getString(col("deleted_reason")))
                assertEquals(1, c.getInt(col("pinned")))
                assertEquals(1, c.getInt(col("blocked")))
                val avatar = c.getString(col("group_avatar"))
                assertTrue("group avatar points to restored file: $avatar", avatar.contains("restored_"))
                assertEquals(2, File(avatar).readBytes().size)
            }
            db.rawQuery("SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id=1", null).use { c ->
                c.moveToFirst(); assertEquals(2, c.getInt(0))
            }
            db.rawQuery("SELECT * FROM conversation_notifications WHERE conversation_id=1", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(c.getColumnIndex("notifications_enabled")))
                assertEquals("custom", c.getString(c.getColumnIndex("sound")))
            }
            db.rawQuery("SELECT body,timestamp,conversation_id,sub_id FROM scheduled_messages", null).use { c ->
                assertTrue("scheduled message restored", c.moveToFirst())
                assertEquals("later", c.getString(0))
                assertEquals(1L, c.getLong(2))
                assertEquals(2, c.getInt(3))
            }
            db.rawQuery("SELECT kind,pattern,category FROM category_rules", null).use { c ->
                assertTrue("filing rule restored", c.moveToFirst())
                assertEquals("word", c.getString(0))
                assertEquals("invoice", c.getString(1))
                assertEquals("bills", c.getString(2))
            }
            db.rawQuery("SELECT COUNT(*) FROM blocked_numbers WHERE number='+15559990000'", null).use { c ->
                c.moveToFirst(); assertEquals(1, c.getInt(0))
            }
            db.rawQuery("SELECT body,media_uri,starred,address,delivered_at,reactions,locked,sub_id FROM messages ORDER BY timestamp", null).use { c ->
                // pic
                assertTrue(c.moveToFirst())
                assertEquals("pic", c.getString(0))
                val picUri = c.getString(1)
                assertTrue("media rewritten to restored copy: $picUri", picUri.contains("restored_"))
                val restoredPhoto = base.contentResolver.openInputStream(Uri.parse(picUri))?.readBytes()
                assertEquals("large attachment restored byte-for-byte", 3 * 1024 * 1024, restoredPhoto?.size)
                assertTrue("large attachment content matches", restoredPhoto!![0] == 0.toByte() && restoredPhoto[251] == 0.toByte())
                assertEquals(1, c.getInt(2))
                assertEquals("+15550002222", c.getString(3))
                assertTrue(c.getLong(4) > 0)
                // voice
                assertTrue(c.moveToNext())
                assertEquals("voice", c.getString(0))
                val voiceUri = c.getString(1)
                assertTrue(voiceUri.contains("restored_"))
                assertTrue(base.contentResolver.openInputStream(Uri.parse(voiceUri))?.readBytes()?.size == 3)
                assertEquals("👍", c.getString(5))
                assertEquals(1, c.getInt(6))
                assertEquals(2, c.getInt(7))
                // plain
                assertTrue(c.moveToNext())
                assertEquals("plain", c.getString(0))
                assertFalse(c.moveToNext())
            }
            db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name IN ('_backup_files','_backup_meta')", null).use { c ->
                assertFalse("payload tables must not remain in the live database", c.moveToFirst())
            }
        }

        val prefs = base.getSharedPreferences("messages_settings", Context.MODE_PRIVATE)
        assertEquals("kept", prefs.getString("test_backup_restore_marker", null))
        assertFalse("backup destination preference must not travel", prefs.contains("backup_tree_uri"))
        val ownerPath = base.getSharedPreferences("messages_owner_avatar", Context.MODE_PRIVATE)
            .getString("path", null)
        assertNotNull(ownerPath)
        assertEquals(3, File(ownerPath!!).readBytes().size)
    }

    private fun runMode(mode: ImportMode, encryptPin: String? = null) {
        val dir = File(base.cacheDir, "backup-roundtrip-${mode.name}-${System.nanoTime()}").apply { mkdirs() }
        val context = ctxFor(dir)
        val ownerPath = File(File(base.filesDir, "owner").apply { mkdirs() }, "avatar")
        seed(context, ownerPath)

        val live = context.getDatabasePath("messages.db")
        val backup = File(dir, "backup.db")
        copyLiveToBackup(live, backup)
        val captured = BackupPayload.capture(context, backup)
        assertTrue("payload captured media/avatars/settings", captured >= 2)
        var source = backup
        if (encryptPin != null) {
            val encrypted = File(dir, "backup.enc")
            backup.inputStream().use { input ->
                encrypted.outputStream().use { output ->
                    com.anindra.messages.data.BackupCrypto.encryptWithPin(input, output, encryptPin)
                }
            }
            source = encrypted
        }

        // Simulate the original app data being gone before restoring.
        for (suffix in listOf("", "-wal", "-shm")) File(live.path + suffix).delete()
        File(base.filesDir, "mms-import/roundtrip-photo.jpg").delete()
        File(base.filesDir, "mms-import/roundtrip-voice.m4a").delete()
        File(base.filesDir, "group-avatars/roundtrip-group.jpg").delete()
        ownerPath.delete()
        base.getSharedPreferences("messages_settings", Context.MODE_PRIVATE).edit()
            .remove("test_backup_restore_marker").remove("backup_tree_uri").apply()
        base.getSharedPreferences("messages_owner_avatar", Context.MODE_PRIVATE).edit()
            .remove("path").apply()

        val repo = Repository(context)
        // The app always has a live database file open; make sure the test's
        // fresh empty one exists before the replace path copies it aside.
        repo.scheduledMessagesBlocking()
        val result = repo.importDatabase(context, Uri.fromFile(source), encryptPin, mode)
        assertTrue(
            "import ${mode.name} failed: ${(result as? Repository.ImportResult.Error)?.message}",
            result is Repository.ImportResult.Success
        )
        assertRestored(context, mode)

        if (mode == ImportMode.MERGE && encryptPin == null) {
            // A second merge of the same backup must not duplicate messages
            // whose attachment was rewritten to the restored copy.
            fun count(path: String, table: String): Int =
                SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
                        c.moveToFirst(); c.getInt(0)
                    }
                }
            val path = context.getDatabasePath("messages.db").path
            val before = count(path, "messages")
            val again = repo.importDatabase(context, Uri.fromFile(source), null, ImportMode.MERGE)
            assertTrue(
                "second merge failed: ${(again as? Repository.ImportResult.Error)?.message}",
                again is Repository.ImportResult.Success
            )
            assertEquals("merging the same backup twice duplicated messages", before, count(path, "messages"))
        }
    }

    @Test
    fun mergeRestoreKeepsEverything() {
        runMode(ImportMode.MERGE)
    }

    @Test
    fun replaceRestoreKeepsEverything() {
        runMode(ImportMode.REPLACE)
    }

    @Test
    fun pinEncryptedRestoreKeepsEverything() {
        runMode(ImportMode.REPLACE, encryptPin = "123456")
    }

    @Test
    fun interruptedReplaceFinishesOnNextStartup() {
        val dir = File(base.cacheDir, "backup-interrupted-${System.nanoTime()}").apply { mkdirs() }
        val context = ctxFor(dir)
        val ownerPath = File(File(base.filesDir, "owner").apply { mkdirs() }, "avatar")
        seed(context, ownerPath)
        val live = context.getDatabasePath("messages.db")
        val backup = File(dir, "backup.db")
        copyLiveToBackup(live, backup)
        assertTrue(BackupPayload.capture(context, backup) >= 2)
        // Simulate the process dying after the payload files were extracted and
        // the backup DB was renamed over the live DB, before post-processing.
        BackupPayload.prepare(context, backup)
        for (s in listOf("", "-wal", "-shm")) File(live.path + s).delete()
        backup.copyTo(live, overwrite = true)
        File(base.filesDir, "mms-import/roundtrip-photo.jpg").delete()
        File(base.filesDir, "mms-import/roundtrip-voice.m4a").delete()
        File(base.filesDir, "group-avatars/roundtrip-group.jpg").delete()
        ownerPath.delete()
        base.getSharedPreferences("messages_settings", Context.MODE_PRIVATE).edit()
            .remove("test_backup_restore_marker").apply()

        val repo = Repository(context)
        repo.recoverInterruptedImport()

        SQLiteDatabase.openDatabase(live.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name IN ('_backup_files','_backup_meta')", null).use { c ->
                assertFalse("payload tables cleared by recovery", c.moveToFirst())
            }
            db.rawQuery("SELECT media_uri FROM messages WHERE body='pic'", null).use { c ->
                assertTrue(c.moveToFirst())
                val uri = c.getString(0)
                assertTrue("media ref rewritten during recovery: $uri", uri.contains("restored_"))
                val bytes = base.contentResolver.openInputStream(Uri.parse(uri))?.readBytes()
                assertEquals(3 * 1024 * 1024, bytes?.size)
            }
            db.rawQuery("SELECT group_avatar FROM conversations WHERE id=1", null).use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.getString(0).contains("restored_"))
            }
        }
        assertEquals(
            "kept",
            base.getSharedPreferences("messages_settings", Context.MODE_PRIVATE)
                .getString("test_backup_restore_marker", null)
        )
        assertEquals(3, File(ownerPath.absolutePath).takeIf { it.isFile }?.readBytes()?.size ?: 0)
    }
}
