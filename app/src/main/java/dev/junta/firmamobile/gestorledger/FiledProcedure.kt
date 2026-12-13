package dev.junta.firmamobile.gestorledger

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

private const val MAX_PROCEDURE = 256
private const val MAX_AUTHORITY = 128
private const val MAX_DIGITS = 24
private const val MAX_SCALE = 12
private const val CENTS = 2
private val EURO_LIMIT = BigDecimal("1000000000000")
private val REFERENCE = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,95}")
private val CSV_CODE = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")
private val PROFILE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

internal fun checkProfile(profileId: String) = require(PROFILE.matches(profileId))

/** The opaque profile ID is case-sensitive; a receipt reference alone never identifies a filing. */
internal data class FilingKey(val profileId: String, val reference: String) {
    init {
        checkProfile(profileId)
        require(REFERENCE.matches(reference))
    }

    override fun toString(): String = "FilingKey(redacted)"
}

internal enum class FilingStatus(val spanish: String) {
    UNKNOWN("Sin confirmar"),
    SUBMITTED("Presentado"),
    PROCESSING("En trámite"),
    ACTION_REQUIRED("Requiere actuación"),
    ACCEPTED("Aceptado"),
    REJECTED("Rechazado"),
    WITHDRAWN("Desistido"),
    CLOSED("Cerrado"),
}

/**
 * Observations supplied by the caller, not proof of receipt or acceptance. A Código Seguro de
 * Verificación is optional, case-sensitive and never used to infer status. Null EUR means unknown,
 * not zero. Permit credits, but reject sub-cent values rather than changing a recorded amount.
 */
internal data class FiledProcedure(
    val key: FilingKey,
    val submittedAt: Instant,
    val authority: String,
    val procedure: String,
    val status: FilingStatus,
    val amountEur: BigDecimal? = null,
    val verificationCode: String? = null,
) {
    init {
        checkLabel(authority, MAX_AUTHORITY)
        checkLabel(procedure, MAX_PROCEDURE)
        require(verificationCode == null || CSV_CODE.matches(verificationCode))
        amountEur?.let { amount ->
            require(amount.scale() in -MAX_SCALE..MAX_SCALE && amount.precision() <= MAX_DIGITS)
            require(amount.abs() < EURO_LIMIT)
            require(amount.compareTo(amount.setScale(CENTS, RoundingMode.HALF_UP)) == 0)
        }
    }

    internal fun decimalEuros(): String? = amountEur?.setScale(CENTS, RoundingMode.HALF_UP)?.toPlainString()

    override fun toString(): String = "FiledProcedure(redacted)"
}

private fun checkLabel(text: String, limit: Int) {
    require(text.length in 1..limit)
    require(text.any { !it.isWhitespace() && it.category != CharCategory.FORMAT })
    require(text.none { it.isISOControl() && it !in "\t\r\n" })
    require(Charsets.UTF_8.newEncoder().canEncode(text))
}
