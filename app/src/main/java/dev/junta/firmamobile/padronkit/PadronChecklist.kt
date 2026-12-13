package dev.junta.firmamobile.padronkit

/** Only the city, not the rest of Málaga province, uses the 16 June 2026 municipal annex below. */
internal enum class PadronScope { GENERAL, MALAGA_CITY }

/** ROOM means a separately rented room with unrelated occupants, not an ordinary shared household. */
internal enum class Housing { OWNER, HOME_TENANT, ROOM_WITH_CONTRACT, ROOM_WITHOUT_CONTRACT, HOSTED }

/** Other people already on the register at this address, excluding those applying now. */
internal enum class Residents { NONE, FORMER_ONLY, ADULT_WITH_TITLE, ADULT_WITHOUT_TITLE, UNKNOWN }

/** One case per child. Use OTHER for unclear family circumstances or independent minors. */
internal enum class ChildCase(val guidance: PadronStep?) {
    NONE(null),
    BOTH_PARENTS(PadronStep.BOTH_SIGN),
    ONE_PARENT(PadronStep.CONSENT_OR_COURT),
    NO_CONSENT_NO_CUSTODY_ORDER(PadronStep.CHECK_ANNEX_I),
    NO_CONSENT_SOLE_CUSTODY(PadronStep.CHECK_ANNEX_II),
    SHARED_CUSTODY_NO_ADDRESS(PadronStep.AGREEMENT_OR_NEW_ORDER),
    COURT_SPECIFIES_ADDRESS(PadronStep.ADDRESS_ORDER),
    GUARDIAN(PadronStep.GUARDIAN_ORDER),
    SEPARATE_ADDRESS(PadronStep.SEPARATE_ADDRESS_REVIEW),
    OTHER(PadronStep.SPECIAL_CASE_REVIEW),
}

/**
 * Offline guide for an alta or address change at an actual habitual residence.
 * Use the child's accompanying household for housing evidence. Not a neonatal registration,
 * institutional placement or no-fixed-address flow. No claim of acceptance by the municipality.
 */
internal fun padronChecklist(
    housing: Housing,
    residents: Residents,
    child: ChildCase = ChildCase.NONE,
    scope: PadronScope = PadronScope.GENERAL,
): List<PadronStep> = buildList {
    add(PadronStep.HABITUAL_ADDRESS)
    val malaga = scope == PadronScope.MALAGA_CITY
    add(if (malaga) PadronStep.MALAGA_FORM else PadronStep.CHECK_LOCAL_FORM)
    add(PadronStep.IDENTITY)
    // INE 29/04/2026, enquiry 3: a room can have independent evidence despite other registrations.
    when (housing) {
        Housing.ROOM_WITH_CONTRACT -> {
            add(PadronStep.ROOM_CONTRACT)
            if (malaga) add(PadronStep.MALAGA_CHECK_ROOM_ANNEX)
        }
        Housing.ROOM_WITHOUT_CONTRACT -> {
            add(PadronStep.ROOM_LANDLORD)
            if (malaga) add(PadronStep.MALAGA_AUTHORIZER_ID)
        }
        else -> addHouseholdSteps(housing, residents, malaga)
    }
    add(PadronStep.ALTERNATIVE_EVIDENCE)
    child.guidance?.let {
        add(PadronStep.CHILD_DOCUMENTS)
        add(it)
    }
}

// BOE-A-2020-4784 §3.1: active co-residents, not the mere existence of old registrations.
private fun MutableList<PadronStep>.addHouseholdSteps(housing: Housing, residents: Residents, malaga: Boolean) {
    when (residents) {
        Residents.ADULT_WITH_TITLE -> {
            add(PadronStep.REGISTERED_ADULT)
            if (malaga) add(PadronStep.MALAGA_AUTHORIZER_ID)
            return
        }
        Residents.ADULT_WITHOUT_TITLE -> addHolderSteps(malaga, PadronStep.MALAGA_TWO_SIGNATURES)
        Residents.UNKNOWN -> add(PadronStep.CHECK_OCCUPANCY)
        Residents.FORMER_ONLY, Residents.NONE -> {
            if (residents == Residents.FORMER_ONLY) add(PadronStep.EXPLAIN_PREVIOUS_OCCUPANTS)
            if (housing == Housing.HOSTED) addHolderSteps(malaga, PadronStep.MALAGA_HOLDER)
        }
    }
    // Clarifying occupancy does not replace the applicant's own proof of ownership or tenancy.
    when (housing) {
        Housing.OWNER -> add(PadronStep.PROPERTY)
        Housing.HOME_TENANT -> addLeaseSteps(malaga)
        else -> Unit
    }
}

private fun MutableList<PadronStep>.addLeaseSteps(malaga: Boolean) {
    add(PadronStep.LEASE_AND_RECEIPT)
    if (malaga) {
        add(PadronStep.MALAGA_UTILITIES)
        add(PadronStep.MALAGA_LANDLORD_PROOF)
    }
}

private fun MutableList<PadronStep>.addHolderSteps(malaga: Boolean, holderStep: PadronStep) {
    if (malaga) {
        add(holderStep)
        add(PadronStep.MALAGA_AUTHORIZER_ID)
    } else {
        add(PadronStep.CHECK_HOLDER)
    }
}
