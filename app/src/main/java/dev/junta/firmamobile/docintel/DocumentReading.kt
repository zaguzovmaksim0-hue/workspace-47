package dev.junta.firmamobile.docintel

/** An exact heading, not an assertion about issuer, validity or notification. */
internal enum class OfficialHeading {
    FILING_RECEIPT, PAYMENT_RECEIPT, REQUIREMENT, NOTIFICATION, DECISION, CERTIFICATE,
}

internal enum class OfficialField { CSV, CVE, REGISTRATION, CASE_NUMBER, NRC }

internal class OfficialReference(val field: OfficialField, val page: Int, val value: String) {
    override fun toString(): String = "OfficialReference($field, page=$page)"
}

internal enum class TermUnit { WORKING_DAYS, CALENDAR_DAYS, MONTHS, UNSPECIFIED_DAYS }
internal enum class TermAnchor { NOTIFICATION, PUBLICATION }

internal class LiteralTerm(
    val page: Int,
    val amount: Int,
    val unit: TermUnit,
    val phrase: String,
    val anchor: TermAnchor?,
) {
    init {
        require(page in 1..PdfLimits.PAGES && amount in 1..MAX_AMOUNT)
        require(unit != TermUnit.MONTHS || amount <= MAX_MONTHS)
    }

    private companion object {
        const val MAX_AMOUNT = 365
        const val MAX_MONTHS = 12
    }

    override fun toString(): String = "LiteralTerm(page=$page, unit=$unit)"
}

internal sealed interface DocumentReading {
    class Unavailable(val reason: PdfRead.Refusal) : DocumentReading

    /** Nothing here names a file, a person, an address, or an inferred legal start date. */
    class Summary(
        val coverage: PdfRead.Complete,
        val heading: OfficialHeading?,
        val references: List<OfficialReference>,
        val terms: List<LiteralTerm>,
        val omitted: Boolean,
        val possibleException: Boolean,
    ) : DocumentReading
}
