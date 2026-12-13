package dev.junta.firmamobile.exforms

internal enum class NieRequest { ASSIGNMENT, CERTIFICATE }
internal enum class ResidenceProof { RESIDENT, NON_RESIDENT }
internal enum class NieReason { ECONOMIC, PROFESSIONAL, SOCIAL, OTHER }
internal enum class NieOffice { IMMIGRATION, POLICE, CONSULATE }
internal enum class Situation { STAY, RESIDENCE }

/** EX-15 sections 4.1–4.4. A null answer means the person hasn't checked for a previous NIE. */
internal data class Ex15(
    val documents: Set<NieRequest>,
    val certificates: Set<ResidenceProof> = emptySet(),
    val reasons: Set<NieReason>,
    val reasonSpecified: Boolean,
    val offices: Set<NieOffice>,
    val situations: Set<Situation>,
    val alreadyHasNie: Boolean? = null,
) : ExRequest {
    override fun toString() = "Ex15(redacted)"
}

// RD 1155/2024 arts. 205–206: https://www.boe.es/buscar/act.php?id=BOE-A-2024-24099
// The section 4.4 footnote is missing from the model; don't require a stay in Spain at a consulate.
internal fun MutableSet<ExIssue>.checkNie(form: Ex15): FeeAdvice {
    val document = form.documents.singleOrNull()
    val office = form.offices.singleOrNull()
    val consulate = office == NieOffice.CONSULATE
    if (document == null) add(ExIssue.NIE_DOCUMENT)
    if (office == null) add(ExIssue.NIE_OFFICE)
    val assignment = document == NieRequest.ASSIGNMENT
    checkSituationAndReason(form, consulate, assignment)
    if (assignment) checkAssignment(form)
    if (document == NieRequest.CERTIFICATE) checkProof(form)
    return when {
        consulate -> NoSelection.CONSULATE
        assignment -> PoliceItem.NIE_ASSIGNMENT
        document == NieRequest.CERTIFICATE -> PoliceItem.RESIDENCE_PROOF
        else -> NoSelection.CHECK_FORM
    }
}

private fun MutableSet<ExIssue>.checkSituationAndReason(form: Ex15, consulate: Boolean, assignment: Boolean) {
    if (form.situations.size > 1 || (!consulate && form.situations.isEmpty())) add(ExIssue.NIE_SITUATION)
    if (form.reasons.size != 1) add(ExIssue.NIE_REASON)
    if ((assignment || NieReason.OTHER in form.reasons) && !form.reasonSpecified) add(ExIssue.NIE_EXPLANATION)
}

private fun MutableSet<ExIssue>.checkAssignment(form: Ex15) {
    if (form.certificates.isNotEmpty()) add(ExIssue.NIE_PROOF)
    when {
        form.alreadyHasNie == true -> add(ExIssue.EXISTING_NIE)
        form.alreadyHasNie == null || Situation.RESIDENCE in form.situations -> add(ExIssue.CHECK_NIE)
    }
}

private fun MutableSet<ExIssue>.checkProof(form: Ex15) {
    if (form.certificates.size != 1) add(ExIssue.NIE_PROOF)
    val residentMismatch = ResidenceProof.RESIDENT in form.certificates && Situation.STAY in form.situations
    val nonResidentMismatch = ResidenceProof.NON_RESIDENT in form.certificates && Situation.RESIDENCE in form.situations
    if (residentMismatch || nonResidentMismatch) add(ExIssue.PROOF_CONFLICT)
}

internal enum class CardIssue { FIRST, RENEWAL, DUPLICATE }
internal enum class Filing { POLICE_IN_PERSON, ONLINE, PUBLIC_REGISTER, UNDECIDED }

/**
 * Classify the grant itself, never just the card. ORDINARY excludes special headings 4.1 and 4.4–4.7,
 * and covers only temporary residence, stay and cross-border permits. Unknown is not ordinary.
 */
internal enum class Permit {
    ORDINARY_INITIAL, ORDINARY_RENEWED, LONG_TERM, SPANISH_FAMILY_TEMPORARY, SPECIAL_ART_4_4,
    PUBLIC_GUARDIAN, OTHER_OR_UNKNOWN,
}

internal data class Ex17(val issues: Set<CardIssue>, val permit: Permit, val filing: Filing) : ExRequest {
    override fun toString() = "Ex17(redacted)"
}

// EX-17 p.1 (personal filing), §4.1; RD 1155/2024 art. 209.9: replacement is not a renewal.
internal fun MutableSet<ExIssue>.checkCard(form: Ex17): FeeAdvice {
    val mark = form.issues.singleOrNull()
    if (form.filing != Filing.POLICE_IN_PERSON) add(ExIssue.PERSONAL_TIE)
    if (mark == null) add(ExIssue.TIE_ISSUE)
    return when (mark) {
        null -> NoSelection.CHECK_FORM
        CardIssue.DUPLICATE -> NoSelection.DUPLICATE
        else -> cardFee(form.permit, mark)
    }
}

private fun MutableSet<ExIssue>.cardFee(permit: Permit, mark: CardIssue): FeeAdvice {
    val wrongStart = permit == Permit.ORDINARY_INITIAL && mark == CardIssue.RENEWAL
    val wrongRenewal = permit == Permit.ORDINARY_RENEWED && mark == CardIssue.FIRST
    if (wrongStart || wrongRenewal) add(ExIssue.PERMIT_MISMATCH)
    return when (permit) {
        Permit.ORDINARY_INITIAL -> PoliceItem.INITIAL
        Permit.ORDINARY_RENEWED -> PoliceItem.RENEWED
        Permit.LONG_TERM -> PoliceItem.LONG_TERM
        Permit.SPANISH_FAMILY_TEMPORARY -> PoliceItem.SPANISH_FAMILY
        Permit.SPECIAL_ART_4_4 -> PoliceItem.SPECIAL
        Permit.PUBLIC_GUARDIAN -> NoSelection.PUBLIC_GUARDIAN
        Permit.OTHER_OR_UNKNOWN -> NoSelection.CHECK_PERMIT
    }
}
