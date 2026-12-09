package dev.junta.firmamobile.certificate

import javax.security.auth.x500.X500Principal
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle

internal sealed interface CertificateDisplayName {
    data object Default : CertificateDisplayName
    data class Named(val value: String) : CertificateDisplayName
}

/** Legacy on-disk token, not a localized UI label. */
internal const val STORED_DEFAULT_CERTIFICATE_NAME = "Certificado seleccionado"

private val dnPrefix = Regex(
    """^(?:CN|O|OU|C|L|ST|UID|GIVENNAME|SURNAME|SERIALNUMBER|2\.5\.4\.\d+)\s*=""", RegexOption.IGNORE_CASE,
)
private val holderIdSuffix = Regex(
    """\s+-\s+(?:(?:NIF|NIE|DNI)\s*:?\s*)?(?:[0-9]{8}[A-Z]|[XYZ][0-9]{7}[A-Z])\s*$""",
    RegexOption.IGNORE_CASE,
)

/** Operates on a bounded display label only; never changes a key identifier or persisted name. */
internal fun readableCertificateLabel(label: String): String {
    if (label.endsWith(".p12", true) || label.endsWith(".pfx", true)) return label
    val distinguished = dnPrefix.containsMatchIn(label.trimStart())
    val name = if (distinguished) distinguishedLabel(label.trim()) else label
    return holderIdSuffix.replace(name, "").ifBlank { STORED_DEFAULT_CERTIFICATE_NAME }
}

private fun distinguishedLabel(value: String): String {
    val subject = try {
        X500Name.getInstance(X500Principal(value).encoded)
    } catch (_: IllegalArgumentException) {
        return STORED_DEFAULT_CERTIFICATE_NAME
    }
    // Decode escaped separators as data. Never pick SERIALNUMBER or display the full technical DN.
    val attributes = subject.rdNs.flatMap { it.typesAndValues.asList() }
    fun field(oid: ASN1ObjectIdentifier) = attributes.firstNotNullOfOrNull { item ->
        (item.value as? ASN1String)?.string?.takeIf { item.type == oid && it.isNotBlank() }
    }
    val personalName = listOfNotNull(field(BCStyle.GIVENNAME), field(BCStyle.SURNAME)).joinToString(" ")
    return field(BCStyle.CN) ?: personalName.ifBlank { field(BCStyle.O) ?: field(BCStyle.OU).orEmpty() }
}
