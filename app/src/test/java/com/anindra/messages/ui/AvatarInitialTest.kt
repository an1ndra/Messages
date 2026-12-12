package com.anindra.messages.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The initial on an avatar was drawn as `titleLarge.copy(fontSize = …)`, which
 * kept the style's 28sp line height. The parent Box centred that line box, not
 * the glyph, so on the two-initial group dot (22.3dp) the ~10sp letter sat on
 * the circle's bottom edge — the "A and P shifted to the bottom" report.
 *
 * The letter is also sized from the circle's pixels now: it used to be an sp
 * value, so a larger accessibility font scale grew the glyph out of its circle.
 */
class AvatarInitialTest {

    private val app: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
    }

    private val components by lazy {
        File(app, "src/main/java/com/anindra/messages/ui/Components.kt").readText()
    }

    @Test
    fun theGlyphKeepsItsPhysicalSizeWhenTheFontScaleRises() {
        val dot = 22.32.dp
        val normal = Density(density = 2.75f, fontScale = 1f)
        val large = Density(density = 2.75f, fontScale = 2f)
        val a = avatarInitialTextSize(dot, normal)
        val b = avatarInitialTextSize(dot, large)
        assertEquals(
            "the glyph must not grow with the system font scale",
            with(normal) { a.toPx() },
            with(large) { b.toPx() },
            0.01f
        )
        assertTrue(
            "the sp value has to shrink as the font scale grows",
            b.value < a.value
        )
    }

    @Test
    fun theGlyphIsAFractionOfTheCircle() {
        val size = avatarInitialTextSize(22.32.dp, Density(1f, 1f))
        assertEquals(10.044f, size.value, 0.01f)
    }

    @Test
    fun theLetterCannotInheritTheTitleLineHeight() {
        assertTrue(
            "the initial's line height has to be cleared, or the glyph sits at the bottom",
            components.contains("lineHeight = TextUnit.Unspecified")
        )
        assertFalse(
            "sizing from the dp value as sp is the font-scale bug",
            components.contains("(size.value * 0.45f).sp")
        )
        assertTrue(
            "the size is computed from pixels through the density",
            components.contains("fun avatarInitialTextSize(")
        )
    }

    @Test
    fun theProbeReportsTheMeasuredLayout() {
        // The avatar's letter position cannot be read from a UI dump; the
        // regression script reads this line instead of a screenshot.
        assertTrue(components.contains("\"AvatarGlyph\""))
        assertTrue(components.contains("result.firstBaseline"))
        assertTrue(components.contains("result.size.height"))
    }
}
