package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reported: "When click back button or swap back in phone Close chat screen not
 * showing animation but opening chat screen showing animation." The answer was
 * a slide in both directions, which still moved the whole chat as one block.
 *
 * Opening and closing are now the container transform Google Messages uses:
 * the title bar and the composer are already in place on the first frame, and
 * the message sheet rises in between them. These checks guard the three things
 * that move went through on the way in: the chat never fades as a whole screen
 * (the inbox showed through its bubbles when it did), the sheet is solid by the
 * time the push ends, and reduce-motion still removes all of it.
 */
class ChatTransitionTest {

    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "app/src/main").isDirectory }

    private val main = File(root, "app/src/main/java/com/anindra/messages")
    private val source = File(main, "MainActivity.kt").readText()
    private val motion = File(main, "ui/ContainerTransform.kt").readText()
    private val chat = File(main, "ui/ChatScreen.kt").readText()

    /** The route transition's two branches, as written. */
    private fun routeTransition(): String =
        motion.substringAfter("fun routeTransition(").substringBefore("    }\n}")

    @Test
    fun aConversationIsSolidFromTheFirstFrame() {
        val block = routeTransition()
        assertTrue(
            "a conversation's enter must not fade the whole screen in",
            block.contains("if (containerIn) {\n            EnterTransition.None")
        )
        assertTrue(
            "a conversation's exit must not fade the whole screen out",
            block.contains("if (containerOut) {\n            ExitTransition.None")
        )
    }

    @Test
    fun thePageUnderAConversationDimsInsteadOfVanishing() {
        assertTrue(
            "the list stays readable behind the chat while it opens",
            routeTransition().contains(
                "fadeOut(fade, targetAlpha = if (containerIn) UNDER_PAGE_ALPHA else 0f)"
            ) && motion.contains("const val UNDER_PAGE_ALPHA = 0.6f")
        )
    }

    @Test
    fun theChatCarriesTheSheetAndLeavesTheBarAlone() {
        val padding = chat.substringAfter(") { padding ->").substringAfter("val sheetReduceMotion")
            .substringBefore("val revealed")
        assertTrue("the message sheet unrolls", padding.contains("RoundedCornerShape(sheetRadius)"))
        assertTrue("the sheet travels", padding.contains(".containerRise()"))
        assertTrue(
            "the sheet is measured short of its travel, so it never draws over the bar",
            motion.contains("constraints.maxHeight - rise")
        )
    }

    @Test
    fun reduceMotionStopsTheWholeMove() {
        val block = routeTransition()
        assertTrue(
            "reduce-motion gets no transition at all",
            block.contains("if (reduceMotion) return EnterTransition.None togetherWith ExitTransition.None")
        )
        assertTrue(
            "the sheet has no radius and no travel under reduce-motion",
            motion.contains("fun containerRadius(reduceMotion: Boolean): Dp =\n    if (reduceMotion) 0.dp")
        )
    }

    @Test
    fun theClosePathIsMarkedForTheDeviceScript() {
        assertTrue(source.contains("\"NavTransition\""))
    }

    @Test
    fun bothDirectionsOfTheConversationAreTheContainer() {
        val spec = source.substringAfter("transitionSpec = {").substringBefore("modifier = paneModifier")
        assertTrue(
            "opening a chat from the list is a container",
            spec.contains("(initialState == \"list\" && targetState == \"chat\")")
        )
        assertTrue(
            "closing it is too",
            spec.contains("initialState == \"chat\" || initialState == \"details\"")
        )
        assertTrue(
            "the enter and exit are chosen separately, so one side can be a container",
            spec.contains("containerIn =") && spec.contains("containerOut =")
        )
    }
}
