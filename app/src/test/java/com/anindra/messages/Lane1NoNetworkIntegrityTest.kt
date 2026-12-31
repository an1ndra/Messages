package com.anindra.messages

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 1 (no-internet integrity) tripwires that read source rather than run
 * the app: the build must not pull a network image fetcher onto the classpath,
 * the fetcher factory must refuse remote models, and a crash must not
 * auto-export its report to Downloads.
 */
class Lane1NoNetworkIntegrityTest {

    @Test
    fun noBuildFileReferencesNetworkImageArtifacts() {
        val root = repoRoot()
        val buildFiles = listOf(
            "gradle/libs.versions.toml",
            "app/build.gradle.kts",
            "mms/build.gradle.kts",
            "build.gradle.kts",
        )
        for (rel in buildFiles) {
            val file = File(root, rel)
            if (!file.isFile) continue
            // Exclude lines are the pin-out, not a dependency: ignore them
            // (and pure comment lines) when scanning for artifact coordinates.
            val declarations = file.readLines().filter { line ->
                val trimmed = line.trim()
                !trimmed.startsWith("//") && !trimmed.contains("exclude(")
            }
            assertFalse(
                "$rel references a network image artifact — the app has no " +
                    "INTERNET permission and Coil's network fetcher must stay " +
                    "off the classpath (coil-network-okhttp / okhttp)",
                declarations.any { it.contains("coil-network") || it.contains("okhttp") },
            )
        }
    }

    @Test
    fun theImageFetcherRefusesRemoteModels() {
        val text = source("app/src/main/java/com/anindra/messages/data/MessageImageFetcher.kt")
        assertTrue(
            "MessageImageFetcher must block http/https models instead of " +
                "falling through to a default network fetcher",
            text.contains("NetworkBlockedFetcher") &&
                text.contains("\"https\""),
        )
    }

    @Test
    fun aCrashDoesNotAutoExportToDownloads() {
        val text = source("app/src/main/java/com/anindra/messages/crash/CrashReporter.kt")
        val installBody = text.substringAfter("fun install(context: Context)")
            .substringBefore("fun deviceInfo()")
        assertFalse(
            "CrashReporter.install must keep the report in filesDir; Downloads " +
                "export is only from the crash dialog",
            installBody.contains("saveToDownloads"),
        )
        assertTrue(
            "the explicit dialog export path must remain",
            text.contains("fun exportZipToDownloads"),
        )
    }

    @Test
    fun theDiagnosticsIssueBodyIsScrubbed() {
        val text = source("app/src/main/java/com/anindra/messages/ui/AboutScreen.kt")
        val body = text.substringAfter("internal fun diagnosticsForIssue(")
            .substringBefore("private fun noteFor")
        assertTrue(
            "diagnosticsForIssue must scrub numbers/URLs before the issue URL is built",
            body.contains("scrubbed(report)"),
        )
    }

    private fun source(rel: String): String {
        val file = File(repoRoot(), rel)
        assertTrue("expected source file $rel", file.isFile)
        return file.readText()
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/AndroidManifest.xml").isFile &&
                File(dir, "mms/src/main/AndroidManifest.xml").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        throw AssertionError("could not locate the repo root from ${System.getProperty("user.dir")}")
    }
}
