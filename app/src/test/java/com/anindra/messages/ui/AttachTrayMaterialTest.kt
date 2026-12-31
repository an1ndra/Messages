package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tray is built from Material 3 roles rather than picked colours: the page
 * colour behind it, secondaryContainer tonal badges, primary icons and
 * onSurface labels.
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
    fun theTonalRolesAreTheMaterialOnes() {
        assertTrue(".background(colors.background)" in source)
        assertTrue("colors.secondaryContainer" in source)
        assertTrue("colors.primary" in source)
        assertTrue("color = colors.onSurface" in source)
        assertFalse(
            "the heavy gray tile fill is gone",
            "surfaceContainerHighest" in source
        )
        assertFalse(
            "labels are no longer muted gray",
            "onSurfaceVariant" in source
        )
        assertFalse(
            "the per-tile accent cycle is gone",
            "colors.tertiary" in source
        )
    }

    @Test
    fun theBadgeAndIconUseTheReferenceGeometry() {
        assertTrue("const val BADGE_DP = 56f" in source)
        assertTrue("const val BADGE_RADIUS_DP = 18f" in source)
        assertTrue("const val ICON_DP = 26f" in source)
        assertTrue("const val LABEL_GAP_DP = 8f" in source)
        assertTrue("const val MAX_BADGE_SCALE = 1.2f" in source)
        assertTrue("const val MAX_BADGE_SCALE_PCT = 20" in source)
        assertTrue("RoundedCornerShape(badgeRadius)" in source)
        assertTrue(".size(badge)" in source)
        assertTrue(".size(iconSize)" in source)
        assertTrue("MaterialTheme.typography.labelLarge" in source)
    }
}
