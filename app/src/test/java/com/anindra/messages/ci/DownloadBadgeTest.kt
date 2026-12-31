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
    private val fdroidBadge: String by lazy { File(root, ".github/fdroid.json").readText() }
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
    fun fdroidBadgeReadsVersionFromDefaultBranch() {
        val expected =
            "https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/" +
                "an1ndra/Messages/Develop/.github/fdroid.json&logo=fdroid&style=for-the-badge"
        assertTrue(
            "README must show the F-Droid version badge from the repository JSON",
            readme.contains(expected),
        )
        assertFalse(
            "README must not use the flaky shields.io F-Droid upstream badge",
            readme.contains("/f-droid/v/"),
        )
    }

    @Test
    fun fdroidJsonIsAValidShieldsEndpointBadge() {
        assertTrue(fdroidBadge.contains("\"schemaVersion\": 1"))
        assertTrue(fdroidBadge.contains("\"label\": \"F-Droid\""))
        assertTrue(fdroidBadge.contains("\"color\": \"blue\""))
        assertTrue(
            "F-Droid badge message must carry a v-prefixed version",
            Regex("\"message\": \"v[0-9][^\"\\s]*\"").containsMatchIn(fdroidBadge),
        )
    }

    @Test
    fun badgeWorkflowRetriesWithOneTwoFiveHourBackoff() {
        val retry: String by lazy {
            File(root, ".github/download-stats/retry.sh").readText()
        }
        assertTrue(
            "the first job must retry after 1h then 2h",
            workflow.contains("RETRY_DELAYS: \"3600 7200\"")
        )
        assertTrue(
            "the fallback job must wait 5h before its final attempt",
            workflow.contains("INITIAL_DELAY: \"18000\"")
        )
        assertTrue(
            "a failed update job must trigger the final retry job",
            workflow.contains("needs: update") && workflow.contains("if: failure()")
        )
        assertTrue(
            "retry jobs must call the shared retry runner",
            workflow.contains("bash .github/download-stats/retry.sh") &&
                retry.contains("INITIAL_DELAY") &&
                retry.contains("RETRY_DELAYS")
        )
        assertTrue(
            "publishing must be shared by both attempt jobs",
            workflow.contains("bash .github/download-stats/publish.sh") &&
                File(root, ".github/download-stats/publish.sh").isFile
        )
        assertTrue(
            "each retry job must stay inside GitHub's 6-hour job limit",
            workflow.contains("timeout-minutes: 200") &&
                workflow.contains("timeout-minutes: 330")
        )
    }

    @Test
    fun workflowFetchesAllSourcesAndCommitsToDefaultBranch() {
        assertTrue(workflow.contains("schedule:"))
        assertTrue(workflow.contains("workflow_dispatch:"))
        assertTrue(workflow.contains("contents: write"))
        assertTrue(workflow.contains("github.event.repository.default_branch"))
        assertTrue(workflow.contains("python3 .github/download-stats/update.py"))
        assertTrue(workflow.contains("bash .github/download-stats/test.sh"))
        assertTrue(workflow.contains(".github/fdroid.json"))
        val publish = File(root, ".github/download-stats/publish.sh").readText()
        assertTrue(
            "publishing must push badge commits to the default branch",
            publish.contains("git push origin") && publish.contains(".github/fdroid.json")
        )
        assertTrue(
            "PR builds must run the badge updater's offline self-check",
            prBuild.contains("bash .github/download-stats/test.sh"),
        )
        assertTrue(script.contains("com.anindra.messages"))
        assertTrue(script.contains("api.github.com/repos/{repo}/releases"))
        assertTrue(script.contains("endswith(\".apk\")"))
        assertTrue(script.contains("fdroid-metrics-distilled"))
        assertTrue(script.contains("api/v1/packages/{PACKAGE}"))
    }
}
