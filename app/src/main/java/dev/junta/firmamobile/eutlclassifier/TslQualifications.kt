package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.XADES
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.children
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.one
import dev.junta.firmamobile.verification.OfflineCmsDer
import java.security.cert.X509Certificate
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.Extension
import org.w3c.dom.Element

private const val ECC = "http://uri.etsi.org/TrstSvc/SvcInfoExt/eSigDir-1999-93-EC-TrustedList/#"
private const val MAX_POLICY_BYTES = 16_384
private val usages = listOf(
    "digitalSignature", "nonRepudiation", "keyEncipherment", "dataEncipherment", "keyAgreement",
    "keyCertSign", "crlSign", "encipherOnly", "decipherOnly",
)

internal class TslFacts(private val certificate: X509Certificate) {
    val usages: BooleanArray? = certificate.keyUsage
    val policies: Set<String> by lazy {
        val bytes = certificate.getExtensionValue(Extension.certificatePolicies.id)
        if (bytes == null) emptySet() else {
            require(bytes.size <= MAX_POLICY_BYTES && OfflineCmsDer.hasSafeNesting(bytes))
            val encoded = ASN1OctetString.getInstance(bytes).octets
            require(OfflineCmsDer.hasSafeNesting(encoded))
            CertificatePolicies.getInstance(encoded).policyInformation.map { it.policyIdentifier.id }.toSet()
        }
    }
}

internal class TslQualification(val qualifiers: Set<String>, val applies: (TslFacts) -> Boolean)

internal fun checkCriticalExtensions(root: Element) {
    val extensions = root.getElementsByTagNameNS(TSL, "Extension")
    for (i in 0 until extensions.length) {
        val entry = extensions.item(i) as Element
        if (entry.getAttribute("Critical").flag()) {
            require(entry.parentNode.localName == "ServiceInformationExtensions")
            require(children(entry).single().qualified("Qualifications"))
        }
    }
}

/** ETSI TS 119 612 §5.5.9.2. An unsupported restriction must never become an empty filter. */
internal fun qualifications(extensions: Element?): List<TslQualification>? {
    if (extensions == null) return emptyList()
    val entries = children(extensions)
    require(entries.isNotEmpty())
    val contents = entries.map { entry ->
        require(entry.namespaceURI == TSL && entry.localName == "Extension")
        children(entry).single()
    }
    return if (contents.all { it.qualified("Qualifications") }) {
        contents.flatMap { it.items("QualificationElement") }.map(::qualification)
    } else null
}

private fun qualification(item: Element): TslQualification {
    require(children(item).size == 2)
    val qualifiers = one(item, ECC, "Qualifiers").items("Qualifier").map {
        require(children(it).isEmpty())
        it.getAttribute("uri").also { uri -> require(uri.isNotEmpty()) }
    }
    return TslQualification(qualifiers.toSet(), criteria(one(item, ECC, "CriteriaList")))
}

private fun criteria(element: Element): (TslFacts) -> Boolean {
    val checks = children(element).filterNot { it.qualified("Description") }.map {
        when {
            it.qualified("KeyUsage") -> keyUsage(it)
            it.qualified("PolicySet") -> policySet(it)
            it.qualified("CriteriaList") -> criteria(it)
            else -> error("Unsupported certificate criterion")
        }
    }
    require(checks.isNotEmpty())
    return when (element.getAttribute("assert")) {
        "all" -> { facts -> checks.all { it(facts) } }
        "atLeastOne" -> { facts -> checks.any { it(facts) } }
        "none" -> { facts -> checks.none { it(facts) } }
        else -> error("Unknown assertion")
    }
}

private fun policySet(element: Element): (TslFacts) -> Boolean {
    val policies = element.items("PolicyIdentifier").map {
        val value = one(it, XADES, "Identifier").scalar().removePrefix("urn:oid:")
        ASN1ObjectIdentifier(value).id
    }
    return { facts -> facts.policies.containsAll(policies) }
}

private fun keyUsage(element: Element): (TslFacts) -> Boolean {
    val bits = element.items("KeyUsageBit").map {
        val index = usages.indexOf(it.getAttribute("name"))
        require(index >= 0)
        index to it.scalar().flag()
    }
    require(bits.toMap().size == bits.size)
    return { facts -> bits.all { (i, value) -> facts.usages?.getOrNull(i) == value } }
}

private fun Element.qualified(name: String) = namespaceURI == ECC && localName == name

private fun Element.items(name: String) = children(this).also { entries ->
    require(entries.isNotEmpty() && entries.all { it.qualified(name) })
}

private fun String.flag(): Boolean = when (this) {
    "true", "1" -> true
    "false", "0" -> false
    else -> error("Invalid boolean")
}
