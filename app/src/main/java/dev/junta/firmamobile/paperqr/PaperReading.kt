package dev.junta.firmamobile.paperqr

import java.math.BigDecimal
import java.time.LocalDate

/** UI intent chosen before scanning, never inferred from an arbitrary number or claimed by a URL. */
internal enum class PaperSource {
    UNSPECIFIED, DOCUMENT_CSV, AEAT_NRC, DGT_FEE_BARCODE, DGT_FINE_QR, CLAVE_AUTH_QR,
}

internal enum class PaperWarning {
    UNSAFE_INPUT, UNSUPPORTED_LINK, INVALID_INVOICE, DGT_FINE_NOT_PAYABLE_BY_QR, USE_OFFICIAL_CLAVE_APP,
}

internal enum class ReferenceKind { DOCUMENT_CSV, AEAT_NRC, DGT_FEE }
internal enum class InvoiceSystem { VERI_FACTU, NO_VERI_FACTU }

/**
 * Evidence transcribed from one decoded symbol, never a verified document, payment or identity.
 * No original URL, redirect, navigation action or authentication payload is returned. Revealed fields
 * are sensitive plain text for an explicit local comparison only; never auto-link, persist or log.
 */
internal sealed interface PaperReading {
    data object Unknown : PaperReading

    data class Blocked(val reason: PaperWarning) : PaperReading

    class Reference(val kind: ReferenceKind, private val code: String) : PaperReading {
        fun revealCode(): String = code
        override fun toString() = "Reference($kind, redacted)"
    }

    class Invoice(
        val system: InvoiceSystem,
        private val issuerNif: String,
        private val serial: String,
        val issued: LocalDate,
        val total: BigDecimal,
    ) : PaperReading {
        /** AEAT specification edition, not a version field supplied by the QR. */
        val profileVersion: String get() = "0.5.0"
        fun revealIssuerNif(): String = issuerNif
        fun revealSerial(): String = serial
        override fun toString() = "Invoice($system, redacted)"
    }
}
