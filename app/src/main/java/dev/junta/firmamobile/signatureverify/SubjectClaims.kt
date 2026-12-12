package dev.junta.firmamobile.signatureverify

import dev.junta.firmamobile.verification.offlineDisplayText
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1PrintableString
import org.bouncycastle.asn1.ASN1UTF8String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle

/**
 * Narrow FNMT-style subject fields only. No issuer attributes, free-text DN parsing,
 * certificate serials or ID-like fragments inside a CN. A shape/check-character match
 * is not proof that a number was issued, or that its owner is the person using the key.
 *
 * https://www.sede.fnmt.gob.es/documents/10445900/10575386/perfiles_certificados_sector_publico.pdf
 * https://www.interior.gob.es/opencms/es/servicios-al-ciudadano/tramites-y-gestiones/dni/calculo-del-digito-de-control-del-nif-nie
 * https://www.boe.es/buscar/act.php?id=BOE-A-2008-3580
 */
internal object SubjectClaims {
    private val organizationId = ASN1ObjectIdentifier("2.5.4.97")
    private val personal = Regex("""IDCES-([0-9XYZ][0-9]{7}[A-Z])""")
    private val organization = Regex("""VATES-([ABCDEFGHJNPQRSUVW][0-9]{7}[0-9A-J])""")
    private const val PERSON_CHECKS = "TRWAGMYFPDXBNJZSQVHLCKE"
    private const val ORGANIZATION_CHECKS = "JABCDEFGHI"
    private const val RADIX = 10
    private const val MAX_ATTRIBUTE_LENGTH = 128

    fun read(subject: X500Name): CertificateClaims {
        val spanish = subject.unique(BCStyle.C) == "ES"
        val cn = subject.unique(BCStyle.CN)?.let(::offlineDisplayText)?.takeIf(String::isNotBlank)
        val person = if (spanish) subject.unique(BCStyle.SERIALNUMBER)?.let(::personNif) else null
        val company = if (spanish) subject.unique(organizationId)?.let(::companyNif) else null
        return CertificateClaims(cn, person, company)
    }

    private fun X500Name.unique(oid: ASN1ObjectIdentifier): String? {
        val entry = getRDNs(oid).singleOrNull()?.typesAndValues?.singleOrNull()
        val value = when (val raw = entry?.value) {
            is ASN1UTF8String -> raw.string
            is ASN1PrintableString -> raw.string
            else -> null
        }
        return value?.takeIf { it.length in 1..MAX_ATTRIBUTE_LENGTH }
    }

    private fun personNif(raw: String): String? {
        val number = personal.matchEntire(raw)?.groupValues?.get(1) ?: return null
        val prefix = "XYZ".indexOf(number.first())
        val digits = if (prefix < 0) number.dropLast(1) else prefix.toString() + number.drop(1).dropLast(1)
        return number.takeIf { it.last() == PERSON_CHECKS[digits.toInt() % PERSON_CHECKS.length] }
    }

    private fun companyNif(raw: String): String? {
        val number = organization.matchEntire(raw)?.groupValues?.get(1) ?: return null
        val sum = number.drop(1).dropLast(1).foldIndexed(0) { index, acc, digit ->
            val weighted = digit.digitToInt() * if (index % 2 == 0) 2 else 1
            acc + weighted / RADIX + weighted % RADIX
        }
        val check = (RADIX - sum % RADIX) % RADIX
        val letter = number.last() == ORGANIZATION_CHECKS[check]
        val digit = number.last() == check.digitToChar()
        val matches = when (number.first()) {
            in "ABEH" -> digit
            in "PQRSW" -> letter
            else -> digit || letter
        }
        return number.takeIf { matches }
    }
}
