package dev.junta.firmamobile.xadesinspector

/** INSPECTED means there is a per-signature result, not that any signature matched. */
internal enum class XmlInspectionState { INSPECTED, UNSIGNED, MALFORMED, LIMIT_EXCEEDED }

internal enum class XmlCheck {
    MATCH,
    MISMATCH,
    MALFORMED,
    LIMIT_EXCEEDED,
    UNSUPPORTED_ALGORITHM,
    UNSUPPORTED_TRANSFORM,
    UNSUPPORTED_REFERENCE,
    UNSUPPORTED_KEY,
    UNSUPPORTED_PROFILE,
    ORIGINAL_REQUIRED,
}

internal enum class TrustAssessment { NOT_EVALUATED }

internal enum class XmlCoverage {
    DOCUMENT,
    ELEMENT,
    BASE64_CONTENT,
    DETACHED,
    SIGNED_PROPERTIES,
    KEY_INFO,
    UNKNOWN,
}

internal data class ReferenceCheck(val coverage: XmlCoverage, val digest: XmlCheck)

/** Shape only, not a claim of Baseline B-B/B-T/B-LT conformance. */
internal enum class XadesStructure { BASIC, TIMESTAMP_PRESENT, LONG_TERM_MATERIAL_PRESENT }

/** Never dereference a policy document or certify that a particular policy was met. */
internal enum class XadesPolicy { ABSENT, IMPLIED, EXPLICIT_NOT_EVALUATED }

internal data class XadesEvidence(
    val signingCertificateV2: Boolean,
    val policy: XadesPolicy,
    val timestampImprints: List<XmlCheck>,
    val embeddedCertificates: Int,
    val embeddedRevocations: Int,
) {
    val structure: XadesStructure = when {
        XmlCheck.MATCH !in timestampImprints -> XadesStructure.BASIC
        embeddedCertificates > 0 && embeddedRevocations > 0 -> XadesStructure.LONG_TERM_MATERIAL_PRESENT
        else -> XadesStructure.TIMESTAMP_PRESENT
    }
}

/**
 * Only mathematical integrity of the listed references. An elementary signature may cover
 * one fragment; inspecting it never authenticates siblings, arbitrary form data or a person.
 * Timestamp checks verify a local CMS signature and imprint, not trust in the time authority.
 * No trust path, qualified status, policy or revocation is evaluated.
 */
internal class XmlSignatureReport(
    val signatureValue: XmlCheck,
    val references: List<ReferenceCheck> = emptyList(),
    val signedProperties: XmlCheck? = null,
    val evidence: XadesEvidence? = null,
) {
    val trust: TrustAssessment = TrustAssessment.NOT_EVALUATED
    val signedDataIntact: Boolean = signatureValue == XmlCheck.MATCH &&
        (signedProperties == null || signedProperties == XmlCheck.MATCH) &&
        references.any { it.coverage in dataCoverage } && references.all { it.digest == XmlCheck.MATCH }

    val coversDocument: Boolean = signedDataIntact && references.any { it.coverage == XmlCoverage.DOCUMENT }

    private companion object {
        val dataCoverage = setOf(
            XmlCoverage.DOCUMENT, XmlCoverage.ELEMENT, XmlCoverage.BASE64_CONTENT, XmlCoverage.DETACHED,
        )
    }
}

internal data class XadesInspection(
    val state: XmlInspectionState,
    val signatures: List<XmlSignatureReport> = emptyList(),
)
