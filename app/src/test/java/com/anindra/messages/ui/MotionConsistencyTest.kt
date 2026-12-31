package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the motion pass across every screen: lists share one motion-aware
 * `animateListItem` helper, and no screen drops back to raw `tween`/`spring`
 * or bare `AnimatedVisibility` default transitions that ignore Reduce motion.
 */
class MotionConsistencyTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages") }
            .firstOrNull { it.isDirectory }
            ?: error("app/src/main/java not found")
    }

    private fun sources(): List<Pair<String, String>> =
        main.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(main).path to it.readText() }
            .toList()

    @Test
    fun listItemsShareOneReduceMotionAwareHelper() {
        val offenders = mutableListOf<String>()
        sources().forEach { (path, src) ->
            if (path.endsWith("theme/Motion.kt")) return@forEach
            if (!src.contains(".animateItem(")) return@forEach
            // ChatScreen has a conditional placement spec and already routes it
            // through motionSpring + LocalReduceMotion; everything else uses
            // the shared helper.
            if (!src.contains("motionSpring") || !src.contains("LocalReduceMotion")) {
                offenders += path
            }
        }
        assertTrue("animateItem without Reduce motion handling: $offenders", offenders.isEmpty())
        val rawItems = sources().filter { (path, src) ->
            !path.endsWith("theme/Motion.kt") && src.contains(".animateItem()")
        }
        assertTrue("bare .animateItem() remains", rawItems.isEmpty())
    }

    @Test
    fun everyAnimatedListUsesTheHelper() {
        val expected = listOf(
            "ui/ConversationsScreen.kt",
            "ui/TrashScreen.kt",
            "ui/SpamBlockedScreen.kt",
            "ui/ScheduledMessagesScreen.kt",
            "ui/AddPeopleScreen.kt",
            "ui/NewChatScreen.kt",
            "ui/NewGroupScreen.kt",
            "ui/TransferLogScreen.kt",
            "ui/legacy/LegacyConversationsScreen.kt"
        )
        expected.forEach { rel ->
            val src = File(main, rel).readText()
            assertTrue("$rel should use animateListItem", src.contains("animateListItem("))
            assertTrue("$rel should read LocalReduceMotion", src.contains("LocalReduceMotion.current"))
        }
    }

    @Test
    fun noRawTweenOrSpringOutsideTheMotionTokens() {
        val rawPattern = Regex("""\b(tween|spring)\(""")
        val offenders = sources().filter { (path, src) ->
            !path.endsWith("theme/Motion.kt") && rawPattern.containsMatchIn(src)
        }.map { it.first }
        assertEquals("raw tween/spring bypasses Reduce motion", emptyList<String>(), offenders)
    }

    @Test
    fun noTransitionUsesDefaultEnterExitSpecs() {
        val defaultPattern = Regex("""(fadeIn|fadeOut|scaleIn|scaleOut)\(\s*\)""")
        val offenders = sources().filter { (_, src) -> defaultPattern.containsMatchIn(src) }
            .map { it.first }
        assertEquals("default AnimatedVisibility transition", emptyList<String>(), offenders)
    }

    @Test
    fun helperCollapsesUnderReduceMotion() {
        val motion = File(main, "ui/theme/Motion.kt").readText()
        assertTrue(motion.contains("fun Modifier.animateListItem("))
        assertTrue(motion.contains("fadeInSpec: FiniteAnimationSpec<Float>? = motionTween(reduceMotion"))
        assertTrue(motion.contains("placementSpec: FiniteAnimationSpec<IntOffset>? = motionSpring(reduceMotion)"))
        assertTrue(motion.contains("fadeOutSpec: FiniteAnimationSpec<Float>? = motionTween(reduceMotion"))
        assertFalse(motion.contains("animateItem()"))
    }
}
