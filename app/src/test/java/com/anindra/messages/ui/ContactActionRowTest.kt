package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Call and Contact icons must not move when a label appears or changes.
 *
 * The two actions sit in one centred row, and each button used to be as wide
 * as its content. "Contact" is wider than the 48dp icon, "Info" and a not-yet-
 * loaded label are not, so the pair was re-centred on every change and both
 * icons slid left or right. The button is now exactly the icon's width and the
 * label is measured unbounded, so the label is painted around a fixed icon
 * instead of sizing it.
 *
 * Asserted at the source level: this lives inside the Scaffold's composition
 * and none of it is reachable from a JVM test.
 */
class ContactActionRowTest {
    private val screen: String by lazy { locate("ui/ContactDetailsScreen.kt") }

    @Test
    fun theButtonIsExactlyTheIconWidth() {
        val button = screen
            .substringAfter("internal fun DetailActionButton(")
            .substringBefore("internal fun DetailCardRow(")
        assertTrue(
            "the action column must be pinned to the icon size",
            Regex("""Column\([\s\S]{0,300}?\.width\(48\.dp\)[\s\S]{0,120}?\.clickable\(""")
                .containsMatchIn(button),
        )
    }

    @Test
    fun theLabelIsMeasuredUnbounded() {
        // Under the column's fixed width a normally measured label would wrap
        // or ellipsize. Unbounded lets it keep one line and overflow the slot,
        // centred, without reporting that width back to the column.
        val button = screen
            .substringAfter("internal fun DetailActionButton(")
            .substringBefore("internal fun DetailCardRow(")
        assertTrue(
            "the label must not report its own width back to the button",
            Regex("""Text\([\s\S]{0,700}?wrapContentWidth\([\s\S]{0,120}?unbounded = true""")
                .containsMatchIn(button),
        )
    }

    private fun locate(relative: String): String {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/com/anindra/messages/$relative")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        error("could not locate $relative")
    }
}
