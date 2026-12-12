package dev.junta.firmamobile.xadesinspector

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import javax.xml.XMLConstants
import javax.xml.crypto.OctetStreamData
import javax.xml.crypto.URIDereferencer
import javax.xml.crypto.dom.DOMStructure
import javax.xml.crypto.dsig.CanonicalizationMethod
import javax.xml.crypto.dsig.DigestMethod
import javax.xml.crypto.dsig.SignatureMethod
import javax.xml.crypto.dsig.Transform
import javax.xml.crypto.dsig.XMLSignature
import javax.xml.crypto.dsig.XMLSignatureFactory
import javax.xml.crypto.dsig.dom.DOMSignContext
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec
import javax.xml.crypto.dsig.spec.TransformParameterSpec
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.w3c.dom.Document
import org.w3c.dom.Element

internal const val XA = "http://uri.etsi.org/01903/v1.3.2#"
internal const val DSIG = XMLSignature.XMLNS
internal const val PROP_TYPE = "http://uri.etsi.org/01903#SignedProperties"

internal enum class PackageKind { DOCUMENT, FRAGMENT, BASE64, DETACHED }

internal class SampleIdentity(curve: String? = null) {
    val keys: KeyPair = if (curve == null) {
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    } else {
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()
    }

    private val name = X500Name("CN=Synthetic signer")
    val certificate: X509Certificate = JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(
            name, BigInteger.TEN, Date(0), Date(4102444800000L), name, keys.public,
        ).build(JcaContentSignerBuilder(if (curve == null) "SHA256withRSA" else "SHA256withECDSA").build(keys.private)),
    )
}

/** Test signing uses the JDK's independent JSR 105 implementation, never the code under test. */
internal class SignedXmlFixture(
    val identity: SampleIdentity = rsa,
    val method: String = SignatureMethod.RSA_SHA256,
    val c14n: String = CanonicalizationMethod.EXCLUSIVE,
    val digest: String = DigestMethod.SHA256,
) {
    val document: Document = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder().newDocument()
    val root: Element = document.createElementNS("urn:demo", "doc:Letter").apply {
        setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:doc", "urn:demo")
        setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:extra", "urn:unused")
        document.appendChild(document.createProcessingInstruction("header", "one"))
        document.appendChild(this)
        document.appendChild(document.createProcessingInstruction("footer", "two"))
    }
    val data: Element = root.add("doc:Body", "urn:demo", "Declaración nº 204/26").apply {
        setAttributeNS(null, "Id", "body")
        setIdAttributeNS(null, "Id", true)
    }
    val outside: Element = root.add("doc:Attachment", "urn:demo", "another item")
    val original = "Documento digital".toByteArray()
    private val factory = XMLSignatureFactory.getInstance("DOM")

    fun sign(
        kind: PackageKind = PackageKind.DOCUMENT,
        xades: Boolean = true,
        serial: String = "one",
        transform: String? = c14n,
        certificate: X509Certificate = identity.certificate,
        keyValue: Boolean = false,
        legacy: Boolean = false,
        propertyType: String? = PROP_TYPE,
    ): Element {
        val context = DOMSignContext(identity.keys.private, root).apply { defaultNamespacePrefix = "ds" }
        val uri = when (kind) {
            PackageKind.DOCUMENT -> ""
            PackageKind.FRAGMENT -> "#body"
            PackageKind.BASE64 -> {
                data.textContent = original.b64()
                "#body"
            }
            PackageKind.DETACHED -> {
                context.uriDereferencer = detachedResolver()
                "urn:sha256:" + hashed(original).joinToString("") { "%02x".format(it) }
            }
        }
        val transformations = when (kind) {
            PackageKind.DOCUMENT -> listOfNotNull(Transform.ENVELOPED, transform)
            PackageKind.FRAGMENT -> listOfNotNull(transform)
            PackageKind.BASE64 -> listOf(Transform.BASE64)
            PackageKind.DETACHED -> emptyList()
        }
        val digestMethod = factory.newDigestMethod(digest, null)
        val refs = mutableListOf(
            factory.newReference(uri, digestMethod, transformations.map(::xmlTransform), null, "ref-$serial"),
        )
        val objects = if (xades) {
            val q = properties(serial, certificate, legacy)
            val props = q.firstChild as Element
            context.setIdAttributeNS(props, null, "Id")
            refs += factory.newReference(
                "#props-$serial", digestMethod, listOf(xmlTransform(c14n)), propertyType, null,
            )
            listOf(factory.newXMLObject(listOf(DOMStructure(q)), null, null, null))
        } else {
            emptyList()
        }
        val info = factory.newSignedInfo(
            factory.newCanonicalizationMethod(c14n, null as C14NMethodParameterSpec?),
            factory.newSignatureMethod(method, null), refs,
        )
        val keyInfo = factory.keyInfoFactory.run {
            val value = if (keyValue) newKeyValue(identity.keys.public) else newX509Data(listOf(identity.certificate))
            newKeyInfo(listOf(value))
        }
        factory.newXMLSignature(info, keyInfo, objects, "sig-$serial", null).sign(context)
        return root.lastChild as Element
    }

    private fun detachedResolver(): URIDereferencer {
        val local = factory.uriDereferencer
        return URIDereferencer { ref, ctx ->
            if (ref.uri.startsWith("urn:sha256:")) {
                OctetStreamData(ByteArrayInputStream(original))
            } else {
                require(ref.uri.startsWith("#"))
                local.dereference(ref, ctx)
            }
        }
    }

    private fun xmlTransform(uri: String) = factory.newTransform(uri, null as TransformParameterSpec?)

    private fun properties(serial: String, cert: X509Certificate, legacy: Boolean): Element {
        val q = document.createElementNS(XA, "x:QualifyingProperties").apply {
            setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:x", XA)
            setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:ds", DSIG)
            setAttributeNS(null, "Target", "#sig-$serial")
        }
        val props = q.add("x:SignedProperties").apply { setAttributeNS(null, "Id", "props-$serial") }
        val signed = props.add("x:SignedSignatureProperties")
        signed.add("x:SigningTime", XA, "2026-04-30T10:12:30+02:00")
        val first = signed.add(if (legacy) "x:SigningCertificate" else "x:SigningCertificateV2").add("x:Cert")
        first.add("x:CertDigest").apply {
            add("ds:DigestMethod", DSIG).setAttributeNS(null, "Algorithm", DigestMethod.SHA256)
            add("ds:DigestValue", DSIG, hashed(cert.encoded).b64())
        }
        if (legacy) first.add("x:IssuerSerial").apply {
            add("ds:X509IssuerName", DSIG, cert.issuerX500Principal.name)
            add("ds:X509SerialNumber", DSIG, cert.serialNumber.toString())
        }
        props.add("x:SignedDataObjectProperties").add("x:DataObjectFormat").apply {
            setAttributeNS(null, "ObjectReference", "#ref-$serial")
            add("x:MimeType", XA, "application/xml")
        }
        return q
    }

    fun bytes(): ByteArray = ByteArrayOutputStream().use { out ->
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes")
            transform(DOMSource(document), StreamResult(out))
        }
        out.toByteArray()
    }

    companion object {
        val rsa by lazy { SampleIdentity() }
    }
}

internal fun Element.add(name: String, namespace: String = XA, text: String? = null): Element =
    ownerDocument.createElementNS(namespace, name).also { child ->
        if (text != null) child.textContent = text
        appendChild(child)
    }

internal fun Element.first(local: String, namespace: String = DSIG): Element =
    getElementsByTagNameNS(namespace, local).item(0) as Element

internal fun ByteArray.b64(): String = Base64.getEncoder().encodeToString(this)
internal fun hashed(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
