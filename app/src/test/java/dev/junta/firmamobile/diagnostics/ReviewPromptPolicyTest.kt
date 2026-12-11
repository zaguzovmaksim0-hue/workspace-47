package dev.junta.firmamobile.diagnostics

import java.time.Duration
import java.time.Instant
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPromptPolicyTest {
    private val now = Instant.parse("2026-12-11T12:00:00Z")

    private fun eligibleState(
        successfulSignatures: Int = 2,
        recentSessionErrors: Int = 0,
        lifetimePromptCount: Int = 0,
        lastPromptedAt: Instant? = null,
        isSigningInProgress: Boolean = false,
        userOptedOut: Boolean = false,
    ): ReviewPromptState = ReviewPromptState(
        successfulSignatures = successfulSignatures,
        recentSessionErrors = recentSessionErrors,
        lifetimePromptCount = lifetimePromptCount,
        lastPromptedAt = lastPromptedAt,
        isSigningInProgress = isSigningInProgress,
        userOptedOut = userOptedOut,
    )

    @Test
    fun zeroAndOneSuccessfulSignaturesAreSuppressedWhileTwoAllowsPrompt() {
        val zero = ReviewPromptPolicy.evaluate(eligibleState(successfulSignatures = 0), now)
        assertFalse(zero.shouldPrompt)
        assertEquals(ReviewSuppressionReason.INSUFFICIENT_SUCCESSFUL_SIGNATURES, zero.suppressionReason)

        val one = ReviewPromptPolicy.evaluate(eligibleState(successfulSignatures = 1), now)
        assertFalse(one.shouldPrompt)
        assertEquals(ReviewSuppressionReason.INSUFFICIENT_SUCCESSFUL_SIGNATURES, one.suppressionReason)

        val negative = ReviewPromptPolicy.evaluate(eligibleState(successfulSignatures = -3), now)
        assertFalse(negative.shouldPrompt)
        assertEquals(ReviewSuppressionReason.INSUFFICIENT_SUCCESSFUL_SIGNATURES, negative.suppressionReason)

        val two = ReviewPromptPolicy.evaluate(eligibleState(successfulSignatures = 2), now)
        assertTrue(two.shouldPrompt)
        assertNull(two.suppressionReason)
    }

    @Test
    fun signingInProgressAlwaysSuppressesReviewPrompt() {
        val decision = ReviewPromptPolicy.evaluate(
            eligibleState(
                successfulSignatures = 10,
                recentSessionErrors = 0,
                lifetimePromptCount = 0,
                isSigningInProgress = true,
            ),
            now,
        )
        assertFalse(decision.shouldPrompt)
        assertEquals(ReviewSuppressionReason.SIGNING_IN_PROGRESS, decision.suppressionReason)
    }

    @Test
    fun anyRecentSessionErrorSuppressesReviewPrompt() {
        listOf(1, 5, -1).forEach { errorCount ->
            val decision = ReviewPromptPolicy.evaluate(
                eligibleState(successfulSignatures = 5, recentSessionErrors = errorCount),
                now,
            )
            assertFalse(decision.shouldPrompt)
            assertEquals(ReviewSuppressionReason.RECENT_SESSION_ERROR, decision.suppressionReason)
        }
    }

    @Test
    fun userOptOutSuppressesReviewPrompt() {
        val decision = ReviewPromptPolicy.evaluate(
            eligibleState(successfulSignatures = 5, userOptedOut = true),
            now,
        )
        assertFalse(decision.shouldPrompt)
        assertEquals(ReviewSuppressionReason.USER_OPTED_OUT, decision.suppressionReason)
    }

    @Test
    fun thirtyDayCooldownBoundaryAndClockRollbackAreEnforced() {
        val lastPrompted = now.minus(Duration.ofDays(30))

        val oneSecondEarly = ReviewPromptPolicy.evaluate(
            eligibleState(lifetimePromptCount = 1, lastPromptedAt = lastPrompted.plusSeconds(1)),
            now,
        )
        assertFalse(oneSecondEarly.shouldPrompt)
        assertEquals(ReviewSuppressionReason.COOLDOWN_ACTIVE, oneSecondEarly.suppressionReason)

        val exactThirtyDays = ReviewPromptPolicy.evaluate(
            eligibleState(lifetimePromptCount = 1, lastPromptedAt = lastPrompted),
            now,
        )
        assertTrue(exactThirtyDays.shouldPrompt)
        assertNull(exactThirtyDays.suppressionReason)

        val clockRollback = ReviewPromptPolicy.evaluate(
            eligibleState(lifetimePromptCount = 1, lastPromptedAt = now.plus(Duration.ofDays(2))),
            now,
        )
        assertFalse(clockRollback.shouldPrompt)
        assertEquals(ReviewSuppressionReason.COOLDOWN_ACTIVE, clockRollback.suppressionReason)
    }

    @Test
    fun lifetimeCapOfTwoPromptsCannotBeExceededEvenAfterLongCooldown() {
        val atCap = ReviewPromptPolicy.evaluate(
            eligibleState(
                successfulSignatures = 50,
                lifetimePromptCount = 2,
                lastPromptedAt = now.minus(Duration.ofDays(365)),
            ),
            now,
        )
        assertFalse(atCap.shouldPrompt)
        assertEquals(ReviewSuppressionReason.LIFETIME_CAP_REACHED, atCap.suppressionReason)

        val negativeCount = ReviewPromptPolicy.evaluate(
            eligibleState(lifetimePromptCount = -1),
            now,
        )
        assertFalse(negativeCount.shouldPrompt)
        assertEquals(ReviewSuppressionReason.LIFETIME_CAP_REACHED, negativeCount.suppressionReason)
    }

    @Test
    fun lifecycleFromFirstPromptThroughSecondPromptEndsAtLifetimeCap() {
        val initial = eligibleState(successfulSignatures = 2, lifetimePromptCount = 0, lastPromptedAt = null)
        assertTrue(ReviewPromptPolicy.evaluate(initial, now).shouldPrompt)

        val afterFirst = ReviewPromptPolicy.recordPromptShown(initial, now)
        assertEquals(1, afterFirst.lifetimePromptCount)
        assertEquals(now, afterFirst.lastPromptedAt)
        assertEquals(
            ReviewSuppressionReason.COOLDOWN_ACTIVE,
            ReviewPromptPolicy.evaluate(afterFirst, now.plus(Duration.ofDays(29))).suppressionReason,
        )

        val secondTime = now.plus(Duration.ofDays(30))
        assertTrue(ReviewPromptPolicy.evaluate(afterFirst, secondTime).shouldPrompt)

        val afterSecond = ReviewPromptPolicy.recordPromptShown(afterFirst, secondTime)
        assertEquals(2, afterSecond.lifetimePromptCount)
        assertEquals(
            ReviewSuppressionReason.LIFETIME_CAP_REACHED,
            ReviewPromptPolicy.evaluate(afterSecond, secondTime.plus(Duration.ofDays(90))).suppressionReason,
        )
    }

    @Test
    fun shareSolutionCopyBuildsLocalizedEsEnRuMessagesWithOptionalPortalAndPromoLink() {
        val es = ShareSolutionCopy.build(Locale.forLanguageTag("es-ES"))
        assertEquals(DiagnosticLocale.ES, es.locale)
        assertEquals("Ayudar a un amigo", es.actionLabel)
        assertNull(es.portalContext)
        assertTrue(es.body.contains(ShareSolutionCopy.DEFAULT_PROMO_SITE_URL))
        assertTrue(es.body.contains("certificado digital"))

        val en = ShareSolutionCopy.build(Locale.forLanguageTag("en-GB"), portalName = "Sede AEAT")
        assertEquals(DiagnosticLocale.EN, en.locale)
        assertEquals("Help a friend", en.actionLabel)
        assertEquals("Sede AEAT", en.portalContext)
        assertTrue(en.body.contains("Sede AEAT"))
        assertTrue(en.body.contains(ShareSolutionCopy.DEFAULT_PROMO_SITE_URL))

        val ru = ShareSolutionCopy.build(
            locale = Locale.forLanguageTag("ru-RU"),
            portalName = "Seguridad Social",
            promoSiteUrl = "https://firmamobile.example/promo",
        )
        assertEquals(DiagnosticLocale.RU, ru.locale)
        assertEquals("Помочь другу", ru.actionLabel)
        assertEquals("Seguridad Social", ru.portalContext)
        assertEquals("https://firmamobile.example/promo", ru.promoSiteUrl)
        assertTrue(ru.body.contains("Seguridad Social"))
        assertTrue(ru.body.contains("https://firmamobile.example/promo"))
    }

    @Test
    fun shareSolutionCopySanitizesPortalContextAndRejectsUnsafePromoUrl() {
        val message = ShareSolutionCopy.build(
            locale = DiagnosticLocale.RU,
            portalName = "  Sede\nAEAT\t\r  ",
            promoSiteUrl = "http://insecure.example/phish",
        )
        assertEquals("Sede AEAT", message.portalContext)
        assertEquals(ShareSolutionCopy.DEFAULT_PROMO_SITE_URL, message.promoSiteUrl)
        assertTrue(message.body.contains(ShareSolutionCopy.DEFAULT_PROMO_SITE_URL))
        assertFalse(message.body.contains("http://insecure.example/phish"))

        val blankPortal = ShareSolutionCopy.build(
            locale = Locale.forLanguageTag("de-DE"),
            portalName = "   \n\t  ",
        )
        assertEquals(DiagnosticLocale.ES, blankPortal.locale)
        assertNull(blankPortal.portalContext)
    }
}
