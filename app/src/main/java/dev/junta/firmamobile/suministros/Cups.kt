package dev.junta.firmamobile.suministros

import java.math.BigInteger
import java.util.Locale

/** Assignment codes, not a register of current distributors, retailers or owners (CNMC SICILIA, table 1). */
internal enum class Distributor(val code: String, val label: String) {
    IBERDROLA("0021", "Iberdrola · i-DE"),
    ENDESA("0031", "Endesa · e-distribución"),
    UNION_FENOSA("0022", "Unión Fenosa · UFD"),
    HIDROCANTABRICO("0026", "Hidrocantábrico · E-REDES"),
    VIESGO("0027", "Viesgo")
}

/**
 * Spanish electricity CUPS (BOE-A-2009-19040, P.O. 10.8 §§4–5).
 * Format + checksum only: even a valid code does not prove a supply exists.
 * The optional point number and type are NOT protected by the checksum.
 */
internal class Cups private constructor(val canonical: String) {
    val distributorCode: String = canonical.substring(COUNTRY_LENGTH, DISTRIBUTOR_END)
    val historicalDistributor: Distributor? = Distributor.entries.find { it.code == distributorCode }
    val suffix: String? = canonical.drop(BASE_LENGTH).ifEmpty { null }

    override fun toString(): String = "Cups(ES$distributorCode…)"

    companion object {
        private const val COUNTRY_LENGTH = 2
        private const val DISTRIBUTOR_END = 6
        private const val BASE_LENGTH = 20
        private const val MAX_INPUT = 64
        private const val ALPHABET = "TRWAGMYFPDXBNJZSQVHLCKE"
        private val modulus = BigInteger("529")
        private val pattern = Regex("ES([0-9]{16})([A-Z]{2})(?:[0-9][FPRCXYZ])?")

        /** Accept spaces as in the BOE examples, never fold Unicode lookalikes into valid ASCII. */
        fun parse(input: String): Cups? {
            if (input.length > MAX_INPUT || input.any { it !in ' '..'~' }) return null
            val code = input.replace(" ", "").uppercase(Locale.ROOT)
            return pattern.matchEntire(code)?.let { match ->
                val (digits, check) = match.destructured
                if (checksum(digits) == check) Cups(code) else null
            }
        }

        private fun checksum(digits: String): String {
            val residue = BigInteger(digits).mod(modulus).toInt()
            val first = ALPHABET[residue / ALPHABET.length]
            val second = ALPHABET[residue % ALPHABET.length]
            return "$first$second"
        }
    }
}
