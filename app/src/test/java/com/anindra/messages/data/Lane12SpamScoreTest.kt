package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L12-01: a first-time, business-shaped sender writing promo wording is
 * filed in the Spam tab. Every leg is required, and the filing is a tab —
 * the user's own rule still wins, and the switch turns it off entirely.
 */
class Lane12SpamScoreTest {

    private fun classify(
        address: String,
        body: String,
        otp: Boolean = false,
        saved: Boolean = false,
        firstTime: Boolean = false,
        scoring: Boolean = true,
        rules: List<CategoryRule> = emptyList()
    ) = InboxCategoryRules.classify(
        address = address,
        body = body,
        hasOtpCode = otp,
        savedContact = saved,
        rules = rules,
        firstTimeSender = firstTime,
        spamScoringEnabled = scoring
    )

    @Test
    fun firstTimeShortcodePromoIsSpam() {
        assertEquals(
            InboxCategory.SPAM,
            classify("51234", "FLAT 50% discount sale, shop now!", firstTime = true)
        )
    }

    @Test
    fun firstTimeAlphanumericPrizeLureIsSpam() {
        assertEquals(
            InboxCategory.SPAM,
            classify(
                "AD-DEALS",
                "Congratulations! You won a prize. Claim now",
                firstTime = true
            )
        )
    }

    @Test
    fun verdictExposesItsSignals() {
        val verdict = SpamScorer.evaluate(
            address = "51234",
            body = "Big discount, act now",
            firstTimeSender = true,
            savedContact = false,
            hasOtpCode = false
        )
        assertTrue(verdict.isSpam)
        assertTrue(verdict.score >= SpamScorer.THRESHOLD)
        assertTrue(SpamSignal.FIRST_TIME_SENDER in verdict.signals)
        assertTrue(SpamSignal.SHORTCODE_SENDER in verdict.signals)
        assertTrue(SpamSignal.PROMO_WORDING in verdict.signals)
    }

    @Test
    fun aReturningPromoSenderIsNotSpam() {
        // Same sender, same words, but not first-time: the ordinary
        // sender-shape filing applies.
        assertEquals(
            InboxCategory.TRANSACTIONS,
            classify("51234", "FLAT 50% discount sale, shop now!", firstTime = false)
        )
    }

    @Test
    fun aFullLengthNumberIsNeverScoredSpam() {
        assertEquals(
            InboxCategory.PERSONAL,
            classify("+1555771010", "Big discount sale!!!", firstTime = true)
        )
    }

    @Test
    fun aSavedContactIsNeverScoredSpam() {
        assertEquals(
            InboxCategory.PERSONAL,
            classify("+1555771010", "50% discount sale, shop now", saved = true, firstTime = true)
        )
        assertFalse(
            SpamScorer.isSpam("51234", "discount sale shop now", true, savedContact = true, hasOtpCode = false)
        )
    }

    @Test
    fun anOtpIsNeverScoredSpam() {
        assertEquals(
            InboxCategory.OTP,
            classify("AD-DEALS", "Your code is 482913, discount sale", otp = true, firstTime = true)
        )
    }

    @Test
    fun aBankAlertFromAShortcodeStaysTransactions() {
        assertEquals(
            InboxCategory.TRANSACTIONS,
            classify("51234", "Balance Rs 1,200. EMI due tomorrow", firstTime = true)
        )
    }

    @Test
    fun weakLureWordingAloneIsNotSpam() {
        // "Free delivery" is a delivery promise, not a lure: one weak word
        // must not file a delivery SMS as spam.
        assertEquals(
            InboxCategory.TRANSACTIONS,
            classify("AD-SHOP", "Free delivery on your order", firstTime = true)
        )
    }

    @Test
    fun turningScoringOffRestoresTransactions() {
        assertEquals(
            InboxCategory.TRANSACTIONS,
            classify("51234", "discount sale, shop now", firstTime = true, scoring = false)
        )
    }

    @Test
    fun theUsersRuleBeatsTheScorer() {
        val rule = CategoryRule(1, RuleKind.KEYWORD, "discount", InboxCategory.TRANSACTIONS)
        assertEquals(
            InboxCategory.TRANSACTIONS,
            classify("51234", "discount sale, shop now", firstTime = true, rules = listOf(rule))
        )
    }

    @Test
    fun existingCallersKeepTheirFiling() {
        // No firstTime argument: exactly the pre-scorer behaviour.
        assertEquals(
            InboxCategory.TRANSACTIONS,
            classify("AD-AMAZON", "Your package is out")
        )
        assertEquals(
            InboxCategory.TRANSACTIONS,
            classify("51234", "Balance: 1,200")
        )
        assertEquals(InboxCategory.PERSONAL, classify("+1555771010", "see you at 8"))
    }
}
