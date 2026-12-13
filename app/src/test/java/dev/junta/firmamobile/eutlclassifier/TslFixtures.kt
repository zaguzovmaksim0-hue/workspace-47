package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.DS
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml.XADES
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import javax.xml.crypto.dom.DOMStructure
import javax.xml.crypto.dsig.CanonicalizationMethod
import javax.xml.crypto.dsig.DigestMethod
import javax.xml.crypto.dsig.SignatureMethod
import javax.xml.crypto.dsig.Transform
import javax.xml.crypto.dsig.XMLSignatureFactory
import javax.xml.crypto.dsig.dom.DOMSignContext
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec
import javax.xml.crypto.dsig.spec.TransformParameterSpec
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

private const val EXTENSION = "http://uri.etsi.org/TrstSvc/SvcInfoExt/eSigDir-1999-93-EC-TrustedList/#"

internal fun encoded(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

internal fun entry(
    cert: X509Certificate = EutlFixtures.issuer,
    type: String = caService,
    status: String = granted,
    since: String = start.toString(),
    extension: String = "",
): String = """
    <ServiceTypeIdentifier>$type</ServiceTypeIdentifier>
    <ServiceDigitalIdentity><DigitalId>
      <X509Certificate>${encoded(cert.encoded)}</X509Certificate>
    </DigitalId></ServiceDigitalIdentity>
    <ServiceStatus>$status</ServiceStatus>
    <StatusStartingTime>$since</StatusStartingTime>
    $extension
""".trimIndent()

internal fun previous(cert: X509Certificate = EutlFixtures.issuer): String {
    val ski = JcaX509ExtensionUtils().createSubjectKeyIdentifier(cert.publicKey).keyIdentifier
    return entry(cert).replace(
        "<X509Certificate>${encoded(cert.encoded)}</X509Certificate>",
        "<X509SKI>${encoded(ski)}</X509SKI>",
    )
}

internal fun rule(name: String, extra: String = ""): String = """
    <ServiceInformationExtensions><Extension Critical="true">
      <q:Qualifications><q:QualificationElement>
        <q:Qualifiers><q:Qualifier uri="$info$name"/></q:Qualifiers>
        <q:CriteriaList assert="all">
          <q:KeyUsage><q:KeyUsageBit name="nonRepudiation">true</q:KeyUsageBit></q:KeyUsage>
          $extra
        </q:CriteriaList>
      </q:QualificationElement></q:Qualifications>
    </Extension></ServiceInformationExtensions>
""".trimIndent()

/** JDK's independent XML-DSig implementation signs fresh test lists; no fixtures or private keys on disk. */
internal class TslFixtures(rsa: Boolean = false) {
    private val keys = if (rsa) {
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    } else {
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }
    private val algorithm = if (rsa) SignatureMethod.RSA_SHA256 else SignatureMethod.ECDSA_SHA256
    private val name = X500Name("C=ES,O=Offline test operator,CN=List signer")
    val signer: X509Certificate = JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date.from(start), Date.from(end), name, keys.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
            .addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(
                keys.public,
            ))
            .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(
                KeyPurposeId.getInstance(ASN1ObjectIdentifier("0.4.0.2231.3.0")),
            ))
            .build(JcaContentSignerBuilder(if (rsa) "SHA256withRSA" else "SHA256withECDSA").build(keys.private)),
    )
    val pin = TslSignerPin(signer, "ES", 7, end)

    fun signed(
        current: String = entry(),
        past: String? = null,
        rootUri: String = "#list",
        digestOf: X509Certificate = signer,
        second: String? = null,
        next: String = event.plusSeconds(3600).toString(),
    ): ByteArray {
        val xml = NativeSigningXml.parse(document(current, past, second, next).toByteArray())
        val root = xml.documentElement
        val properties = xml.importNode(properties(digestOf), true)
        val context = DOMSignContext(keys.private, root)
        context.defaultNamespacePrefix = "ds"
        context.setIdAttributeNS(root, null, "Id")
        val signed = NativeSigningXml.one(properties, XADES, "SignedProperties")
        context.setIdAttributeNS(signed, null, "Id")
        val factory = XMLSignatureFactory.getInstance("DOM")
        val sha = factory.newDigestMethod(DigestMethod.SHA256, null)
        val c14n = factory.newCanonicalizationMethod(CanonicalizationMethod.EXCLUSIVE, null as C14NMethodParameterSpec?)
        val enveloped = factory.newTransform(Transform.ENVELOPED, null as TransformParameterSpec?)
        val rootRef = factory.newReference(rootUri, sha, listOf(enveloped, c14n), null, null)
        val propRef = factory.newReference(
            "#props", sha, listOf(c14n), "http://uri.etsi.org/01903#SignedProperties", null,
        )
        val si = factory.newSignedInfo(c14n, factory.newSignatureMethod(algorithm, null), listOf(rootRef, propRef))
        val key = factory.keyInfoFactory.run { newKeyInfo(listOf(newX509Data(listOf(signer)))) }
        val extra = factory.newXMLObject(listOf(DOMStructure(properties)), null, null, null)
        factory.newXMLSignature(si, key, listOf(extra), "signature", null).sign(context)
        return NativeSigningXml.serialize(xml)
    }

    private fun properties(cert: X509Certificate) = NativeSigningXml.parse(
        """
            <x:QualifyingProperties xmlns:x="$XADES" xmlns:ds="$DS" Target="#signature">
              <x:SignedProperties Id="props"><x:SignedSignatureProperties>
                <x:SigningTime>$event</x:SigningTime>
                <x:SigningCertificateV2><x:Cert><x:CertDigest>
                  <ds:DigestMethod Algorithm="${DigestMethod.SHA256}"/>
                  <ds:DigestValue>${encoded(MessageDigest.getInstance("SHA-256").digest(cert.encoded))}</ds:DigestValue>
                </x:CertDigest></x:Cert></x:SigningCertificateV2>
              </x:SignedSignatureProperties></x:SignedProperties>
            </x:QualifyingProperties>
        """.trimIndent().toByteArray(),
    ).documentElement

    private fun document(current: String, past: String?, second: String?, next: String): String {
        val additional = second?.let {
            "<TSPService><ServiceInformation>$it</ServiceInformation></TSPService>"
        }.orEmpty()
        val previous = past?.let {
            "<ServiceHistory><ServiceHistoryInstance>$it</ServiceHistoryInstance></ServiceHistory>"
        }.orEmpty()
        return """
            <TrustServiceStatusList xmlns="$TSL" xmlns:q="$EXTENSION" xmlns:x="$XADES"
                TSLTag="http://uri.etsi.org/19612/TSLTag" Id="list">
              <SchemeInformation>
                <TSLVersionIdentifier>6</TSLVersionIdentifier><TSLSequenceNumber>7</TSLSequenceNumber>
                <TSLType>http://uri.etsi.org/TrstSvc/TrustedList/TSLType/EUgeneric</TSLType>
                <SchemeOperatorName><Name xml:lang="en">Offline test operator</Name></SchemeOperatorName>
                <SchemeTerritory>ES</SchemeTerritory>
                <ListIssueDateTime>$event</ListIssueDateTime>
                <NextUpdate><dateTime>$next</dateTime></NextUpdate>
              </SchemeInformation>
              <TrustServiceProviderList><TrustServiceProvider><TSPServices><TSPService>
                <ServiceInformation>$current</ServiceInformation>
                $previous
              </TSPService>$additional</TSPServices></TrustServiceProvider></TrustServiceProviderList>
            </TrustServiceStatusList>
        """.trimIndent()
    }
}
