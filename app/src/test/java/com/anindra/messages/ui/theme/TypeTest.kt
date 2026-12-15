package com.anindra.messages.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class TypeTest {

    @Test
    fun everyTextStyleUsesTheGivenFamily() {
        val t = messagesTypography(FontFamily.Default)
        assertEquals(FontFamily.Default, t.displayLarge.fontFamily)
        assertEquals(FontFamily.Default, t.headlineLarge.fontFamily)
        assertEquals(FontFamily.Default, t.titleLarge.fontFamily)
        assertEquals(FontFamily.Default, t.bodyLarge.fontFamily)
        assertEquals(FontFamily.Default, t.bodyMedium.fontFamily)
        assertEquals(FontFamily.Default, t.labelLarge.fontFamily)
        assertEquals(FontFamily.Default, t.labelSmall.fontFamily)
    }

    @Test
    fun defaultTypographyUsesSystemFamily() {
        assertEquals(FontFamily.Default, messagesTypography().bodyLarge.fontFamily)
        assertEquals(FontFamily.Default, messagesTypography().headlineSmall.fontFamily)
    }

    @Test
    fun boldTypographyStepsEveryWeightUpOneNotch() {
        // Forcing Bold everywhere flattened the hierarchy; each role now
        // steps one weight heavier (Normal->Medium, Medium->SemiBold,
        // SemiBold->Bold), preserving the ordering between roles.
        val t = messagesTypography(bold = true)
        assertEquals(FontWeight.Medium, t.bodyLarge.fontWeight)
        assertEquals(FontWeight.Medium, t.bodyMedium.fontWeight)
        assertEquals(FontWeight.SemiBold, t.labelLarge.fontWeight)
        // M3 default headlineSmall is Normal, so it steps to Medium like body.
        assertEquals(FontWeight.Medium, t.headlineSmall.fontWeight)
    }

    @Test
    fun nonBoldTypographyKeepsBaseWeights() {
        assertEquals(FontWeight.Normal, messagesTypography().bodyLarge.fontWeight)
    }
}
