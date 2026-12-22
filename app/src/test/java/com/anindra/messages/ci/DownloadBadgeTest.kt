package com.anindra.messages.ci

import com.anindra.messages.i18n.LocaleCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadBadgeTest {

    private val root = LocaleCatalog.repoRoot()
    private val readme: String by lazy { File(root, "README.md").readText() }
    private val badge: String by lazy { File(root, ".github/downloads.json").readText() }
    private val workflow: String by lazy {
        File(root, ".github/workflows/download-stats.yml").readText()
    }
    private val prBuild: String by lazy {
        File(root, ".github/workflows/pr-build.yml").readText()
    }
    private val script: String by lazy {
        File(root, ".github/download-stats/update.py").readText()
    }

    @Test
    fun everyReadmeBadgeUsesTheForTheBadgeStyle() {
        val urls = Regex("""https://img\.shields\.io/[^)\s]+""")
            .findAll(readme)
            .map { it.value }
            .toList()
        assertTrue("README must carry shields.io badges", urls.size >= 5)
        assertEquals(
            "every README badge must use style=for-the-badge",
            emptyList<String>(),
            urls.filterNot { it.contains("style=for-the-badge") },
        )
    }

    @Test
    fun downloadBadgeReadsCombinedStatsFromDefaultBranch() {
        val expected =
            "https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/" +
                "an1ndra/Messages/Develop/.github/downloads.json&style=for-the-badge"
        assertTrue(
            "README must show the combined download badge on Develop",
            readme.contains(expected),
        )
        assertFalse(
            "README must not keep the GitHub-only download counter",
            readme.contains("/github/downloads/"),
        )
    }

    @Test
    fun downloadsJsonIsAValidShieldsEndpointBadge() {
        assertTrue(badge.contains("\"schemaVersion\": 1"))
        assertTrue(badge.contains("\"label\": \"Downloads\""))
        assertTrue(badge.contains("\"color\": \"blue\""))
        assertTrue(
            "download badge message must be a comma-formatted number",
            Regex("\"message\": \"[0-9][0-9,]*\"").containsMatchIn(badge),
        )
    }

    @Test
    fun workflowFetchesBothSourcesAndCommitsToDefaultBranch() {
        assertTrue(workflow.contains("schedule:"))
        assertTrue(workflow.contains("workflow_dispatch:"))
        assertTrue(workflow.contains("contents: write"))
        assertTrue(workflow.contains("github.event.repository.default_branch"))
        assertTrue(workflow.contains("python3 .github/download-stats/update.py"))
        assertTrue(workflow.contains("bash .github/download-stats/test.sh"))
        assertTrue(workflow.contains("git push origin"))
        assertTrue(
            "PR builds must run the badge updater's offline self-check",
            prBuild.contains("bash .github/download-stats/test.sh"),
        )
        assertTrue(script.contains("com.anindra.messages"))
        assertTrue(script.contains("api.github.com/repos/{repo}/releases"))
        assertTrue(script.contains("endswith(\".apk\")"))
        assertTrue(script.contains("fdroid-metrics-distilled"))
    }
}
