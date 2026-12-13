package dev.junta.firmamobile.apoderamiento

import java.time.LocalDate
import java.util.Collections
import java.util.UUID

internal enum class Registry { REA_AGE, AEAT, SEGURIDAD_SOCIAL }

/** Opaque local handles only. Keep the same key across observations; assign a new key to a new power. */
internal data class PowerRef(val registry: Registry, val localId: UUID) {
    override fun toString() = "PowerRef($registry)"
}

internal data class Parties(val principal: UUID, val representative: UUID) {
    override fun toString() = "Parties(redacted)"
}

internal enum class Purpose { FILING, COMMUNICATIONS_OR_NOTIFICATIONS, UNKNOWN }

internal data class Procedure(val code: String, val purpose: Purpose) {
    override fun toString() = "Procedure($purpose)"
}

internal data class PowerRequest(
    val ref: PowerRef,
    val parties: Parties,
    val authority: String,
    val procedure: Procedure,
) {
    override fun toString() = "PowerRequest(${ref.registry})"
}

/** Current registration or extension. The caller supplies civil dates from that registry, inclusive. */
internal data class Term(val registeredOn: LocalDate, val validFrom: LocalDate, val validThrough: LocalDate)

internal enum class Standing {
    REGISTERED, PENDING_REGISTRATION, REVOKED, RENOUNCED, WITHDRAWAL_PENDING, UNKNOWN,
}

internal enum class Acceptance {
    CONFIRMED, RECORDED_TACIT_REA, NOT_REQUIRED, PENDING, UNKNOWN,
}

/**
 * Exact, complete set for one authority, including notification rights, not just the queried procedure.
 * Importers must first expand a general or group power from authoritative evidence. Never infer by prefix.
 * Omit the terms when expansion, exclusions or additional requirements have not been established.
 */
internal data class RegisteredTerms(
    val parties: Parties,
    val authority: String,
    val procedures: Set<Procedure>,
    val term: Term,
    val acceptance: Acceptance,
) {
    override fun toString() = "RegisteredTerms(redacted)"
}

internal enum class Evidence { VERIFIED_REGISTER, UNVERIFIED }

/**
 * VERIFIED_REGISTER is a precondition supplied by a trusted importer, NOT a user checkbox.
 * It covers the source, handle binding, full effective scope and standing, including any declarations
 * required of organisations. The tracker cannot authenticate an extract or contact a register.
 * REVOKED and RENOUNCED mean effective entries, not a request awaiting registration.
 */
internal class PowerSnapshot(
    val ref: PowerRef,
    val checkedOn: LocalDate,
    val evidence: Evidence,
    val standing: Standing,
    details: RegisteredTerms?,
) {
    val terms: RegisteredTerms? = details?.takeIf { it.procedures.size in 1..MAX_PROCEDURES }
        ?.let { it.copy(procedures = Collections.unmodifiableSet(it.procedures.toSet())) }

    private companion object {
        const val MAX_PROCEDURES = 4096
    }
}
