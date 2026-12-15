package com.anindra.messages.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The MMS import's blocked-sender check runs inside a [Repository.runOnIo]
 * task and itself calls runOnIo-backed lookups. On the single-thread db
 * executor that queueing behind itself is a permanent deadlock: the sync
 * thread waits for the import, the import waits for its own queued task.
 * runOnIo therefore runs inline when the calling thread is already inside
 * a runOnIo/runOnIoAsync task.
 *
 * Pinned at the source level because both paths need a live database.
 */
class RunOnIoReentrancyTest {

    private fun locate(path: String): String {
        var dir: File? = File(System.getProperty("user.dir")!!).absoluteFile
        while (dir != null) {
            val candidate = File(dir, path)
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        error("could not locate $path")
    }

    private val repo: String by lazy {
        locate("app/src/main/java/com/anindra/messages/data/Repository.kt")
    }

    private val runOnIo: String by lazy {
        repo.substringAfter("private fun <T> runOnIo(")
            .substringBefore("    @Volatile var viewedConversationId")
    }

    private val runOnIoAsync: String by lazy {
        repo.substringAfter("suspend inline fun <T> runOnIoAsync(")
            .substringBefore("    private val listeners")
    }

    @Test
    fun aNestedRunOnIoRunsInlineInsteadOfQueueingBehindItself() {
        assertTrue(
            "runOnIo must short-circuit when already on the db thread",
            runOnIo.contains("if (inRunOnIo.get() == true) return block()"),
        )
        assertTrue(
            "the db thread must be marked while a runOnIo task runs",
            runOnIo.contains("inRunOnIo.set(true)") && runOnIo.contains("inRunOnIo.remove()"),
        )
    }

    @Test
    fun runOnIoAsyncMarksTheDbThreadToo() {
        assertTrue(
            "a runOnIo nested in runOnIoAsync must also run inline",
            runOnIoAsync.contains("inRunOnIo.set(true)") &&
                runOnIoAsync.contains("inRunOnIo.remove()"),
        )
    }
}
