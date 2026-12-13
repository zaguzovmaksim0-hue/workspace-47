package dev.junta.firmamobile.eutlclassifier

import java.math.BigInteger
import java.net.URI
import java.util.Currency
import java.util.Locale
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1IA5String
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1PrintableString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.x509.qualified.ETSIQCObjectIdentifiers as Qc
import org.bouncycastle.asn1.x509.qualified.RFC3739QCObjectIdentifiers as Pkix

private val method = ASN1ObjectIdentifier("0.4.0.1862.1.8")
private val methods = setOf("1", "2", "3", "4").map { method.branch(it) }
private val languageCode = Regex("[A-Za-z]{2}")

/**
 * Common companion statements (e.g. FNMT-RCM AC Administración Pública v2.8, p.25).
 * They never grant any qualification. Unsupported semantics and other
 * unhandled constraints deliberately prevent a positive candidate.
 */
internal fun ancillaryIssue(id: ASN1ObjectIdentifier, info: ASN1Encodable?): QcIssue? = when (id) {
    Qc.id_etsi_qcs_RetentionPeriod ->
        QcIssue.MALFORMED.takeUnless { info is ASN1Integer && info.value.signum() >= 0 }
    Qc.id_etsi_qcs_QcPds -> QcIssue.MALFORMED.takeUnless { validDisclosures(info) }
    Pkix.id_qcs_pkixQCSyntax_v2 ->
        QcIssue.UNSUPPORTED_STATEMENT.takeUnless { info == null || singleIdentifier(info) != null }
    method -> when (val value = singleIdentifier(info)) {
        null -> QcIssue.MALFORMED
        in methods -> null
        else -> QcIssue.UNSUPPORTED_STATEMENT
    }
    else -> QcIssue.UNSUPPORTED_STATEMENT
}

/** ETSI EN 319 412-5 §4.3.2. Preserve the limit without expanding an untrusted decimal exponent. */
internal data class QcLimitValue(val currency: String, val amount: BigInteger, val exponent: BigInteger)

private const val MONETARY_FIELDS = 3
private val currencies by lazy { Currency.getAvailableCurrencies() }

internal fun monetaryLimit(info: ASN1Encodable): QcLimitValue {
    require(info is ASN1Sequence && info.size() == MONETARY_FIELDS)
    val code = when (val raw = info.getObjectAt(0)) {
        is ASN1PrintableString -> currencies.firstOrNull { it.currencyCode == raw.string }
        is ASN1Integer -> currencies.firstOrNull { it.numericCode > 0 && it.numericCode.toBigInteger() == raw.value }
        else -> null
    }
    val amount = info.getObjectAt(1)
    val exponent = info.getObjectAt(2)
    require(code != null && amount is ASN1Integer && amount.value.signum() >= 0 && exponent is ASN1Integer)
    return QcLimitValue(code.currencyCode, amount.value, exponent.value)
}

private fun singleIdentifier(info: ASN1Encodable?): ASN1ObjectIdentifier? =
    (info as? ASN1Sequence)?.takeIf { it.size() == 1 }?.getObjectAt(0) as? ASN1ObjectIdentifier

// Parse local metadata only. Never dereference a PDS URL or retain it in the report.
private fun validDisclosures(info: ASN1Encodable?): Boolean {
    require(info is ASN1Sequence)
    val languages = mutableSetOf<String>()
    for (item in info) {
        require(item is ASN1Sequence && item.size() == 2)
        val url = item.getObjectAt(0)
        val language = item.getObjectAt(1)
        require(url is ASN1IA5String && language is ASN1PrintableString)
        val uri = URI.create(url.string)
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null)
        require(languageCode.matches(language.string) && languages.add(language.string.lowercase(Locale.ROOT)))
    }
    return "en" in languages
}
