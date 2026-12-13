package dev.junta.firmamobile.apoderamiento

import java.time.LocalDate
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

internal class ApoderamientoTrackerTest {
    private val today = LocalDate.of(2028, 2, 29)
    private val grant = PowerRef(Registry.REA_AGE, UUID(0, 77))
    private val parties = Parties(UUID(0, 1), UUID(0, 2))
    private val filing = Procedure("TX-12", Purpose.FILING)
    private val notice = Procedure("NT-2", Purpose.COMMUNICATIONS_OR_NOTIFICATIONS)
    private val request = PowerRequest(grant, parties, "BODY-7", filing)
    private val terms = RegisteredTerms(
        parties,
        "BODY-7",
        setOf(filing),
        Term(today.minusYears(1), today.minusMonths(1), today.plusDays(7)),
        Acceptance.CONFIRMED,
    )

    @Test
    fun recordedRevocationBeatsNewerActiveCopiesPendingAcceptanceAndExpiryOnlyForItsOwnGrant() {
        val revoked = snapshot(on = today.minusDays(2), standing = Standing.REVOKED, details = null)
        val active = snapshot()
        val expired = snapshot(
            details = terms.copy(
                acceptance = Acceptance.PENDING,
                term = terms.term.copy(validThrough = today.minusDays(1)),
            ),
        )
        for (copy in listOf(active, expired)) {
            for (observations in listOf(listOf(copy, revoked), listOf(revoked, copy))) {
                val review = ApoderamientoTracker.review(request, observations, today)
                assertEquals(Finding.REVOKED, review.finding)
                assertNull(review.expiry)
            }
        }
        val invalid = request.copy(procedure = filing.copy(code = "*"))
        assertEquals(Finding.REVOKED, result(invalid, listOf(revoked)))
        val separate = snapshot(ref = grant.copy(localId = UUID(0, 78)), standing = Standing.REVOKED)
        val assessment = ApoderamientoTracker.review(request, listOf(separate, active), today)
        assertEquals(Finding.LISTED_IN_SNAPSHOT, assessment.finding)
    }

    @Test
    fun fullIdentityAndJurisdictionMustMatchAndProcedureCodesAreOpaque() {
        val swapped = Parties(parties.representative, parties.principal)
        val alternate = UUID(0, 46)
        for (other in listOf(swapped, parties.copy(principal = alternate), parties.copy(representative = alternate))) {
            assertEquals(Finding.OTHER_PARTIES, result(request.copy(parties = other)))
        }
        for (authority in listOf("BODY-70", "body-7", "BODY")) {
            assertEquals(Finding.OTHER_AUTHORITY, result(request.copy(authority = authority)))
        }
        for (code in listOf("TX-1", "TX-012", "TX-123", "tx-12", "TX-12.X")) {
            assertEquals(Finding.PROCEDURE_NOT_LISTED, result(request.copy(procedure = filing.copy(code = code))))
        }
        assertEquals(Finding.PROCEDURE_NOT_LISTED, result(request.copy(procedure = notice)))
        val otherRegistry = grant.copy(registry = Registry.AEAT)
        assertEquals(Finding.NO_RECORD, result(request.copy(ref = otherRegistry)))
        val unrelated = snapshot(ref = otherRegistry, standing = Standing.REVOKED)
        assertEquals(Finding.LISTED_IN_SNAPSHOT, result(records = listOf(unrelated, snapshot())))
    }

    @Test
    fun wildcardsFormattingControlsAndMissingPartyHandlesNeverMatch() {
        for (invalid in listOf("", "*", "TX-*", " TX-12", "TX-12\n", "ＴX-12", "TX-\u202e12", "T".repeat(65))) {
            val code = filing.copy(code = invalid)
            assertEquals(Finding.INVALID_REQUEST, result(request.copy(procedure = code)))
            assertEquals(Finding.INVALID_REQUEST, result(request.copy(authority = invalid)))
            assertEquals(Finding.INCOMPLETE_RECORD, resultWith(terms.copy(procedures = setOf(filing, code))))
        }
        val nil = UUID(0, 0)
        assertEquals(Finding.INVALID_REQUEST, result(request.copy(ref = grant.copy(localId = nil))))
        for (other in listOf(Parties(nil, parties.principal), parties.copy(representative = parties.principal))) {
            assertEquals(Finding.INVALID_REQUEST, result(request.copy(parties = other)))
            assertEquals(Finding.INCOMPLETE_RECORD, resultWith(terms.copy(parties = other)))
        }
    }

    @Test
    fun acceptanceDependsOnWholeScopeAndRegistryNotTheSelectedFilingAlone() {
        for (register in Registry.entries) {
            for (acceptance in Acceptance.entries) {
                for (notifications in listOf(false, true)) {
                    val codes = if (notifications) setOf(filing, notice) else setOf(filing)
                    val details = terms.copy(acceptance = acceptance, procedures = codes)
                    val expected = expectedAcceptance(register, acceptance, notifications)
                    val ref = grant.copy(registry = register)
                    val records = listOf(snapshot(ref = ref, details = details))
                    for (procedure in codes) {
                        val task = request.copy(ref = ref, procedure = procedure)
                        assertEquals("$register/$acceptance/$notifications", expected, result(task, records))
                    }
                }
            }
        }
    }

    @Test
    fun notificationPowerCannotBeMislabeledOrAppearAsBothOrdinaryAndNotification() {
        val ref = grant.copy(registry = Registry.AEAT)
        val code = filing.copy(code = "GENERALNOT")
        val task = request.copy(ref = ref, procedure = code)
        val power = terms.copy(procedures = setOf(code), acceptance = Acceptance.NOT_REQUIRED)
        assertEquals(Finding.INCOMPLETE_RECORD, result(task, listOf(snapshot(ref, details = power))))
        val duplicate = setOf(filing, notice.copy(code = filing.code))
        assertEquals(Finding.INCOMPLETE_RECORD, resultWith(terms.copy(procedures = duplicate)))
        assertEquals(Finding.INCOMPLETE_RECORD, resultWith(terms.copy(procedures = emptySet())))
        val uncertain = filing.copy(purpose = Purpose.UNKNOWN)
        assertEquals(Finding.INVALID_REQUEST, result(request.copy(procedure = uncertain)))
        assertEquals(Finding.INCOMPLETE_RECORD, resultWith(terms.copy(procedures = setOf(uncertain))))
    }

    @Test
    fun selfReportedFutureAbsentOrPendingEvidenceNeverProducesAPositiveProjection() {
        val unverified = Evidence.UNVERIFIED
        val later = snapshot(on = today.plusDays(1))
        val cases = listOf(
            emptyList<PowerSnapshot>() to Finding.NO_RECORD,
            listOf(snapshot(evidence = unverified)) to Finding.UNVERIFIED,
            listOf(snapshot(evidence = unverified, standing = Standing.REVOKED)) to Finding.UNVERIFIED,
            listOf(later, snapshot()) to Finding.CONFLICT,
            listOf(snapshot(details = null)) to Finding.INCOMPLETE_RECORD,
            listOf(snapshot(standing = Standing.UNKNOWN)) to Finding.CHECK_WITH_REGISTER,
            listOf(snapshot(standing = Standing.WITHDRAWAL_PENDING)) to Finding.CHECK_WITH_REGISTER,
        )
        for ((history, finding) in cases) {
            val review = ApoderamientoTracker.review(request, history, today)
            assertEquals(finding, review.finding)
            assertEquals(Projection.UNKNOWN, review.finding.projection)
            assertNull(review.expiry)
        }
        val pending = snapshot(standing = Standing.PENDING_REGISTRATION, details = null)
        assertEquals(Finding.PENDING_REGISTRATION, result(records = listOf(pending)))
        val renounced = snapshot(on = today.minusWeeks(1), standing = Standing.RENOUNCED, details = null)
        assertEquals(Finding.RENOUNCED, result(records = listOf(renounced, snapshot())))
    }

    @Test
    fun conflictsAreNotResolvedByInputOrderOrByBorrowingTermsFromOlderEntries() {
        val older = snapshot(on = today.minusDays(1))
        val active = snapshot()
        val incompatible = snapshot(details = terms.copy(acceptance = Acceptance.PENDING))
        assertEquals(Finding.CONFLICT, result(records = listOf(active, incompatible)))
        assertEquals(Finding.CONFLICT, result(records = listOf(incompatible, active)))
        val different = terms.copy(parties = parties.copy(representative = UUID(0, 345)))
        val reassigned = snapshot(on = today.minusDays(2), details = different)
        assertEquals(Finding.CONFLICT, result(records = listOf(active, reassigned)))
        assertEquals(Finding.INCOMPLETE_RECORD, result(records = listOf(older, snapshot(details = null))))
        assertEquals(Finding.PENDING_ACCEPTANCE, result(records = listOf(incompatible, older)))
        assertEquals(Finding.LISTED_IN_SNAPSHOT, result(records = listOf(older, active, snapshot())))
    }

    @Test
    fun staleRecordCanRemindWithoutIndicatingCurrentCoverage() {
        val checked = today.minusWeeks(2)
        val review = ApoderamientoTracker.review(request, listOf(snapshot(on = checked)), today)
        assertEquals(Finding.STALE, review.finding)
        assertEquals(Projection.UNKNOWN, review.finding.projection)
        val expiry = requireNotNull(review.expiry)
        assertEquals(checked, expiry.checkedOn)
        assertEquals(ExpiryWarning.WITHIN_SEVEN_DAYS, expiry.warning)
        val wrongTask = request.copy(authority = "OTHER")
        assertNull(ApoderamientoTracker.review(wrongTask, listOf(snapshot(on = checked)), today).expiry)
    }

    @Test
    fun registrationExtensionUsesCalendarYearsAndCannotBeFutureInconsistentOrOpenEnded() {
        val end = today.plusYears(5)
        val term = Term(today, today, end)
        assertEquals(Finding.LISTED_IN_SNAPSHOT, resultWith(terms.copy(term = term)))
        assertEquals(Finding.NOT_STARTED, resultWith(terms.copy(term = term.copy(validFrom = today.plusDays(1)))))
        val invalid = listOf(
            term.copy(validThrough = end.plusDays(1)),
            term.copy(validThrough = today.minusDays(1)),
            term.copy(validFrom = today.minusDays(1)),
            term.copy(validThrough = LocalDate.MAX),
            term.copy(registeredOn = LocalDate.MIN),
            Term(LocalDate.MAX, LocalDate.MAX, LocalDate.MAX),
            Term(today.plusDays(1), today.plusDays(1), end),
        )
        for (bad in invalid) assertEquals(Finding.INCOMPLETE_RECORD, resultWith(terms.copy(term = bad)))
    }

    @Test
    fun historyAndScopeAreBoundedAndSnapshotDoesNotRetainCallersMutableSet() {
        val mutable = mutableSetOf(filing)
        val captured = snapshot(details = terms.copy(procedures = mutable))
        mutable.clear()
        mutable += notice
        assertEquals(Finding.LISTED_IN_SNAPSHOT, result(records = listOf(captured)))
        assertEquals(Finding.PROCEDURE_NOT_LISTED, result(request.copy(procedure = notice), listOf(captured)))
        val many = (0..4096).map { filing.copy(code = "P-$it") }.toSet()
        assertEquals(Finding.INCOMPLETE_RECORD, resultWith(terms.copy(procedures = many)))
        assertEquals(Finding.INCOMPLETE_RECORD, result(records = List(4097) { captured }))
        for (record in listOf(parties, grant, request, captured, terms, filing)) {
            assertFalse(record.toString().contains(parties.principal.toString()))
            assertFalse(record.toString().contains(grant.localId.toString()))
            assertFalse(record.toString().contains(filing.code))
            assertFalse(record.toString().contains(terms.authority))
        }
    }

    @Test
    fun deterministicPermutationsOfCompetingEvidenceNeverOverrideEffectiveRevocation() {
        val random = Random(420042)
        val tombstone = snapshot(standing = Standing.REVOKED, on = today.minusMonths(1), details = null)
        repeat(500) {
            val conflicting = List(8) {
                snapshot(
                    on = today.plusDays(random.nextLong(-8, 3)),
                    evidence = Evidence.entries.random(random),
                    standing = Standing.entries.random(random),
                    details = terms.copy(acceptance = Acceptance.entries.random(random)),
                )
            }
            val history = (conflicting + tombstone).shuffled(random)
            val review = ApoderamientoTracker.review(request, history, today)
            assertEquals(Finding.REVOKED, review.finding)
            assertEquals(Projection.NOT_COVERED, review.finding.projection)
            assertNull(review.expiry)
        }
    }

    @Test
    fun seededCalendarWindowsIncludeExpirationDayAndNeverDuplicateThresholds() {
        val random = Random(423071)
        val epoch = LocalDate.of(1999, 12, 31)
        repeat(200) {
            val date = epoch.plusDays(random.nextLong(50000))
            for (remaining in listOf(-1L, 0L, 1L, 2L, 6L, 7L, 8L, 29L, 30L, 31L, 400L)) {
                val term = Term(date.minusYears(1), date.minusDays(1), date.plusDays(remaining))
                val observation = snapshot(on = date, details = terms.copy(term = term))
                val review = ApoderamientoTracker.review(request, listOf(observation), date)
                if (remaining < 0) {
                    assertEquals(Finding.EXPIRED, review.finding)
                    assertNull(review.expiry)
                } else {
                    assertEquals(Finding.LISTED_IN_SNAPSHOT, review.finding)
                    val expiry = requireNotNull(review.expiry)
                    assertEquals(remaining, expiry.daysLeft)
                    assertEquals(window(remaining), expiry.warning)
                }
            }
        }
    }

    private fun window(days: Long) = when {
        days > 30 -> ExpiryWarning.NONE
        days > 7 -> ExpiryWarning.WITHIN_THIRTY_DAYS
        days > 1 -> ExpiryWarning.WITHIN_SEVEN_DAYS
        days > 0 -> ExpiryWarning.TOMORROW
        else -> ExpiryWarning.TODAY
    }

    private fun expectedAcceptance(register: Registry, acceptance: Acceptance, notices: Boolean): Finding {
        val acceptable = when {
            register == Registry.REA_AGE -> setOf(Acceptance.RECORDED_TACIT_REA, Acceptance.CONFIRMED)
            notices -> setOf(Acceptance.CONFIRMED)
            else -> setOf(Acceptance.CONFIRMED, Acceptance.NOT_REQUIRED)
        }
        return when (acceptance) {
            in acceptable -> Finding.LISTED_IN_SNAPSHOT
            Acceptance.PENDING -> Finding.PENDING_ACCEPTANCE
            else -> Finding.CHECK_WITH_REGISTER
        }
    }

    private fun resultWith(registered: RegisteredTerms) = result(records = listOf(snapshot(details = registered)))

    private fun result(
        task: PowerRequest = request,
        records: List<PowerSnapshot> = listOf(snapshot()),
    ) = ApoderamientoTracker.review(task, records, today).finding

    private fun snapshot(
        ref: PowerRef = grant,
        on: LocalDate = today,
        standing: Standing = Standing.REGISTERED,
        details: RegisteredTerms? = terms,
        evidence: Evidence = Evidence.VERIFIED_REGISTER,
    ) = PowerSnapshot(ref, on, evidence, standing, details)
}
