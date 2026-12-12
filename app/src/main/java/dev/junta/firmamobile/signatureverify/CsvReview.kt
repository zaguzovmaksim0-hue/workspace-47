package dev.junta.firmamobile.signatureverify

import java.util.Collections

/** Fixed, manual destinations only. No navigation, query, code, file or identifier is sent. */
internal enum class Checker(val officialUrl: String?) {
    AEAT("https://www2.agenciatributaria.gob.es/wlpl/KATA-APLI/cotejo/forms/CotejoSv"),
    SEPE("https://sede.sepe.gob.es/veridoc/"),
    SEGURIDAD_SOCIAL("https://sede.seg-social.gob.es/wps/portal/sede/sede/Inicio/Serviciosverficacion/202746"),
    UNKNOWN(null),
}

internal enum class CodeScan { COMPLETE, NO_TEXT, UNREADABLE, LIMIT_EXCEEDED }
internal enum class VerificationCodeKind { CSV, CVE, CEA }

/** Printed text is untrusted, including its issuer. A match is a checker hint, not verification. */
internal class VerificationCode(
    val kind: VerificationCodeKind,
    val code: String,
    val page: Int,
    val checkerHint: Checker,
) {
    override fun toString(): String = "VerificationCode(redacted)"
}

internal class VerificationCodes(val status: CodeScan, findings: Collection<VerificationCode> = emptyList()) {
    val codes: List<VerificationCode> = Collections.unmodifiableList(findings.toList())

    override fun toString(): String = "VerificationCodes($status, redacted)"
}

/** Independent of PAdES. Run the PDF entry point on a worker; no OCR or online lookup.
 * Supply only one document per call. No output contains the source text or a dynamic URL. */
internal object CsvReview {
    const val MAX_TEXT = 65_536
    const val MAX_CODES = 8

    fun inspect(pdf: ByteArray): VerificationCodes = inspectSnapshot(
        pdf,
        limit = VerificationCodes(CodeScan.LIMIT_EXCEEDED),
        rejected = VerificationCodes(CodeScan.UNREADABLE),
    ) { bytes ->
        scan { collector -> openInMemory(bytes).use { readCodePages(it, collector) } }
    }

    fun inspectText(text: String): VerificationCodes = scan { it.accept(text, 1) }

    private fun scan(read: (CodeCollector) -> Unit): VerificationCodes = try {
        CodeCollector().also(read).result()
    } catch (_: CodeLimit) {
        VerificationCodes(CodeScan.LIMIT_EXCEEDED)
    }
}

internal class CodeLimit : RuntimeException()

internal class CodeCollector {
    private val matches = LinkedHashMap<Pair<VerificationCodeKind, String>, VerificationCode>()
    private val issuers = mutableSetOf<Checker>()
    private var hasText = false
    private var remaining = CsvReview.MAX_TEXT

    fun accept(text: CharSequence, page: Int) {
        if (text.length > remaining) throw CodeLimit()
        remaining -= text.length
        if (text.any(Char::isLetterOrDigit)) hasText = true
        val hints = CodePatterns.issuers(text)
        issuers.addAll(hints)
        val hint = hints.singleOrNull() ?: Checker.UNKNOWN
        CodePatterns.forEach(text) { kind, code, taxFooter ->
            if (taxFooter) issuers.add(Checker.AEAT)
            val checker = CodePatterns.checker(if (taxFooter) Checker.AEAT else hint, kind, code)
            val key = kind to code
            val current = matches[key]
            if (current == null) matches[key] = VerificationCode(kind, code, page, checker)
            else if (current.checkerHint != checker) matches[key] = current.withoutHint()
            if (matches.size > CsvReview.MAX_CODES) throw CodeLimit()
        }
    }

    fun result(): VerificationCodes {
        val status = if (hasText) CodeScan.COMPLETE else CodeScan.NO_TEXT
        val findings = if (issuers.size > 1) matches.values.map { it.withoutHint() } else matches.values
        return VerificationCodes(status, findings)
    }

    private fun VerificationCode.withoutHint() = VerificationCode(kind, code, page, Checker.UNKNOWN)
}
