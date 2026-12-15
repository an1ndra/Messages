package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The tray is built from Material 3 roles rather than picked colours: the page
 * colour behind it, surfaceContainerHighest cards, onSurfaceVariant labels and
 * one accent per tile from the scheme's two chromatic accents, primary and
 * tertiary — never the muted secondary.
 */
class AttachTrayMaterialTest {

    private val source: String by lazy {
        val app = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
        File(app, "src/main/java/com/anindra/messages/ui/AttachTray.kt").readText()
    }

    @Test
    fun noHardColoursInTheTray() {
        assertFalse(
            "the tray must use scheme roles, not a colour literal",
            Regex("""Color\(0x""").containsMatchIn(source)
        )
    }

    @Test
    fun theTonalLadderIsTheMaterialOne() {
        assertTrue(".background(colors.background)" in source)
        assertTrue("color = colors.surfaceContainerHighest" in source)
        assertTrue("color = colors.onSurfaceVariant" in source)
        assertTrue("colors.primary" in source)
        assertTrue("colors.tertiary" in source)
        assertFalse(
            "secondary is the muted role: a tile tinted with it looks uncoloured",
            "colors.secondary" in source
        )
    }

    @Test
    fun theShapesAndIconsScaleWithTheirTile() {
        assertTrue(
            "RoundedCornerShape(width * AttachTrayMetrics.RADIUS_FRACTION)" in source
        )
        assertTrue(
            ".size(minOf(width, height) * AttachTrayMetrics.ICON_FRACTION)" in source
        )
        assertTrue("const val ICON_FRACTION = 0.24f" in source)
        assertTrue("const val RADIUS_FRACTION = 0.107f" in source)
    }
}
