package dev.junta.firmamobile.apoderamiento

import java.time.LocalDate
import java.util.UUID

/**
 * Offline preflight for ONE power, not a decision about a person's authority (Ley 39/2015, arts. 5–6).
 * The caller supplies all observations for that power. Collection order never breaks ties. Require today's
 * evidence for a positive projection: this conservative freshness policy is not a statutory validity period.
 */
internal object ApoderamientoTracker {
    fun review(
        request: PowerRequest,
        history: Collection<PowerSnapshot>,
        referenceDate: LocalDate,
    ): PowerReview {
        if (history.size > MAX_OBSERVATIONS) return PowerReview(Finding.INCOMPLETE_RECORD)
        val records = history.filter { it.ref == request.ref }
        return validateHistory(request, records, referenceDate)?.let { PowerReview(it) }
            ?: assess(request, records.maxBy { it.checkedOn }, referenceDate)
    }

    // Effective withdrawals are terminal for this key, even if another copy looks newer.
    private fun validateHistory(
        request: PowerRequest,
        records: List<PowerSnapshot>,
        today: LocalDate,
    ): Finding? {
        val known = records.filter { it.evidence == Evidence.VERIFIED_REGISTER && it.checkedOn <= today }
        return when {
            request.ref.localId == NIL -> Finding.INVALID_REQUEST
            known.any { it.standing == Standing.REVOKED } -> Finding.REVOKED
            known.any { it.standing == Standing.RENOUNCED } -> Finding.RENOUNCED
            !request.wellFormed() -> Finding.INVALID_REQUEST
            records.isEmpty() -> Finding.NO_RECORD
            records.any { it.checkedOn > today } -> Finding.CONFLICT
            records.any { it.evidence != Evidence.VERIFIED_REGISTER } -> Finding.UNVERIFIED
            conflictingRecords(known) -> Finding.CONFLICT
            else -> null
        }
    }

    private fun conflictingRecords(known: List<PowerSnapshot>): Boolean {
        val latest = known.maxBy { it.checkedOn }
        val changedParties = known.mapNotNull { it.terms?.parties }.distinct().size > 1
        return changedParties || known.any {
            it.checkedOn == latest.checkedOn && (it.standing != latest.standing || it.terms != latest.terms)
        }
    }

    private fun assess(request: PowerRequest, record: PowerSnapshot, today: LocalDate): PowerReview {
        val details = record.terms
        val result = when {
            record.standing == Standing.PENDING_REGISTRATION -> Finding.PENDING_REGISTRATION
            record.standing != Standing.REGISTERED -> Finding.CHECK_WITH_REGISTER
            details == null -> Finding.INCOMPLETE_RECORD
            else -> details.assessCoverage(request, record.checkedOn, today)
        }
        val expiry = details?.takeIf { result == Finding.LISTED_IN_SNAPSHOT }
            ?.let { PowerExpiry(record.checkedOn, it.term.validThrough, today) }
        return PowerReview(if (record.checkedOn < today) Finding.STALE else result, expiry)
    }

    private fun PowerRequest.wellFormed(): Boolean =
        parties.distinctHandles() && authority.isCode() && procedure.known()

    private const val MAX_OBSERVATIONS = 4096
}

private val NIL = UUID(0, 0)
private val CODE = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")
private const val MAX_CODE_LENGTH = 64
private const val MAX_TERM_YEARS = 5L
private const val LAST_FOUR_DIGIT_YEAR = 9999

private fun Parties.distinctHandles() = principal != representative && principal != NIL && representative != NIL

private fun String.isCode() = length in 1..MAX_CODE_LENGTH && CODE.matches(this)

private fun Procedure.known() = code.isCode() && purpose != Purpose.UNKNOWN

private fun RegisteredTerms.assessCoverage(request: PowerRequest, checkedOn: LocalDate, today: LocalDate): Finding =
    when {
        !consistent(request.ref.registry, checkedOn) -> Finding.INCOMPLETE_RECORD
        parties != request.parties -> Finding.OTHER_PARTIES
        authority != request.authority -> Finding.OTHER_AUTHORITY
        request.procedure !in procedures -> Finding.PROCEDURE_NOT_LISTED
        today > term.validThrough -> Finding.EXPIRED
        today < term.validFrom -> Finding.NOT_STARTED
        else -> assessAcceptance(request.ref.registry)
    }

private fun RegisteredTerms.consistent(registry: Registry, checkedOn: LocalDate): Boolean {
    val distinctCodes = procedures.map { it.code }.toSet().size == procedures.size
    val wrongNoticeKind = registry == Registry.AEAT && procedures.any {
        it.code.equals("GENERALNOT", ignoreCase = true) && it.purpose != Purpose.COMMUNICATIONS_OR_NOTIFICATIONS
    }
    return parties.distinctHandles() && authority.isCode() && term.consistent(checkedOn) &&
        distinctCodes && !wrongNoticeKind && procedures.all { it.known() }
}

private fun Term.consistent(checkedOn: LocalDate): Boolean =
    registeredOn.year > 0 && validThrough.year <= LAST_FOUR_DIGIT_YEAR &&
        registeredOn <= checkedOn && registeredOn <= validFrom && validFrom <= validThrough &&
        validThrough <= registeredOn.plusYears(MAX_TERM_YEARS)

/**
 * REA-AGE: Orden PCM/1384/2021 arts. 5, 7–8 (tacit only on the representative's registered application).
 * Seguridad Social: Orden ISM/189/2021 arts. 6, 8–10 (acceptance if the power includes communications).
 * AEAT: Sede, “Cómo consultar, confirmar, prorrogar y renunciar al apoderamiento recibido” (notifications).
 * A grant that also covers notifications must not pass by requesting only its filing procedure.
 */
private fun RegisteredTerms.assessAcceptance(registry: Registry): Finding {
    val rea = registry == Registry.REA_AGE
    val notices = procedures.any { it.purpose == Purpose.COMMUNICATIONS_OR_NOTIFICATIONS }
    return when {
        acceptance == Acceptance.PENDING -> Finding.PENDING_ACCEPTANCE
        acceptance == Acceptance.CONFIRMED -> Finding.LISTED_IN_SNAPSHOT
        rea && acceptance == Acceptance.RECORDED_TACIT_REA -> Finding.LISTED_IN_SNAPSHOT
        !rea && !notices && acceptance == Acceptance.NOT_REQUIRED -> Finding.LISTED_IN_SNAPSHOT
        else -> Finding.CHECK_WITH_REGISTER
    }
}
