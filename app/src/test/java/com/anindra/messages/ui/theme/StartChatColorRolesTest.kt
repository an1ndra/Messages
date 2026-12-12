package com.anindra.messages.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The group-creation screens follow Material's colour contract: only scheme
 * roles, and every painted surface keeps its documented content role readable.
 * The measured GM surfaces are declared once in Theme.kt, never inline here.
 */
class StartChatColorRolesTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String) = File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val screens = listOf(
        "ui/NewChatScreen.kt",
        "ui/NewGroupScreen.kt",
        "ui/GroupNameScreen.kt"
    )

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun noScreenPaintsABareColour() {
        screens.forEach { path ->
            val text = source(path)
            assertFalse(
                "$path hard-codes a colour instead of using a scheme role",
                Regex("""Color\(0x""").containsMatchIn(text)
            )
        }
    }

    @Test
    fun theSurfacesCarryTheirContentRoles() {
        val newChat = source("ui/NewChatScreen.kt")
        val newGroup = source("ui/NewGroupScreen.kt")
        val naming = source("ui/GroupNameScreen.kt")

        // The start-chat flow opens on the list's page role, and its two buttons
        // share the Start chat pair instead of growing a second accent.
        screens.forEach { path ->
            assertTrue(
                "$path must open on the start-chat page role",
                source(path).contains("MaterialTheme.colorScheme.startChatPage")
            )
        }
        assertTrue(newChat.contains("color = MaterialTheme.colorScheme.startChatContainer"))
        assertTrue(newChat.contains("contentColor = MaterialTheme.colorScheme.startChatContent"))
        assertTrue(newGroup.contains("color = MaterialTheme.colorScheme.startChatContainer"))
        assertTrue(newGroup.contains("contentColor = MaterialTheme.colorScheme.startChatContent"))
        // The naming step's Done stays the strongest action.
        assertTrue(naming.contains("contentColor = MaterialTheme.colorScheme.onPrimary"))
        // Text on the measured surfaces reads through onSurface, not a fixed ink.
        assertTrue(newGroup.contains("color = MaterialTheme.colorScheme.onSurface"))
        assertTrue(naming.contains("color = MaterialTheme.colorScheme.onSurface"))
    }

    @Test
    fun theFlowOpensOnTheConversationListsPage() {
        // One role: the list paints background, and every start-chat screen does
        // too, so a wallpaper palette cannot split them.
        listOf(LightColors, DarkColors, AmoledColors).forEach { scheme ->
            assertEquals(scheme.background, scheme.startChatPage)
        }
    }

    @Test
    fun everyRolePairMeetsBodyTextContrast() {
        val schemes = mapOf(
            "light" to LightColors,
            "dark" to DarkColors,
            "amoled" to AmoledColors
        )
        schemes.forEach { (name, scheme) ->
            val pairs = pairs(scheme)
            pairs.forEach { (label, pair) ->
                val ratio = contrast(pair.first, pair.second)
                assertTrue(
                    "$name: $label is ${"%.2f".format(ratio)}:1, below the 4.5:1 body-text floor",
                    ratio >= 4.5f
                )
            }
        }
    }

    private fun pairs(scheme: ColorScheme): List<Pair<String, Pair<Color, Color>>> = listOf(
        "To field text" to (scheme.onSurface to scheme.startChatField),
        "page title text" to (scheme.onBackground to scheme.startChatPage),
        "recipient pill text" to (scheme.onSurface to scheme.startChatChip),
        "result row text" to (scheme.onSurface to scheme.startChatListRow),
        "picked row text" to (scheme.onSurface to scheme.groupPickSelected),
        "group name text" to (scheme.onSurface to scheme.groupNameField),
        "Start chat / Create group / Next" to (scheme.startChatContent to scheme.startChatContainer),
        "Done pill" to (scheme.onPrimary to scheme.primary)
    )
}
