package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.AfirmaServletInvocationParser
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.afirma.servlet.NativeXmlEcdsaEncoding
import java.math.BigInteger
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.IssuerSerial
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

    /** V2 uses the same leaf, reference and SignatureValue checks as invoices. No URI resolver. */
    fun verifyClassifiedV2(document: Document, payload: ByteArray, profile: XsigProfile): Boolean = runCatching {
        require(
            profile.certificateV2 &&
                profile.algorithm.acceptsCertificate(profile.certificate) &&
                isValidSignerLeafCertificate(profile.certificate),
        )
        val signature = document.getElementsByTagNameNS(DS, "Signature").item(0) as Element
        val qualifying = NativeSigningXml.children(signature)
            .filter { it.namespaceURI == DS && it.localName == "Object" }
            .flatMap(NativeSigningXml::children)
            .single { it.namespaceURI == XA && it.localName == "QualifyingProperties" }
        val id = signature.getAttribute("Id")
        require(id.isNotEmpty() && qualifying.getAttribute("Target") == "#$id")
        val key = one(signature, DS, "KeyInfo")
        require(readCertificate(key) == profile.certificate)
        val shape = Shape(signature, one(signature, DS, "SignedInfo"), key, one(qualifying, XA, "SignedProperties"),
            profile.certificate, profile.algorithm)
        CertificateBinding.verify(shape)
        FacturaeCryptography.verifyV2References(document, shape, payload, profile)
        SignatureValue.verify(shape)
    }.getOrDefault(false)

    private fun verifyInvoice(document: Document): XsigVerificationResult {
        val shape = runCatching { classify(document) }.getOrNull()
            ?: return result(XsigCryptographicStatus.UNSUPPORTED)
        val valid = runCatching {
            CertificateBinding.verify(shape)
            FacturaeCryptography.verifyReferences(document, shape)
            SignatureValue.verify(shape)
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
        require(algorithm.acceptsCertificate(certificate) && isValidSignerLeafCertificate(certificate))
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
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(bytes.inputStream()) as X509Certificate
            require(MessageDigest.isEqual(bytes, certificate.encoded))
            certificate
        } finally { bytes.fill(0) }
    }

    private object CertificateBinding {
        fun verify(shape: Shape) {
            val signed = one(shape.properties, XA, "SignedSignatureProperties")
            val binding = NativeSigningXml.children(signed).single {
                it.namespaceURI == XA && it.localName in setOf("SigningCertificate", "SigningCertificateV2")
            }
            val cert = one(binding, XA, "Cert")
            require(NativeSigningXml.children(binding) == listOf(cert))
            val digest = one(cert, XA, "CertDigest")
            FacturaeCryptography.verifyDigest(digest, shape.certificate.encoded)
            if (binding.localName == "SigningCertificateV2") {
                require(algorithm(one(digest, DS, "DigestMethod")) != DS + "sha1")
                verifyV2Identifier(cert, digest, shape.certificate)
                return
            }
            val issuer = one(cert, XA, "IssuerSerial")
            require(
                X500Principal(one(issuer, DS, "X509IssuerName").textContent) == shape.certificate.issuerX500Principal,
            )
            val serial = parseFacturaeSerialNumber(one(issuer, DS, "X509SerialNumber").textContent)
            require(serial == shape.certificate.serialNumber)
        }

        // EN 319 132-1 §5.2.2: IssuerSerialV2 is optional; when present it identifies the same certificate.
        private fun verifyV2Identifier(cert: Element, digest: Element, certificate: X509Certificate) {
            val children = NativeSigningXml.children(cert)
            if (children == listOf(digest)) return
            val issuer = one(cert, XA, "IssuerSerialV2")
            require(children == listOf(digest, issuer) && NativeSigningXml.children(issuer).isEmpty())
            val dn = X500Name.getInstance(certificate.issuerX500Principal.encoded)
            val expected = IssuerSerial(GeneralNames(GeneralName(dn)), certificate.serialNumber).getEncoded("DER")
            val actual = decode(issuer.textContent, MAX_CERTIFICATE_BYTES)
            try { require(MessageDigest.isEqual(actual, expected)) } finally { actual.fill(0); expected.fill(0) }
        }

    }

    private object FacturaeCryptography {
        fun verifyV2References(document: Document, shape: Shape, payload: ByteArray, profile: XsigProfile) {
            val info = NativeSigningXml.children(shape.signedInfo)
            val refs = info.filter { it.namespaceURI == DS && it.localName == "Reference" }
            require(refs.size == REFERENCE_COUNT && info == listOf(one(shape.signedInfo, DS, "CanonicalizationMethod"),
                one(shape.signedInfo, DS, "SignatureMethod")) + refs)
            require(NativeSigningXml.children(one(shape.signedInfo, DS, "SignatureMethod")).isEmpty())
            // Generic V2 must retain the exact V1 reference digest contract.
            // Facturae policy fingerprints are independent of SignedInfo reference digests.
            require(refs.all { algorithm(one(it, DS, "DigestMethod")) == referenceDigestUri(shape.algorithm) })
            val data = refs.first()
            val id = data.getAttribute("Id")
            val format = one(one(shape.properties, XA, "SignedDataObjectProperties"), XA, "DataObjectFormat")
            require(id.isNotEmpty() && format.getAttribute("ObjectReference") == "#$id")
            val props = referenceTo(refs, shape.properties)
            val key = referenceTo(refs, shape.keyInfo)
            require(refs == listOf(data, props, key) && props.getAttribute("Type") == SIGNED_PROPERTIES)
            verifyReference(props, shape.properties)
            verifyReference(key, shape.keyInfo)
            verifyV2Data(document, shape, data, payload, profile)
        }

        private fun referenceDigestUri(algorithm: SigningAlgorithm): String = when (algorithm) {
            SigningAlgorithm.SHA1_WITH_RSA -> DS + "sha1"
            SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA256_WITH_ECDSA ->
                "http://www.w3.org/2001/04/xmlenc#sha256"
            SigningAlgorithm.SHA384_WITH_RSA, SigningAlgorithm.SHA384_WITH_ECDSA ->
                "http://www.w3.org/2001/04/xmldsig-more#sha384"
            SigningAlgorithm.SHA512_WITH_RSA, SigningAlgorithm.SHA512_WITH_ECDSA ->
                "http://www.w3.org/2001/04/xmlenc#sha512"
        }

        private fun verifyV2Data(
            document: Document, shape: Shape, data: Element, payload: ByteArray, profile: XsigProfile,
        ) {
            // The classifier has bound packaging, root, allowed transforms, policy and the sole DATA target.
            val uri = data.getAttribute("URI")
            when (profile.packaging) {
                NativeXadesPackaging.ENVELOPED -> verifyInvoiceData(document, shape, data)
                NativeXadesPackaging.EXTERNALLY_DETACHED -> {
                    val hash = MessageDigest.getInstance("SHA-256").digest(payload)
                        .joinToString("") { "%02x".format(it) }
                    require(uri == "urn:sha256:$hash")
                    verifyDigest(data, payload)
                }
                else -> {
                    val target = NativeSigningXml.findId(document, uri.removePrefix("#"))
                    require(target.getAttribute("MimeType") == profile.options.mimeType)
                    require(NativeSigningXml.children(target).isEmpty())
                    verifyDigest(data, payload)
                }
            }
        }

        fun verifyReferences(document: Document, shape: Shape) {
            val refs = NativeSigningXml.children(shape.signedInfo)
                .filter { it.namespaceURI == DS && it.localName == "Reference" }
            require(refs.size == REFERENCE_COUNT)
            require(refs.all { algorithm(one(it, DS, "DigestMethod")) != DS + "sha1" })
            val data = refs.single { it.hasAttribute("URI") && it.getAttribute("URI").isEmpty() }
            val properties = referenceTo(refs, shape.properties)
            val key = referenceTo(refs, shape.keyInfo)
            require(properties.getAttribute("Type") == SIGNED_PROPERTIES &&
                setOf(data, properties, key).size == REFERENCE_COUNT)
            verifyReference(properties, shape.properties)
            verifyReference(key, shape.keyInfo)
            verifyInvoiceData(document, shape, data)
        }

        private fun verifyInvoiceData(document: Document, shape: Shape, data: Element) {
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

        fun verifyDigest(element: Element, bytes: ByteArray) {
            val digest = checkNotNull(digestAlgorithms[algorithm(one(element, DS, "DigestMethod"))])
            val expected = decode(one(element, DS, "DigestValue").textContent, MAX_DIGEST_BYTES)
            try {
                require(MessageDigest.isEqual(MessageDigest.getInstance(digest).digest(bytes), expected))
            } finally { expected.fill(0) }
        }

    }

    private object SignatureValue {
        fun verify(shape: Shape): Boolean {
            val canonical = algorithm(one(shape.signedInfo, DS, "CanonicalizationMethod"))
            require(canonical in canonicalAlgorithms)
            val bytes = NativeSigningXml.canonical(shape.signedInfo, XsigVerifier.MAX_XSIG_BYTES, canonical)
            return try {
                val verifier = Signature.getInstance(shape.algorithm.jcaName())
                verifier.initVerify(shape.certificate.publicKey)
                verifier.update(bytes)
                verifyValue(verifier, shape)
            } finally { bytes.fill(0) }
        }

        private fun verifyValue(verifier: Signature, shape: Shape): Boolean {
            val raw = decode(one(shape.signature, DS, "SignatureValue").textContent, MAX_SIGNATURE_BYTES)
            return try {
                val encoded = NativeXmlEcdsaEncoding.toDer(raw, shape.algorithm)
                try { verifier.verify(encoded) } finally { if (encoded !== raw) encoded.fill(0) }
            } finally { raw.fill(0) }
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

private const val MAX_FACTURAE_SERIAL_LENGTH = 64

internal fun parseFacturaeSerialNumber(text: String): BigInteger {
    require(text.length in 1..MAX_FACTURAE_SERIAL_LENGTH)
    val digits = if (text.startsWith("-") || text.startsWith("+")) text.substring(1) else text
    require(digits.isNotEmpty() && digits.all { it in '0'..'9' })
    return text.toBigInteger()
}
