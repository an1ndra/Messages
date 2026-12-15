package com.anindra.messages.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.anindra.messages.ui.theme.emphasizedWeight
import com.anindra.messages.ui.theme.messagesTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The expressive component wiring: emphasized type is part of the published
 * typography, the list and FAB ride the motion scheme, the tabs are connected
 * toggle buttons, message selection is a floating toolbar, and short waits
 * use the morphing loading indicator.
 */
class ExpressiveComponentsTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val conversations: String by lazy { source("ui/ConversationsScreen.kt") }
    private val chat: String by lazy { source("ui/ChatScreen.kt") }
    private val tabs: String by lazy { source("ui/ExpressiveTabs.kt") }
    private val location: String by lazy { source("ui/LocationDialog.kt") }

    @Test
    fun emphasizedRolesBumpOneWeightStep() {
        assertEquals(FontWeight.Medium, emphasizedWeight(FontWeight.Normal))
        assertEquals(FontWeight.Bold, emphasizedWeight(FontWeight.Medium))
        assertEquals(FontWeight.SemiBold, emphasizedWeight(FontWeight.SemiBold))
        assertEquals(FontWeight.Bold, emphasizedWeight(FontWeight.Bold))
        assertEquals(FontWeight.Medium, emphasizedWeight(null))
    }

    @Test
    fun typographyPublishesEmphasizedRolesInTheAppFont() {
        val t = messagesTypography(FontFamily.Serif)
        assertEquals(FontFamily.Serif, t.labelLargeEmphasized.fontFamily)
        assertEquals(FontFamily.Serif, t.titleMediumEmphasized.fontFamily)
        assertEquals(FontWeight.Medium, t.displayLargeEmphasized.fontWeight)
        assertEquals(FontWeight.Bold, t.labelLargeEmphasized.fontWeight)
        assertEquals(FontWeight.Bold, t.titleMediumEmphasized.fontWeight)
        assertEquals(FontWeight.Medium, t.bodyLargeEmphasized.fontWeight)
    }

    @Test
    fun theBoldOptionStepsEmphasizedRolesToo() {
        val t = messagesTypography(bold = true)
        assertTrue(
            "emphasized under the bold option must not drop back to Medium",
            (t.labelLargeEmphasized.fontWeight?.weight ?: 0) >= FontWeight.Bold.weight
        )
        assertEquals(
            FontWeight.SemiBold,
            t.bodyLargeEmphasized.fontWeight
        )
    }

    @Test
    fun theListAndFabRideTheMotionScheme() {
        assertTrue(
            "conversation placement is not on the motion scheme",
            conversations.contains("MaterialTheme.motionScheme.defaultSpatialSpec()")
        )
        assertTrue(
            "the start-chat morph is not on the motion scheme",
            conversations.contains(
                "MaterialTheme.motionScheme.defaultSpatialSpec<Float>()"
            )
        )
        assertTrue(
            "the start-chat label is not the emphasized role",
            conversations.contains("MaterialTheme.typography.labelLargeEmphasized")
        )
    }

    @Test
    fun emptyStatesUseTheCookieHero() {
        assertTrue(conversations.contains("MaterialShapes.Cookie9Sided.toShape()"))
        assertTrue(conversations.contains("fun EmptyStateHero("))
        assertTrue(
            conversations.contains("MaterialTheme.typography.titleMediumEmphasized")
        )
    }

    @Test
    fun theTabsAreConnectedToggleButtons() {
        assertTrue(tabs.contains("ToggleButton("))
        assertTrue(tabs.contains("ButtonGroupDefaults.connectedLeadingButtonShapes()"))
        assertTrue(tabs.contains("ButtonGroupDefaults.connectedTrailingButtonShapes()"))
        assertTrue(tabs.contains("Role.Tab"))
        assertFalse(
            "the hand-rolled connected-tab corners are gone",
            tabs.contains("ConnectedTabCorners")
        )
    }

    @Test
    fun messageSelectionIsAFloatingToolbar() {
        val toolbar = chat.substringAfter("fun MessageSelectionToolbar(")
            .substringBefore("fun ChatSearchBar(")
        assertTrue(toolbar.contains("HorizontalFloatingToolbar("))
        assertFalse(
            "selection must not go back to a top app bar",
            toolbar.contains("TopAppBar(")
        )
        assertTrue(
            "the toolbar is not hosted by the bottom bar",
            chat.contains("if (selectionActive)")
        )
    }

    @Test
    fun theLocationWaitUsesTheMorphingIndicator() {
        assertTrue(location.contains("LoadingIndicator("))
        assertFalse(
            "the locating wait must not fall back to the circular spinner",
            location.contains("CircularProgressIndicator(")
        )
    }
}
