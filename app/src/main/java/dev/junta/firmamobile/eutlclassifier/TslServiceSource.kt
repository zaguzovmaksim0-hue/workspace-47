package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.children
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.one
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.verification.OfflineCmsDer
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.SubjectKeyIdentifier
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.w3c.dom.Element

internal const val TSL = "http://uri.etsi.org/02231/v2#"
private const val EU_LIST = "http://uri.etsi.org/TrstSvc/TrustedList/TSLType/EUgeneric"
private const val MAX_XML_BYTES = 2_097_152
private const val MAX_BASE64_CHARS = 32_768
private const val MAX_SERVICES = 512
private const val MAX_UPDATE_MONTHS = 6L

/**
 * Caller-supplied trust anchor from a separately authenticated, current LOTL. Never derive it
 * from the input list. Supply the known sequence floor to prevent rollback. This reader does
 * not bootstrap LOTL trust, fetch URLs, check revocation, or validate all ETSI profiles.
 */
internal class TslSignerPin(
    val certificate: X509Certificate,
    val territory: String,
    val minimumSequence: Long,
    val validUntilExclusive: Instant,
)

/** A bounded, immutable snapshot as of [load]. Re-load with a fresh pin for a later observation. */
internal class TslServiceSource private constructor(
    private val services: List<TslService>,
) : VerifiedServiceSource {
    override fun resolve(certificate: X509Certificate): List<ServiceHistory>? = checked {
        val facts = TslFacts(certificate)
        val tsa = certificate.extendedKeyUsage == listOf(KeyPurposeId.id_kp_timeStamping.id)
        val type = if (tsa) ServiceTimeline.TSA else ServiceTimeline.CA
        services.filter { it.type == type }.mapNotNull { it.match(certificate, facts) }
    }

    companion object {
        fun load(xml: ByteArray, pin: TslSignerPin, asOf: Instant): TslServiceSource? = checked {
            require(xml.size in 1..MAX_XML_BYTES && asOf < pin.validUntilExclusive)
            pin.certificate.checkValidity(Date.from(asOf))
            val root = NativeSigningXml.parse(xml.copyOf(), MAX_XML_BYTES).documentElement
            require(root.namespaceURI == TSL && root.localName == "TrustServiceStatusList")
            require(root.getAttribute("TSLTag") == "http://uri.etsi.org/19612/TSLTag")
            verifyTslSignature(root, pin.certificate)
            val issued = checkScheme(one(root, TSL, "SchemeInformation"), pin, asOf)
            checkCriticalExtensions(root)
            val providers = one(root, TSL, "TrustServiceProviderList").list("TrustServiceProvider")
            val entries = providers.flatMap { one(it, TSL, "TSPServices").list("TSPService") }
            require(entries.size <= MAX_SERVICES)
            TslServiceSource(entries.mapNotNull { parseService(it, issued) })
        }
    }
}

private inline fun <T> checked(block: () -> T): T? = runCatching(block).getOrElse {
    if (it is Error || it is CancellationException) throw it
    null
}

private fun checkScheme(scheme: Element, pin: TslSignerPin, asOf: Instant): Instant {
    require(scheme.field("TSLType") == EU_LIST && scheme.field("TSLVersionIdentifier") == "6")
    require(pin.minimumSequence > 0 && scheme.field("TSLSequenceNumber").toLong() >= pin.minimumSequence)
    require(scheme.field("SchemeTerritory") == pin.territory && pin.territory.matches(Regex("[A-Z]{2}")))
    val subject = X500Name.getInstance(pin.certificate.subjectX500Principal.encoded)
    require(IETFUtils.valueToString(subject.getRDNs(BCStyle.C).single().first.value) == pin.territory)
    val operator = IETFUtils.valueToString(subject.getRDNs(BCStyle.O).single().first.value)
    require(one(scheme, TSL, "SchemeOperatorName").list("Name").any { it.scalar() == operator })
    val issued = Instant.parse(scheme.field("ListIssueDateTime"))
    val next = Instant.parse(one(scheme, TSL, "NextUpdate").field("dateTime"))
    require(issued <= asOf && asOf < next)
    require(next <= issued.atOffset(ZoneOffset.UTC).plusMonths(MAX_UPDATE_MONTHS).toInstant())
    pin.certificate.checkValidity(Date.from(issued))
    return issued
}

private class TslService(
    val type: String,
    val identity: X509Certificate,
    val periods: List<TslInterval>,
) {
    fun match(leaf: X509Certificate, facts: TslFacts): ServiceHistory? {
        val matches = if (type == ServiceTimeline.TSA) identity == leaf else ServiceTimeline.issued(identity, leaf)
        return if (matches) ServiceHistory(leaf, identity, type, periods.map { it.forLeaf(facts) }) else null
    }
}

private class TslInterval(
    val from: Instant,
    val until: Instant,
    val status: String,
    val scope: List<TslQualification>?,
) {
    fun forLeaf(facts: TslFacts): ServicePeriod {
        val qualifiers = scope?.filter { it.applies(facts) }?.flatMap { it.qualifiers }?.toSet()
        return ServicePeriod(from, until, status, qualifiers)
    }
}

private fun parseService(service: Element, issued: Instant): TslService? {
    val current = one(service, TSL, "ServiceInformation")
    val type = current.field("ServiceTypeIdentifier")
    if (type != ServiceTimeline.CA && type != ServiceTimeline.TSA) return null
    val identity = current.identity()
    val old = service.optional("ServiceHistory")?.list("ServiceHistoryInstance").orEmpty()
    require(old.size < MAX_SERVICES)
    // History runs backwards. Don't extend a grant beyond the signed observation or across a key change.
    var limit = issued.plusNanos(1)
    val periods = (listOf(current) + old).map { entry ->
        require(entry.field("ServiceTypeIdentifier") == type)
        if (entry !== current) entry.identity(identity)
        val from = Instant.parse(entry.field("StatusStartingTime"))
        require(from < limit)
        val scope = qualifications(entry.optional("ServiceInformationExtensions"))
        TslInterval(from, limit, entry.field("ServiceStatus"), scope).also { limit = from }
    }
    return TslService(type, identity, periods)
}

private fun Element.identity(current: X509Certificate? = null): X509Certificate {
    val ids = one(this, TSL, "ServiceDigitalIdentity").list("DigitalId").map { children(it).single() }
    require(ids.all { it.namespaceURI == TSL && it.localName in identityNames })
    val cert = ids.filter { it.localName == "X509Certificate" }.also { require(it.size <= 1) }.firstOrNull()
    val ski = ids.filter { it.localName == "X509SKI" }.also { require(it.size <= 1) }.firstOrNull()
    // §5.6.3: history binds to the current key via SKI, not a replacement certificate.
    if (current == null) require(cert != null) else require(cert == null && ski != null)
    val issuer = cert?.binary()?.let { der ->
        require(OfflineCmsDer.hasSafeNesting(der))
        val factory = CertificateFactory.getInstance("X.509", BundledBouncyCastle.provider)
        val parsed = factory.generateCertificate(der.inputStream()) as X509Certificate
        require(parsed.encoded.contentEquals(der))
        parsed
    } ?: requireNotNull(current)
    if (ski != null) {
        val extension = requireNotNull(issuer.getExtensionValue(Extension.subjectKeyIdentifier.id))
        val keyId = SubjectKeyIdentifier.getInstance(JcaX509ExtensionUtils.parseExtensionValue(extension))
        require(keyId.keyIdentifier.contentEquals(ski.binary()))
    }
    return issuer
}

private val identityNames = setOf("X509Certificate", "X509SKI", "X509SubjectName")

private fun Element.field(name: String) = one(this, TSL, name).scalar()

private fun Element.list(name: String) = children(this).also { entries ->
    require(entries.isNotEmpty() && entries.all { it.namespaceURI == TSL && it.localName == name })
}

private fun Element.optional(name: String): Element? {
    val found = children(this).filter { it.localName == name }
    require(found.size <= 1 && found.all { it.namespaceURI == TSL })
    return found.firstOrNull()
}

internal fun Element.scalar(): String {
    require(children(this).isEmpty())
    return textContent.trim().also { require(it.isNotEmpty()) }
}

internal fun Element.binary(): ByteArray {
    val encoded = scalar()
    require(encoded.length <= MAX_BASE64_CHARS)
    return Base64.getDecoder().decode(encoded.filterNot { it in " \n\t\r" })
}
