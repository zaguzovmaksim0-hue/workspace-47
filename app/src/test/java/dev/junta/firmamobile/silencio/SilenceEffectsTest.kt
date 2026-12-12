package dev.junta.firmamobile.silencio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class SilenceEffectsTest {
    @Test
    fun silenceIsNotInferredFromAbsenceOfAnEmail() {
        for (step in NoticeCheck.Step.entries) {
            val notice = NoticeCheck.Evidence(date("2026-04-30"), step)
            val file = ordinary().copy(notice = notice)
            assertEquals(SilenceEstimate.TimelyStep(notice.on, notice), file.estimate())
            val later = file.copy(notice = notice.copy(on = date("2026-05-01")))
            assertEquals(ReviewIssue.LATE_NOTICE, later.estimate().issue())
            val simultaneous = file.copy(certificateEntry = date("2026-05-11"))
            assertEquals(ReviewIssue.CONFLICTING_RECORDS, simultaneous.estimate().issue())
        }
    }

    @Test
    fun noDefaultWhereSpecialTermsApply() {
        val item = ordinary("2026-01-15")
        for (months in listOf(0, -1, 7, Int.MAX_VALUE)) {
            val invalid = item.copy(term = ResolutionTerm.Months(months))
            assertEquals(ReviewIssue.INVALID_TERM, invalid.estimate().issue())
        }
        val byLaw = item.copy(term = ResolutionTerm.Months(9, statuteOrEu = true))
        assertEquals(date("2026-10-15"), (byLaw.estimate() as SilenceEstimate.Possible).due)
        val appeal = item.copy(rule = SilenceRule.REPOSICION)
        assertEquals(ReviewIssue.INVALID_TERM, appeal.estimate().issue())
        assertEquals(ReviewIssue.INVALID_TERM, appeal.copy(term = ResolutionTerm.Months(3)).estimate().issue())
    }

    @Test
    fun exceptionalSubjectsAreNotOrdinaryPositiveClaims() {
        val statutory = setOf(
            SilenceRule.STATUTORY_EXCEPTION,
            SilenceRule.PUBLIC_DOMAIN_OR_SERVICE_TRANSFER,
            SilenceRule.ENVIRONMENTAL_RISK,
            SilenceRule.CONSTITUTIONAL_PETITION,
            SilenceRule.CHALLENGE_ACT_OR_PROVISION,
        )
        for (rule in statutory) {
            val item = ordinary().copy(rule = rule, term = ResolutionTerm.Months(3))
            assertEquals(SilenceEffect.NEGATIVE, (item.estimate() as SilenceEstimate.Possible).effect)
        }
    }

    @Test
    fun namedLimitsAndNarrowDoubleSilenceException() {
        val expected = mapOf(
            SilenceRule.REPOSICION to "2026-02-16",
            SilenceRule.ALZADA_ORDINARY to "2026-04-15",
            SilenceRule.ALZADA_AFTER_SILENCE_NON_EXCLUDED to "2026-04-15",
            SilenceRule.EXTRAORDINARY_REVIEW to "2026-04-15",
            SilenceRule.LIABILITY_CLAIM to "2026-07-15",
            SilenceRule.NULLITY_REVIEW_REQUEST to "2026-07-15",
        )
        for ((rule, expires) in expected) {
            val file = ordinary("2026-01-15").copy(rule = rule, term = ResolutionTerm.NamedProcedure)
            val result = file.estimate() as SilenceEstimate.Possible
            assertEquals(date(expires), result.due)
            val positive = rule == SilenceRule.ALZADA_AFTER_SILENCE_NON_EXCLUDED
            assertEquals(if (positive) SilenceEffect.POSITIVE else SilenceEffect.NEGATIVE, result.effect)
        }
    }

    @Test
    fun initialOrderDateAndAppearanceMatterForExOfficio() {
        val order = StartEvidence.InitiationOrder(date("2026-02-14"))
        val filed = ordinary().copy(rule = SilenceRule.RIGHTS_CLAIMANT_APPEARED)
        assertEquals(ReviewIssue.MISSING_START, filed.estimate().issue())
        assertEquals(ReviewIssue.MISSING_START, ordinary().copy(start = order).estimate().issue())
        val rights = filed.copy(start = order)
        val lapse = rights.copy(rule = SilenceRule.SANCTION_OR_ADVERSE_INTERVENTION)
        val rightsResult = rights.estimate() as SilenceEstimate.Possible
        val lapseResult = lapse.estimate() as SilenceEstimate.Possible
        assertEquals(date("2026-05-14"), rightsResult.due)
        assertEquals(SilenceEffect.NEGATIVE, rightsResult.effect)
        assertEquals(SilenceEffect.LAPSE, lapseResult.effect)
        assertNull(rightsResult.certificates)
        assertNull(lapseResult.certificates)
    }

    @Test
    fun missingFutureCalendarDoesNotInventCertificateDates() {
        val dates = SilenceCalendar(date("2026-01-01"), date("2026-05-21"), emptySet())
        val file = ordinary().copy(certificateEntry = date("2026-05-15"))
        val result = file.estimate(dates = dates) as SilenceEstimate.Possible
        val windows = checkNotNull(result.certificates)
        assertEquals(date("2026-05-21"), windows.automatic)
        assertEquals(date("2026-05-15"), windows.requestEntry)
        assertNull(windows.requested)
        val before = file.copy(certificateEntry = date("2026-04-30"))
        assertEquals(ReviewIssue.CERTIFICATE_CHRONOLOGY, before.estimate().issue())
        assertEquals(ReviewIssue.CERTIFICATE_CHRONOLOGY, file.estimate("2026-05-10").issue())
    }
}
