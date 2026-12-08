package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.afirma.servlet.NativeXmlEcdsaEncoding
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Facturae EPES 3.2 family, policy 3.1. No generic URI or transform resolver.
 * Only the complete enveloped invoice, its signed properties and its KeyInfo
 * can be reference targets. Trust, invoice schema validity and revocation are not evaluated. */
internal object OfflineFacturaeProfile {
    private const val DS = NativeSigningXml.DS
    private const val XA = NativeSigningXml.XADES
    private const val ENVELOPED = DS + "enveloped-signature"
    private const val SIGNED_PROPERTIES = "http://uri.etsi.org/01903#SignedProperties"
    private const val POLICY_URI =
        "http://www.facturae.es/politica_de_firma_formato_facturae/politica_de_firma_formato_facturae_v3_1.pdf"
    // Published fingerprints: https://www.facturae.gob.es/formato/politicas-firma-electronica
    private val policyHashes = mapOf(
        DS + "sha1" to "Ohixl6upD6av8N7pEvDABhEL6hM=",
        "http://www.w3.org/2001/04/xmlenc#sha256" to "a/vDoueJq9zxWGCFwdsXdlXtkFSEek4XVtmlQCEDaE8=",
    )
    private val versions = mapOf(
        "http://www.facturae.es/Facturae/2009/v3.2/Facturae" to "3.2",
        "http://www.facturae.es/Facturae/2014/v3.2.1/Facturae" to "3.2.1",
        "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml" to "3.2.2",
    )
    private val canonicalAlgorithms = setOf(NativeSigningXml.C14N, NativeSigningXml.INCLUSIVE_C14N)
    private val digestAlgorithms = mapOf(
        DS + "sha1" to "SHA-1",
        "http://www.w3.org/2001/04/xmlenc#sha256" to "SHA-256",
        "http://www.w3.org/2001/04/xmldsig-more#sha384" to "SHA-384",
        "http://www.w3.org/2001/04/xmlenc#sha512" to "SHA-512",
    )
    private const val MAX_CERTIFICATE_BYTES = 65_536
    private const val MAX_SIGNATURE_BYTES = 16_384
    private const val MAX_DIGEST_BYTES = 64
    private const val MAX_CERTIFICATES = 8
    private const val MAX_DISPLAY = 256
    private const val REFERENCE_COUNT = 3

    fun verify(document: Document, original: ByteArray?): XsigVerificationResult {
        if (original != null) return result(XsigCryptographicStatus.INVALID)
        return verifyInvoice(document)
    }

    private fun verifyInvoice(document: Document): XsigVerificationResult {
        val shape = runCatching { classify(document) }.getOrNull()
            ?: return result(XsigCryptographicStatus.UNSUPPORTED)
        val valid = runCatching {
            FacturaeCryptography.verifyCertificate(shape)
            FacturaeCryptography.verifyReferences(document, shape)
            FacturaeCryptography.verifySignature(shape)
        }.getOrDefault(false)
        return result(
            if (valid) XsigCryptographicStatus.VERIFIED else XsigCryptographicStatus.INVALID,
            shape.certificate,
        )
    }

    private data class Shape(
        val signature: Element,
        val signedInfo: Element,
        val keyInfo: Element,
        val properties: Element,
        val certificate: X509Certificate,
        val algorithm: SigningAlgorithm,
    )

    private fun classify(document: Document): Shape {
        val root = document.documentElement
        val version = checkNotNull(versions[root.namespaceURI])
        val header = NativeSigningXml.children(root).single { it.localName == "FileHeader" }
        require(NativeSigningXml.children(header).single { it.localName == "SchemaVersion" }.textContent == version)
        val signatures = document.getElementsByTagNameNS(DS, "Signature")
        require(signatures.length == 1)
        val signature = signatures.item(0) as Element
        require(signature.parentNode === root && signature.getAttribute("Id").isNotEmpty())
        val info = one(signature, DS, "SignedInfo")
        val key = one(signature, DS, "KeyInfo")
        val objectElement = one(signature, DS, "Object")
        require(
            NativeSigningXml.children(signature) ==
                listOf(info, one(signature, DS, "SignatureValue"), key, objectElement),
        )
        require(NativeSigningXml.children(info).size == REFERENCE_COUNT + 2)
        require(NativeSigningXml.children(one(info, DS, "SignatureMethod")).isEmpty())
        val qualifying = one(objectElement, XA, "QualifyingProperties")
        require(NativeSigningXml.children(objectElement) == listOf(qualifying))
        require(qualifying.getAttribute("Target") == "#" + signature.getAttribute("Id"))
        val properties = one(qualifying, XA, "SignedProperties")
        require(NativeSigningXml.children(qualifying) == listOf(properties))
        val signed = one(properties, XA, "SignedSignatureProperties")
        requirePolicy(signed)
        val algorithm = checkNotNull(XsigProfileClassifier.signatureAlgorithm(info))
        val certificate = readCertificate(key)
        require(algorithm.acceptsCertificate(certificate))
        return Shape(signature, info, key, properties, certificate, algorithm)
    }

    private fun requirePolicy(signed: Element) {
        val container = one(signed, XA, "SignaturePolicyIdentifier")
        val policy = one(container, XA, "SignaturePolicyId")
        require(NativeSigningXml.children(container) == listOf(policy))
        val id = one(policy, XA, "SigPolicyId")
        require(one(id, XA, "Identifier").textContent == POLICY_URI)
        val hash = one(policy, XA, "SigPolicyHash")
        val expected = checkNotNull(policyHashes[algorithm(one(hash, DS, "DigestMethod"))])
        require(one(hash, DS, "DigestValue").textContent.filterNot(Char::isWhitespace) == expected)
        // No signature-policy transforms or arbitrary qualifiers.
        val children = NativeSigningXml.children(policy)
        require(children.all { it.namespaceURI == XA && it.localName in
            setOf("SigPolicyId", "SigPolicyHash", "SigPolicyQualifiers") })
        children.filter { it.localName == "SigPolicyQualifiers" }.forEach { qualifiers ->
            require(one(one(qualifiers, XA, "SigPolicyQualifier"), XA, "SPURI").textContent == POLICY_URI)
        }
    }

    private fun readCertificate(key: Element): X509Certificate {
        val data = one(key, DS, "X509Data")
        require(NativeSigningXml.children(key) == listOf(data))
        val certificates = data.getElementsByTagNameNS(DS, "X509Certificate")
        require(certificates.length in 1..MAX_CERTIFICATES)
        val bytes = decode(certificates.item(0).textContent, MAX_CERTIFICATE_BYTES)
        return try {
            CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream()) as X509Certificate
        } finally { bytes.fill(0) }
    }

    private object FacturaeCryptography {
        fun verifyCertificate(shape: Shape) {
            val signed = one(shape.properties, XA, "SignedSignatureProperties")
            val cert = one(one(signed, XA, "SigningCertificate"), XA, "Cert")
            verifyDigest(one(cert, XA, "CertDigest"), shape.certificate.encoded)
            val issuer = one(cert, XA, "IssuerSerial")
            require(
                X500Principal(one(issuer, DS, "X509IssuerName").textContent) == shape.certificate.issuerX500Principal,
            )
            require(one(issuer, DS, "X509SerialNumber").textContent.toBigInteger() == shape.certificate.serialNumber)
        }

        fun verifyReferences(document: Document, shape: Shape) {
            val refs = NativeSigningXml.children(shape.signedInfo)
                .filter { it.namespaceURI == DS && it.localName == "Reference" }
            require(refs.size == REFERENCE_COUNT)
            val data = refs.single { it.hasAttribute("URI") && it.getAttribute("URI").isEmpty() }
            val properties = referenceTo(refs, shape.properties)
            val key = referenceTo(refs, shape.keyInfo)
            require(properties.getAttribute("Type") == SIGNED_PROPERTIES &&
                setOf(data, properties, key).size == REFERENCE_COUNT)
            verifyReference(properties, shape.properties)
            verifyReference(key, shape.keyInfo)
            val transforms = transforms(data)
            require(transforms.firstOrNull() == ENVELOPED && transforms.size in 1..2)
            val canonical = transforms.getOrElse(1) { NativeSigningXml.INCLUSIVE_C14N }
            require(canonical in canonicalAlgorithms)
            val next = shape.signature.nextSibling
            val parent = shape.signature.parentNode
            parent.removeChild(shape.signature)
            try {
                verifyCanonicalDigest(data, document, canonical)
            } finally {
                parent.insertBefore(shape.signature, next)
            }
        }

        private fun referenceTo(refs: List<Element>, target: Element): Element {
            val id = target.getAttribute("Id")
            require(id.isNotEmpty())
            return refs.single { it.getAttribute("URI") == "#$id" }
        }

        private fun verifyReference(reference: Element, target: Element) {
            val transforms = transforms(reference)
            require(transforms.size <= 1)
            val canonical = transforms.singleOrNull() ?: NativeSigningXml.INCLUSIVE_C14N
            require(canonical in canonicalAlgorithms)
            verifyCanonicalDigest(reference, target, canonical)
        }

        private fun transforms(reference: Element): List<String> {
            val groups = NativeSigningXml.children(reference)
                .filter { it.namespaceURI == DS && it.localName == "Transforms" }
            require(groups.size <= 1)
            return groups.flatMap(NativeSigningXml::children).map {
                require(it.namespaceURI == DS && it.localName == "Transform")
                algorithm(it)
            }
        }

        private fun verifyCanonicalDigest(reference: Element, target: Node, canonical: String) {
            val bytes = NativeSigningXml.canonical(target, XsigVerifier.MAX_XSIG_BYTES, canonical)
            try { verifyDigest(reference, bytes) } finally { bytes.fill(0) }
        }

        private fun verifyDigest(element: Element, bytes: ByteArray) {
            val digest = checkNotNull(digestAlgorithms[algorithm(one(element, DS, "DigestMethod"))])
            val expected = decode(one(element, DS, "DigestValue").textContent, MAX_DIGEST_BYTES)
            try {
                require(MessageDigest.isEqual(MessageDigest.getInstance(digest).digest(bytes), expected))
            } finally { expected.fill(0) }
        }

        fun verifySignature(shape: Shape): Boolean {
            val canonical = algorithm(one(shape.signedInfo, DS, "CanonicalizationMethod"))
            require(canonical in canonicalAlgorithms)
            val bytes = NativeSigningXml.canonical(shape.signedInfo, XsigVerifier.MAX_XSIG_BYTES, canonical)
            val raw = decode(one(shape.signature, DS, "SignatureValue").textContent, MAX_SIGNATURE_BYTES)
            return try {
                Signature.getInstance(shape.algorithm.jcaName()).run {
                    initVerify(shape.certificate.publicKey)
                    update(bytes)
                    verify(NativeXmlEcdsaEncoding.toDer(raw, shape.algorithm))
                }
            } finally { bytes.fill(0); raw.fill(0) }
        }

    }

    private fun algorithm(element: Element): String {
        require(NativeSigningXml.children(element).isEmpty())
        return element.getAttribute("Algorithm")
    }

    private fun one(parent: Node, ns: String, local: String) = NativeSigningXml.one(parent, ns, local)
    private fun decode(text: String, limit: Int) = AfirmaServletInvocationParser.payloadBase64(text, limit)
    private fun result(status: XsigCryptographicStatus, certificate: X509Certificate? = null) =
        XsigVerificationResult(status, XsigCertificateTrust.NOT_EVALUATED, NativeXadesPackaging.ENVELOPED,
            certificate?.subjectX500Principal?.name?.take(MAX_DISPLAY))
}
