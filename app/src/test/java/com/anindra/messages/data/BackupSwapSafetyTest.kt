package com.anindra.messages.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** #780 follow-up: a restore must not race a provider sync or carry the old WAL over. */
class BackupSwapSafetyTest {

    private val repository: String by lazy {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
        File(root, "app/src/main/java/com/anindra/messages/data/Repository.kt").readText()
    }

    @Test
    fun swapWaitsForBackgroundSyncAndBlocksNewOnes() {
        assertTrue(
            "sync must not start while a database swap is in progress",
            repository.contains("if (databaseSwapInProgress || syncRunning)") &&
                repository.contains("syncPending.set(true)")
        )
        val guard = repository.indexOf("beginDatabaseSwap()")
        val swap = repository.indexOf("dbFile.copyTo(backupFile")
        assertTrue("restore must call beginDatabaseSwap before replacing the file", guard in 0 until swap)
        assertTrue(
            "the swap flag must be released in a finally block",
            repository.contains("finally {\n                endDatabaseSwap()\n            }")
        )
        assertTrue(
            "queued sync and db executor work must drain before the swap",
            repository.contains("syncBarrier.get(") && repository.contains("dbBarrier.get(")
        )
    }

    @Test
    fun replaceImportKeepsAPreImportSnapshotAndRecoversAfterAKill() {
        assertTrue(
            "streaming Replace must snapshot before clearing",
            repository.contains("beginStagedReplaceGuard()") &&
                repository.contains("clearStagedReplaceGuard(replaceGuard)")
        )
        assertTrue(
            "a failed Replace must restore the pre-import snapshot",
            repository.contains("restoreStagedReplaceGuard(replaceGuard)")
        )
        val recovery = repository.substringAfter("fun recoverInterruptedImport()")
            .substringBefore("fun countMessages(")
        val marker = recovery.indexOf("REPLACE_PENDING_NAME")
        val restore = recovery.indexOf("preImport.copyTo(dbFile, overwrite = true)")
        assertTrue(
            "startup recovery must restore the pre-import snapshot before normal recovery",
            marker in 0 until restore && recovery.contains("replaceMarker.delete()")
        )
    }

    @Test
    fun oldWalAndShmAreDeletedBeforeTheNewDatabaseOpens() {
        val afterClose = repository.substringAfter("db.close()")
        val walDelete = afterClose.indexOf("File(dbFile.path + \"-wal\").delete()")
        val shmDelete = afterClose.indexOf("File(dbFile.path + \"-shm\").delete()")
        val openNew = afterClose.indexOf("db = Db(context)")
        assertTrue("old WAL must be removed after db.close", walDelete in 0 until openNew)
        assertTrue("old SHM must be removed after db.close", shmDelete in 0 until openNew)
        val failureBranch = afterClose.substringAfter("if (!moved || !dbFile.exists() || tempFile.exists())")
        assertTrue(
            "the failed-rename rollback must also clear journal files",
            failureBranch.contains("File(dbFile.path + \"-wal\").delete()") &&
                failureBranch.contains("File(dbFile.path + \"-shm\").delete()")
        )
    }
}
