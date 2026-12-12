package com.anindra.messages.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Lane 11: CrashReportStore.prune keeps only the five newest reports, sorted
 * by file name. Prune itself needs an Android Context (filesDir), so it cannot
 * run under plain JUnit; what can be pinned here is the pure invariant it
 * relies on (report names sort lexicographically by timestamp) plus the
 * prune rule in source, so an accidental change to either fails loudly.
 * Extracting a pure prune(files, max) helper in CrashReporter.kt is Lane 1's
 * call - see the Lane 11 patch-note.
 */
class Lane11CrashReportPruneTest {

    private val crashReporterSource: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map {
                File(it, "app/src/main/java/com/anindra/messages/crash/CrashReporter.kt")
            }
            .firstOrNull { it.isFile }
            ?.readText() ?: error("CrashReporter.kt not found")
    }

    @Test
    fun reportFileNamesSortChronologically() {
        val dayMs = 86_400_000L
        val timestamps = listOf(0L, dayMs, 2 * dayMs, 20_000 * dayMs, 20_001 * dayMs)
        val names = timestamps.map { CrashReportFormatter.reportFileName(it) }
        assertEquals(
            "prune() sorts by name, so names must order like their timestamps",
            timestamps.map { CrashReportFormatter.reportFileName(it) },
            names.sorted()
        )
        assertEquals(names, names.sorted())
    }

    @Test
    fun reportFileNameHasTheStableCrashStampShape() {
        val name = CrashReportFormatter.reportFileName(1_700_000_000_000L)
        assertTrue(
            "unexpected crash report name shape: $name",
            Regex("""crash-\d{8}-\d{6}\.txt""").matches(name)
        )
    }

    @Test
    fun pruneKeepsOnlyFiveNewestTxtReportsByName() {
        assertTrue(
            "prune cap changed; update Lane11CrashReportPruneTest if intentional",
            crashReporterSource.contains("MAX_REPORTS = 5")
        )
        assertTrue(
            "prune must sort by name (the lexicographic timestamp order)",
            crashReporterSource.contains("sortedBy { it.name }")
        )
        assertTrue(
            "prune must drop all but the newest MAX_REPORTS",
            crashReporterSource.contains("dropLast(MAX_REPORTS)")
        )
        assertTrue(
            "prune must only consider .txt report files",
            crashReporterSource.contains("endsWith(\".txt\")")
        )
    }
}
