package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.afirma.servlet.NativeXmlEcdsaEncoding
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.Base64
import kotlin.random.Random
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.IssuerSerial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class OfflineFacturaeProfilePropertyTest {
    private companion object {
        const val DS = NativeSigningXml.DS
        const val XA = NativeSigningXml.XADES
        const val POLICY_URI =
            "http://www.facturae.es/politica_de_firma_formato_facturae/politica_de_firma_formato_facturae_v3_1.pdf"
        const val POLICY_SHA1_URI = "http://www.w3.org/2000/09/xmldsig#sha1"
        const val POLICY_SHA1_HASH = "Ohixl6upD6av8N7pEvDABhEL6hM="
        const val POLICY_SHA256_URI = "http://www.w3.org/2001/04/xmlenc#sha256"
        const val POLICY_SHA256_HASH = "a/vDoueJq9zxWGCFwdsXdlXtkFSEek4XVtmlQCEDaE8="
        const val SHA512_URI = "http://www.w3.org/2001/04/xmlenc#sha512"
        const val MAX_DISPLAY_LENGTH = 256
        const val PROPERTY_SEED = 13020
        const val V32_NS = "http://www.facturae.es/Facturae/2009/v3.2/Facturae"
        val VERSIONS = listOf(
            "3.2" to V32_NS,
            "3.2.1" to "http://www.facturae.es/Facturae/2014/v3.2.1/Facturae",
            "3.2.2" to "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml",
        )
        val POLICIES = listOf(
            POLICY_SHA1_URI to POLICY_SHA1_HASH,
            POLICY_SHA256_URI to POLICY_SHA256_HASH,
        )
    }

    @Test fun verifyRejectsNonNullOriginalAndAcceptsSha1OrSha256PolicyWithQualifiers() {
        val identity = freshSyntheticIdentity()
        val expectedDisplay = identity.certificate.subjectX500Principal.name.take(MAX_DISPLAY_LENGTH)
        val fixture = signFacturae("3.2", V32_NS, "Factura 101", SigningAlgorithm.SHA256_WITH_RSA, identity)

        val sha1Whitespace = withPolicy(fixture, POLICY_SHA1_URI, "  Ohixl6upD6av8N7p\nEvDABhEL6hM= \t", false)
        val sha1Result = OfflineFacturaeProfile.verify(NativeSigningXml.parse(sha1Whitespace), null)
        assertEquals(XsigCryptographicStatus.VERIFIED, sha1Result.cryptographicStatus)
        assertEquals(XsigCertificateTrust.NOT_EVALUATED, sha1Result.certificateTrust)
        assertEquals(NativeXadesPackaging.ENVELOPED, sha1Result.packaging)
        assertEquals(expectedDisplay, sha1Result.signerDisplay)

        val withOriginal = OfflineFacturaeProfile.verify(NativeSigningXml.parse(sha1Whitespace), byteArrayOf(1))
        assertEquals(XsigCryptographicStatus.INVALID, withOriginal.cryptographicStatus)
        assertEquals(NativeXadesPackaging.ENVELOPED, withOriginal.packaging)
        assertNull(withOriginal.signerDisplay)

        val sha256Qualified = withPolicy(fixture, POLICY_SHA256_URI, POLICY_SHA256_HASH, true)
        val sha256Result = OfflineFacturaeProfile.verify(NativeSigningXml.parse(sha256Qualified), null)
        assertEquals(XsigCryptographicStatus.VERIFIED, sha256Result.cryptographicStatus)
        assertEquals(expectedDisplay, sha256Result.signerDisplay)
    }

    @Test fun verifyRejectsNamespaceVersionAndPolicyViolationsAsUnsupported() {
        val identity = freshSyntheticIdentity()
        val fixture = signFacturae("3.2", V32_NS, "Factura 202", SigningAlgorithm.SHA256_WITH_RSA, identity)
        val valid = withPolicy(fixture, POLICY_SHA256_URI, POLICY_SHA256_HASH, true)
        val cases = listOf<Pair<String, (Document) -> Unit>>(
            "version-mismatch" to { d -> d.getElementsByTagName("SchemaVersion").item(0).textContent = "3.2.1" },
            "missing-header" to { d ->
                val header = d.getElementsByTagName("FileHeader").item(0)
                header.parentNode.removeChild(header)
            },
            "wrong-policy-uri" to { d ->
                d.getElementsByTagNameNS(XA, "Identifier").item(0).textContent = "https://example.invalid/policy.pdf"
            },
            "unsupported-policy-hash-alg" to { d ->
                val hash = d.getElementsByTagNameNS(XA, "SigPolicyHash").item(0)
                NativeSigningXml.one(hash, DS, "DigestMethod").setAttribute("Algorithm", SHA512_URI)
            },
            "wrong-spuri" to { d ->
                d.getElementsByTagNameNS(XA, "SPURI").item(0).textContent = "https://example.invalid/other.pdf"
            },
            "forbidden-policy-transforms" to { d ->
                val policy = d.getElementsByTagNameNS(XA, "SignaturePolicyId").item(0)
                policy.appendChild(d.createElementNS(XA, "xades:SigPolicyTransforms"))
            },
        )
        for ((name, mutate) in cases) {
            val doc = NativeSigningXml.parse(valid).apply(mutate)
            val result = OfflineFacturaeProfile.verify(doc, null)
            assertEquals(name, XsigCryptographicStatus.UNSUPPORTED, result.cryptographicStatus)
            assertNull(name, result.signerDisplay)
        }
        val foreignDoc = NativeSigningXml.parse(
            "<fe:Facturae xmlns:fe='http://www.facturae.es/Facturae/2009/v3.1/Facturae'/>".toByteArray(),
        )
        assertEquals(
            XsigCryptographicStatus.UNSUPPORTED,
            OfflineFacturaeProfile.verify(foreignDoc, null).cryptographicStatus,
        )
    }

    @Test fun verifyRejectsStructuralAndCertificateClassificationViolationsAsUnsupported() {
        val identity = freshSyntheticIdentity()
        val fixture = signFacturae("3.2", V32_NS, "Factura 203", SigningAlgorithm.SHA256_WITH_RSA, identity)
        val valid = withPolicy(fixture, POLICY_SHA256_URI, POLICY_SHA256_HASH, false)
        val cases = listOf<Pair<String, (Document) -> Unit>>(
            "nested-signature" to { d ->
                val sig = d.getElementsByTagNameNS(DS, "Signature").item(0)
                d.getElementsByTagName("Invoices").item(0).appendChild(sig)
            },
            "duplicate-signature" to { d ->
                val sig = d.getElementsByTagNameNS(DS, "Signature").item(0)
                d.documentElement.appendChild(sig.cloneNode(true))
            },
            "empty-signature-id" to { d ->
                (d.getElementsByTagNameNS(DS, "Signature").item(0) as Element).setAttribute("Id", "")
            },
            "wrong-qualifying-target" to { d ->
                (d.getElementsByTagNameNS(XA, "QualifyingProperties").item(0) as Element)
                    .setAttribute("Target", "#wrong-target")
            },
            "unsigned-properties-sibling" to { d ->
                val qp = d.getElementsByTagNameNS(XA, "QualifyingProperties").item(0)
                qp.appendChild(d.createElementNS(XA, "xades:UnsignedProperties"))
            },
            "signature-method-child" to { d ->
                val sm = d.getElementsByTagNameNS(DS, "SignatureMethod").item(0)
                sm.appendChild(d.createElementNS(DS, "ds:HMACOutputLength").apply { textContent = "128" })
            },
            "extra-keyinfo-child" to { d ->
                d.getElementsByTagNameNS(DS, "KeyInfo").item(0).appendChild(d.createElementNS(DS, "ds:KeyValue"))
            },
            "trailing-cert-bytes" to { d ->
                val cert = d.getElementsByTagNameNS(DS, "X509Certificate").item(0)
                cert.textContent = Base64.getEncoder().encodeToString(identity.certificate.encoded + byteArrayOf(0))
            },
            "ec-cert-with-rsa-alg" to { d ->
                val ecCert = syntheticEcIdentity("secp256r1").certificate
                d.getElementsByTagNameNS(DS, "X509Certificate").item(0).textContent =
                    Base64.getEncoder().encodeToString(ecCert.encoded)
            },
            "too-many-certs" to { d ->
                val data = d.getElementsByTagNameNS(DS, "X509Data").item(0)
                val b64 = Base64.getEncoder().encodeToString(identity.certificate.encoded)
                repeat(8) { data.appendChild(d.createElementNS(DS, "ds:X509Certificate").apply { textContent = b64 }) }
            },
        )
        for ((name, mutate) in cases) {
            val doc = NativeSigningXml.parse(valid).apply(mutate)
            val result = OfflineFacturaeProfile.verify(doc, null)
            assertEquals(name, XsigCryptographicStatus.UNSUPPORTED, result.cryptographicStatus)
            assertNull(name, result.signerDisplay)
        }
    }

    @Test fun verifyRejectsCertificateBindingAndReferenceViolationsWithSignerDisplay() {
        val identity = freshSyntheticIdentity()
        val other = freshSyntheticIdentity()
        val expectedDisplay = identity.certificate.subjectX500Principal.name.take(MAX_DISPLAY_LENGTH)
        val fixture = signFacturae(
            "3.2.1",
            VERSIONS[1].second,
            "Factura 303",
            SigningAlgorithm.SHA256_WITH_RSA,
            identity,
        )
        val valid = withPolicy(fixture, POLICY_SHA256_URI, POLICY_SHA256_HASH, false)
        val invalidMutations = listOf<Pair<String, (Document) -> Unit>>(
            "v1-bad-cert-digest" to { d ->
                val cd = d.getElementsByTagNameNS(XA, "CertDigest").item(0)
                NativeSigningXml.one(cd, DS, "DigestValue").textContent =
                    Base64.getEncoder().encodeToString(ByteArray(32))
            },
            "v1-bad-serial" to { d ->
                d.getElementsByTagNameNS(DS, "X509SerialNumber").item(0).textContent = "999999999"
            },
            "v1-bad-issuer" to { d ->
                d.getElementsByTagNameNS(DS, "X509IssuerName").item(0).textContent = "CN=Wrong Issuer,C=ES"
            },
            "v2-sha1-cert-digest" to { d ->
                XsigSyntheticFixtures.useV2(d)
                val cd = d.getElementsByTagNameNS(XA, "CertDigest").item(0)
                NativeSigningXml.one(cd, DS, "DigestMethod").setAttribute("Algorithm", POLICY_SHA1_URI)
                val sha1 = MessageDigest.getInstance("SHA-1").digest(identity.certificate.encoded)
                NativeSigningXml.one(cd, DS, "DigestValue").textContent = Base64.getEncoder().encodeToString(sha1)
            },
            "v2-wrong-issuer-serial" to { d -> XsigSyntheticFixtures.useV2(d, issuerSerial(other.certificate)) },
            "wrong-props-ref-type" to { d ->
                val refs = NativeSigningXml.children(d.getElementsByTagNameNS(DS, "SignedInfo").item(0))
                    .filter { it.localName == "Reference" }
                refs[1].setAttribute("Type", "http://example.invalid/not-signed-properties")
            },
            "extra-data-transform" to { d ->
                val refs = NativeSigningXml.children(d.getElementsByTagNameNS(DS, "SignedInfo").item(0))
                    .filter { it.localName == "Reference" }
                NativeSigningXml.one(refs[0], DS, "Transforms").appendChild(
                    d.createElementNS(DS, "ds:Transform").apply { setAttribute("Algorithm", DS + "base64") },
                )
            },
        )
        for ((name, mutate) in invalidMutations) {
            val doc = NativeSigningXml.parse(valid).apply(mutate)
            val resigned = NativeSigningXml.parse(XsigSyntheticFixtures.resign(doc, fixture))
            val result = OfflineFacturaeProfile.verify(resigned, null)
            assertEquals(name, XsigCryptographicStatus.INVALID, result.cryptographicStatus)
            assertEquals(name, expectedDisplay, result.signerDisplay)
        }
        val badSigDoc = NativeSigningXml.parse(valid)
        badSigDoc.getElementsByTagNameNS(DS, "SignatureValue").item(0).textContent = "AA=="
        val badSigResult = OfflineFacturaeProfile.verify(badSigDoc, null)
        assertEquals(XsigCryptographicStatus.INVALID, badSigResult.cryptographicStatus)
        assertEquals(expectedDisplay, badSigResult.signerDisplay)
    }

    @Test fun verifyPreservesDomSignaturePositionAndSupportsInclusiveC14n() {
        val identity = freshSyntheticIdentity()
        val fixture = signFacturae(
            "3.2.2",
            VERSIONS[2].second,
            "Factura 404",
            SigningAlgorithm.SHA256_WITH_RSA,
            identity,
        )
        val doc = NativeSigningXml.parse(withPolicy(fixture, POLICY_SHA256_URI, POLICY_SHA256_HASH, false))
        val root = doc.documentElement
        val sig = doc.getElementsByTagNameNS(DS, "Signature").item(0) as Element
        val invoices = doc.getElementsByTagName("Invoices").item(0)
        root.insertBefore(sig, invoices)

        val info = NativeSigningXml.one(sig, DS, "SignedInfo")
        NativeSigningXml.one(info, DS, "CanonicalizationMethod")
            .setAttribute("Algorithm", NativeSigningXml.INCLUSIVE_C14N)
        val refs = NativeSigningXml.children(info).filter { it.localName == "Reference" }
        val dataTransforms = NativeSigningXml.one(refs[0], DS, "Transforms")
        dataTransforms.removeChild(NativeSigningXml.children(dataTransforms)[1])
        for (index in listOf(1, 2)) {
            NativeSigningXml.children(refs[index])
                .singleOrNull { it.localName == "Transforms" }
                ?.let { refs[index].removeChild(it) }
        }
        resignAllReferences(doc, identity, SigningAlgorithm.SHA256_WITH_RSA, NativeSigningXml.INCLUSIVE_C14N)

        val ok = OfflineFacturaeProfile.verify(doc, null)
        assertEquals(XsigCryptographicStatus.VERIFIED, ok.cryptographicStatus)
        assertSame(root, sig.parentNode)
        assertSame(invoices, sig.nextSibling)

        doc.getElementsByTagName("Invoice").item(0).textContent = "tampered"
        val bad = OfflineFacturaeProfile.verify(doc, null)
        assertEquals(XsigCryptographicStatus.INVALID, bad.cryptographicStatus)
        assertSame(root, sig.parentNode)
        assertSame(invoices, sig.nextSibling)
    }

    @Test fun verifyClassifiedV2EnforcesGuardsTargetsAndMimeType() {
        val rsa = freshSyntheticIdentity()
        val other = freshSyntheticIdentity()
        val fixture = XsigSyntheticFixtures.sign(
            NativeXadesPackaging.ENVELOPING,
            "payload-v2".toByteArray(),
            mimeType = "text/plain",
            algorithm = SigningAlgorithm.SHA256_WITH_RSA,
            identity = rsa,
        )
        val v2Doc = NativeSigningXml.parse(fixture.bytes)
        XsigSyntheticFixtures.useV2(v2Doc, issuerSerial(rsa.certificate))
        val signedV2Bytes = XsigSyntheticFixtures.resign(v2Doc, fixture)
        val doc = NativeSigningXml.parse(signedV2Bytes)
        val profile = checkNotNull(XsigProfileClassifier.classify(doc))
        try {
            assertTrue(OfflineFacturaeProfile.verifyClassifiedV2(doc, fixture.payload, profile))
            val nonV2 = profile.copy(certificateV2 = false)
            assertFalse(OfflineFacturaeProfile.verifyClassifiedV2(doc, fixture.payload, nonV2))
            val wrongAlg = profile.copy(algorithm = SigningAlgorithm.SHA256_WITH_ECDSA)
            assertFalse(OfflineFacturaeProfile.verifyClassifiedV2(doc, fixture.payload, wrongAlg))
            val wrongCert = profile.copy(certificate = other.certificate)
            assertFalse(OfflineFacturaeProfile.verifyClassifiedV2(doc, fixture.payload, wrongCert))
            val wrongMime = profile.copy(options = profile.options.copy(mimeType = "application/pdf"))
            assertFalse(OfflineFacturaeProfile.verifyClassifiedV2(doc, fixture.payload, wrongMime))

            val badObjRef = NativeSigningXml.parse(signedV2Bytes)
            (badObjRef.getElementsByTagNameNS(XA, "DataObjectFormat").item(0) as Element)
                .setAttribute("ObjectReference", "#missing-ref")
            val resignedBadObjRef = NativeSigningXml.parse(XsigSyntheticFixtures.resign(badObjRef, fixture))
            assertFalse(OfflineFacturaeProfile.verifyClassifiedV2(resignedBadObjRef, fixture.payload, profile))

            val badTarget = NativeSigningXml.parse(signedV2Bytes)
            (badTarget.getElementsByTagNameNS(XA, "QualifyingProperties").item(0) as Element)
                .setAttribute("Target", "#other-sig")
            assertFalse(OfflineFacturaeProfile.verifyClassifiedV2(badTarget, fixture.payload, profile))

            val childInData = NativeSigningXml.parse(signedV2Bytes)
            val dataRef = NativeSigningXml.children(childInData.getElementsByTagNameNS(DS, "SignedInfo").item(0))
                .first { it.localName == "Reference" }
            val targetObj = NativeSigningXml.findId(childInData, dataRef.getAttribute("URI").removePrefix("#"))
            targetObj.appendChild(childInData.createElement("nested"))
            assertFalse(OfflineFacturaeProfile.verifyClassifiedV2(childInData, fixture.payload, profile))
        } finally {
            profile.embeddedPayload?.fill(0)
        }
    }

    @Test fun seededPropertyFacturaeVersionsPoliciesAndV2PackagingsHoldInvariants() {
        val random = Random(PROPERTY_SEED)
        val rsa = freshSyntheticIdentity()
        val algIdentities = listOf(
            SigningAlgorithm.SHA256_WITH_RSA to rsa,
            SigningAlgorithm.SHA384_WITH_RSA to rsa,
            SigningAlgorithm.SHA512_WITH_RSA to rsa,
            SigningAlgorithm.SHA256_WITH_ECDSA to syntheticEcIdentity("secp256r1"),
            SigningAlgorithm.SHA384_WITH_ECDSA to syntheticEcIdentity("secp384r1"),
            SigningAlgorithm.SHA512_WITH_ECDSA to syntheticEcIdentity("secp521r1"),
        )
        val certModes = listOf("v1", "v2-no-issuer", "v2-with-issuer")
        for ((algorithm, identity) in algIdentities.shuffled(random)) {
            for ((version, ns) in VERSIONS.shuffled(random)) {
                for ((policyAlg, policyHash) in POLICIES.shuffled(random)) {
                    for (mode in certModes.shuffled(random)) {
                        val invoiceText = "Cliente-${random.nextInt(100_000)}-EUR-${random.nextInt(10_000)}"
                        val fixture = signFacturae(version, ns, invoiceText, algorithm, identity)
                        val bytes = withPolicy(fixture, policyAlg, policyHash, mode == "v2-with-issuer")
                        val doc = NativeSigningXml.parse(bytes)
                        val target = when (mode) {
                            "v1" -> doc
                            "v2-no-issuer" -> {
                                XsigSyntheticFixtures.useV2(doc, null)
                                NativeSigningXml.parse(XsigSyntheticFixtures.resign(doc, fixture))
                            }
                            else -> {
                                XsigSyntheticFixtures.useV2(doc, issuerSerial(identity.certificate))
                                NativeSigningXml.parse(XsigSyntheticFixtures.resign(doc, fixture))
                            }
                        }
                        val expectedDisplay = identity.certificate.subjectX500Principal.name.take(MAX_DISPLAY_LENGTH)
                        val label = "$algorithm/$version/$mode"
                        val ok = OfflineFacturaeProfile.verify(target, null)
                        assertEquals(label, XsigCryptographicStatus.VERIFIED, ok.cryptographicStatus)
                        assertEquals(label, expectedDisplay, ok.signerDisplay)
                        val withOrig = OfflineFacturaeProfile.verify(target, byteArrayOf())
                        assertEquals(label, XsigCryptographicStatus.INVALID, withOrig.cryptographicStatus)
                        target.getElementsByTagName("Invoice").item(0).textContent = "$invoiceText-tampered"
                        val tampered = OfflineFacturaeProfile.verify(target, null)
                        assertEquals(label, XsigCryptographicStatus.INVALID, tampered.cryptographicStatus)
                        target.getElementsByTagName("SchemaVersion").item(0).textContent = "9.9"
                        val badVer = OfflineFacturaeProfile.verify(target, null)
                        assertEquals(label, XsigCryptographicStatus.UNSUPPORTED, badVer.cryptographicStatus)
                    }
                }
            }
            for (packaging in NativeXadesPackaging.values().toList().shuffled(random)) {
                val payload = "<doc>Item-${random.nextInt(100_000)}</doc>".toByteArray()
                val fx = XsigSyntheticFixtures.sign(packaging, payload, "application/xml", null, algorithm, identity)
                for (withIssuer in listOf(false, true).shuffled(random)) {
                    val doc = NativeSigningXml.parse(fx.bytes)
                    XsigSyntheticFixtures.useV2(doc, issuerSerial(identity.certificate).takeIf { withIssuer })
                    val signedV2 = XsigSyntheticFixtures.resign(doc, fx)
                    val parsed = NativeSigningXml.parse(signedV2)
                    val profile = checkNotNull(XsigProfileClassifier.classify(parsed))
                    try {
                        val label = "$algorithm/$packaging/issuer=$withIssuer"
                        assertTrue(label, OfflineFacturaeProfile.verifyClassifiedV2(parsed, payload, profile))
                        val nonV2 = profile.copy(certificateV2 = false)
                        assertFalse(label, OfflineFacturaeProfile.verifyClassifiedV2(parsed, payload, nonV2))
                        if (packaging != NativeXadesPackaging.ENVELOPED) {
                            val altered = payload + byteArrayOf(1)
                            assertFalse(label, OfflineFacturaeProfile.verifyClassifiedV2(parsed, altered, profile))
                        }
                        val weakBytes = XsigSyntheticFixtures.resign(NativeSigningXml.parse(signedV2), fx, 0)
                        val weakDoc = NativeSigningXml.parse(weakBytes)
                        assertFalse(label, OfflineFacturaeProfile.verifyClassifiedV2(weakDoc, payload, profile))
                    } finally {
                        profile.embeddedPayload?.fill(0)
                    }
                }
            }
        }
    }

    private fun signFacturae(
        version: String,
        namespace: String,
        invoiceText: String,
        algorithm: SigningAlgorithm,
        identity: UnlockedIdentity,
    ): SyntheticXsig {
        val xml = "<fe:Facturae xmlns:fe='$namespace'><FileHeader><SchemaVersion>$version</SchemaVersion>" +
            "</FileHeader><Invoices><Invoice>$invoiceText</Invoice></Invoices></fe:Facturae>"
        return XsigSyntheticFixtures.sign(
            NativeXadesPackaging.ENVELOPED,
            xml.toByteArray(),
            algorithm = algorithm,
            identity = identity,
        )
    }

    private fun withPolicy(
        fixture: SyntheticXsig,
        digestUri: String,
        hash: String,
        includeQualifier: Boolean,
    ): ByteArray {
        val doc = NativeSigningXml.parse(fixture.bytes)
        fun el(ns: String, name: String, value: String? = null) =
            doc.createElementNS(ns, name).apply { if (value != null) textContent = value }
        val container = doc.getElementsByTagNameNS(XA, "SignaturePolicyIdentifier").item(0)
        container.removeChild(container.firstChild)
        val policy = el(XA, "xades:SignaturePolicyId")
        container.appendChild(policy)
        policy.appendChild(el(XA, "xades:SigPolicyId").apply { appendChild(el(XA, "xades:Identifier", POLICY_URI)) })
        policy.appendChild(
            el(XA, "xades:SigPolicyHash").apply {
                appendChild(el(DS, "ds:DigestMethod").apply { setAttribute("Algorithm", digestUri) })
                appendChild(el(DS, "ds:DigestValue", hash))
            },
        )
        if (includeQualifier) {
            val spuri = el(XA, "xades:SPURI", POLICY_URI)
            val qualifier = el(XA, "xades:SigPolicyQualifier").apply { appendChild(spuri) }
            policy.appendChild(el(XA, "xades:SigPolicyQualifiers").apply { appendChild(qualifier) })
        }
        return XsigSyntheticFixtures.resign(doc, fixture)
    }

    private fun resignAllReferences(
        doc: Document,
        identity: UnlockedIdentity,
        algorithm: SigningAlgorithm,
        c14n: String,
    ) {
        val sig = doc.getElementsByTagNameNS(DS, "Signature").item(0) as Element
        val info = NativeSigningXml.one(sig, DS, "SignedInfo")
        val refs = NativeSigningXml.children(info).filter { it.localName == "Reference" }
        val props = doc.getElementsByTagNameNS(XA, "SignedProperties").item(0) as Element
        val keyInfo = NativeSigningXml.one(sig, DS, "KeyInfo")
        val digestName = algorithm.jcaName().substringBefore("with").replace("SHA", "SHA-")
        fun updateDigest(ref: Element, bytes: ByteArray) {
            val digest = MessageDigest.getInstance(digestName).digest(bytes)
            NativeSigningXml.one(ref, DS, "DigestValue").textContent = Base64.getEncoder().encodeToString(digest)
        }
        val parent = sig.parentNode
        val next = sig.nextSibling
        parent.removeChild(sig)
        val dataBytes = try {
            NativeSigningXml.canonical(doc, algorithm = c14n)
        } finally {
            parent.insertBefore(sig, next)
        }
        updateDigest(refs[0], dataBytes)
        updateDigest(refs[1], NativeSigningXml.canonical(props, algorithm = c14n))
        updateDigest(refs[2], NativeSigningXml.canonical(keyInfo, algorithm = c14n))
        val raw = identity.withPrivateKey { key ->
            Signature.getInstance(algorithm.jcaName()).run {
                initSign(key)
                update(NativeSigningXml.canonical(info, algorithm = c14n))
                sign()
            }
        }
        val xmlSig = NativeXmlEcdsaEncoding.toXml(raw, algorithm)
        NativeSigningXml.one(sig, DS, "SignatureValue").textContent = Base64.getEncoder().encodeToString(xmlSig)
    }

    private fun issuerSerial(cert: X509Certificate): ByteArray = IssuerSerial(
        GeneralNames(GeneralName(X500Name.getInstance(cert.issuerX500Principal.encoded))),
        cert.serialNumber,
    ).getEncoded("DER")
}
