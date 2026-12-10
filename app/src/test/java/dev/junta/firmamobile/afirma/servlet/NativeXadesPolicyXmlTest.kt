package dev.junta.firmamobile.afirma.servlet

import java.util.Base64
import javax.xml.XMLConstants
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class NativeXadesPolicyXmlTest {
    @Test
    fun buildNullPolicyEmitsSignaturePolicyImpliedAndVerifies() {
        val (doc, parent) = newContainer()
        val element = NativeXadesPolicyXml.build(doc, null)
        parent.appendChild(element)

        assertEquals(NativeSigningXml.XADES, element.namespaceURI)
        assertEquals("SignaturePolicyIdentifier", element.localName)
        val children = NativeSigningXml.children(element)
        assertEquals(1, children.size)
        assertEquals(NativeSigningXml.XADES, children[0].namespaceURI)
        assertEquals("SignaturePolicyImplied", children[0].localName)

        NativeXadesPolicyXml.verify(parent, null)
        val explicit = parsePolicy("2.16.724.1.3.1.1.2.1.9", "SHA-256", ByteArray(32) { 0x11 })
        assertThrows(IllegalArgumentException::class.java) {
            NativeXadesPolicyXml.verify(parent, explicit)
        }
    }

    @Test
    fun buildExplicitPolicyMapsAllFourDigestAlgorithms() {
        val cases = listOf(
            Triple("SHA-1", 20, "http://www.w3.org/2000/09/xmldsig#sha1"),
            Triple("SHA-256", 32, "http://www.w3.org/2001/04/xmlenc#sha256"),
            Triple("SHA-384", 48, "http://www.w3.org/2001/04/xmldsig-more#sha384"),
            Triple("SHA-512", 64, "http://www.w3.org/2001/04/xmlenc#sha512"),
        )
        for ((alg, len, expectedUri) in cases) {
            val hash = ByteArray(len) { (it + 7).toByte() }
            val policy = parsePolicy("2.16.724.1.3.1.1.2.1.9", alg, hash)
            val (doc, parent) = newContainer()
            val element = NativeXadesPolicyXml.build(doc, policy)
            parent.appendChild(element)

            val policyId = NativeSigningXml.one(element, NativeSigningXml.XADES, "SignaturePolicyId")
            val sigPolicyId = NativeSigningXml.one(policyId, NativeSigningXml.XADES, "SigPolicyId")
            val identifier = NativeSigningXml.one(sigPolicyId, NativeSigningXml.XADES, "Identifier")
            assertEquals("urn:oid:2.16.724.1.3.1.1.2.1.9", identifier.textContent)
            assertEquals("OIDAsURN", identifier.getAttributeNS(null, "Qualifier"))

            val sigPolicyHash = NativeSigningXml.one(policyId, NativeSigningXml.XADES, "SigPolicyHash")
            val digestMethod = NativeSigningXml.one(sigPolicyHash, NativeSigningXml.DS, "DigestMethod")
            assertEquals(expectedUri, digestMethod.getAttributeNS(null, "Algorithm"))
            val digestValue = NativeSigningXml.one(sigPolicyHash, NativeSigningXml.DS, "DigestValue")
            assertEquals(Base64.getEncoder().encodeToString(hash), digestValue.textContent)
            assertTrue(NativeSigningXml.children(policyId).none { it.localName == "SigPolicyQualifiers" })

            NativeXadesPolicyXml.verify(parent, policy)
            assertThrows(IllegalArgumentException::class.java) {
                NativeXadesPolicyXml.verify(parent, null)
            }
        }
    }

    @Test
    fun buildExplicitPolicyIncludesSpuriWhenQualifierPresent() {
        val uri = "https://sede.example.gob.es/policies/facturae-v31.pdf"
        val hash = ByteArray(32) { 0x5A }
        val withQualifier = parsePolicy("2.16.724.1.3.1.1.2.1.9", "SHA-256", hash, uri)
        val withoutQualifier = parsePolicy("2.16.724.1.3.1.1.2.1.9", "SHA-256", hash, null)

        val (doc, parent) = newContainer()
        val element = NativeXadesPolicyXml.build(doc, withQualifier)
        parent.appendChild(element)

        val policyId = NativeSigningXml.one(element, NativeSigningXml.XADES, "SignaturePolicyId")
        val qualifiers = NativeSigningXml.one(policyId, NativeSigningXml.XADES, "SigPolicyQualifiers")
        val qualifier = NativeSigningXml.one(qualifiers, NativeSigningXml.XADES, "SigPolicyQualifier")
        val spuri = NativeSigningXml.one(qualifier, NativeSigningXml.XADES, "SPURI")
        assertEquals(uri, spuri.textContent)

        NativeXadesPolicyXml.verify(parent, withQualifier)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXadesPolicyXml.verify(parent, withoutQualifier)
        }
    }

    @Test
    fun verifyRejectsMissingAndDuplicatePolicyIdentifierElements() {
        val (doc, emptyParent) = newContainer()
        assertThrows(NoSuchElementException::class.java) {
            NativeXadesPolicyXml.verify(emptyParent, null)
        }

        emptyParent.appendChild(NativeXadesPolicyXml.build(doc, null))
        emptyParent.appendChild(NativeXadesPolicyXml.build(doc, null))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXadesPolicyXml.verify(emptyParent, null)
        }
    }

    @Test
    fun verifyRejectsTamperedIdentifierQualifierDigestAndNamespace() {
        val policy = parsePolicy(
            "2.16.724.1.3.1.1.2.1.9",
            "SHA-256",
            ByteArray(32) { 0x33 },
            "https://sede.example.gob.es/policy.pdf",
        )
        val mutations: List<(Element) -> Unit> = listOf(
            { el ->
                val id = NativeSigningXml.one(
                    NativeSigningXml.one(
                        NativeSigningXml.one(el, NativeSigningXml.XADES, "SignaturePolicyId"),
                        NativeSigningXml.XADES,
                        "SigPolicyId",
                    ),
                    NativeSigningXml.XADES,
                    "Identifier",
                )
                id.textContent = "urn:oid:2.16.724.1.3.1.1.2.1.8"
            },
            { el ->
                val id = NativeSigningXml.one(
                    NativeSigningXml.one(
                        NativeSigningXml.one(el, NativeSigningXml.XADES, "SignaturePolicyId"),
                        NativeSigningXml.XADES,
                        "SigPolicyId",
                    ),
                    NativeSigningXml.XADES,
                    "Identifier",
                )
                id.setAttributeNS(null, "Qualifier", "OIDAsURI")
            },
            { el ->
                val hashEl = NativeSigningXml.one(
                    NativeSigningXml.one(el, NativeSigningXml.XADES, "SignaturePolicyId"),
                    NativeSigningXml.XADES,
                    "SigPolicyHash",
                )
                NativeSigningXml.one(hashEl, NativeSigningXml.DS, "DigestMethod")
                    .setAttributeNS(null, "Algorithm", "http://www.w3.org/2001/04/xmlenc#sha512")
            },
            { el ->
                val hashEl = NativeSigningXml.one(
                    NativeSigningXml.one(el, NativeSigningXml.XADES, "SignaturePolicyId"),
                    NativeSigningXml.XADES,
                    "SigPolicyHash",
                )
                NativeSigningXml.one(hashEl, NativeSigningXml.DS, "DigestValue").textContent =
                    Base64.getEncoder().encodeToString(ByteArray(32) { 0x44 })
            },
            { el ->
                val qualifiers = NativeSigningXml.one(
                    NativeSigningXml.one(el, NativeSigningXml.XADES, "SignaturePolicyId"),
                    NativeSigningXml.XADES,
                    "SigPolicyQualifiers",
                )
                val qualifier = NativeSigningXml.one(qualifiers, NativeSigningXml.XADES, "SigPolicyQualifier")
                NativeSigningXml.one(qualifier, NativeSigningXml.XADES, "SPURI").textContent =
                    "https://evil.example/policy.pdf"
            },
        )
        for (mutate in mutations) {
            val (doc, parent) = newContainer()
            val built = NativeXadesPolicyXml.build(doc, policy)
            mutate(built)
            parent.appendChild(built)
            assertThrows(IllegalArgumentException::class.java) {
                NativeXadesPolicyXml.verify(parent, policy)
            }
        }

        val (wrongNsDoc, wrongNsParent) = newContainer()
        wrongNsParent.appendChild(wrongNsDoc.createElementNS("http://example.invalid/ns", "SignaturePolicyIdentifier"))
        assertThrows(NoSuchElementException::class.java) {
            NativeXadesPolicyXml.verify(wrongNsParent, null)
        }
    }

    @Test
    fun buildAndVerifySurviveXmlSerializeAndReparse() {
        val explicit = parsePolicy(
            "2.16.724.1.3.1.1.2.1.9",
            "SHA-384",
            ByteArray(48) { it.toByte() },
            "https://sede.example.gob.es/p384.pdf",
        )
        for (policy in listOf(null, explicit)) {
            val (doc, parent) = newContainer()
            parent.appendChild(NativeXadesPolicyXml.build(doc, policy))
            val wire = NativeSigningXml.serialize(doc)
            val reparsed = NativeSigningXml.parse(wire)
            NativeXadesPolicyXml.verify(reparsed.documentElement, policy)
        }
    }

    @Test
    fun propertyRoundTripAndMutationRejectionSeeded13025() {
        val rng = Random(13025)
        val algorithms = listOf("SHA-1" to 20, "SHA-256" to 32, "SHA-384" to 48, "SHA-512" to 64)
        repeat(32) {
            val firstArc = rng.nextInt(0, 3)
            val secondArc = rng.nextInt(0, 40)
            val extraArcs = List(rng.nextInt(2, 6)) { rng.nextInt(1, 99_999) }
            val oid = (listOf(firstArc, secondArc) + extraArcs).joinToString(".")
            val (alg, len) = algorithms[rng.nextInt(algorithms.size)]
            val hash = ByteArray(len).also { rng.nextBytes(it) }
            val qualifier = if (rng.nextBoolean()) {
                "https://policy-${rng.nextInt(1000)}.example.gob.es/p/${rng.nextInt(1000)}.pdf"
            } else {
                null
            }
            val policy = parsePolicy(oid, alg, hash, qualifier)
            val (doc, parent) = newContainer()
            parent.appendChild(NativeXadesPolicyXml.build(doc, policy))
            NativeXadesPolicyXml.verify(parent, policy)

            val flippedHash = hash.copyOf()
            val idx = rng.nextInt(flippedHash.size)
            flippedHash[idx] = (flippedHash[idx].toInt() xor 0x01).toByte()
            val different = parsePolicy(oid, alg, flippedHash, qualifier)
            assertThrows(IllegalArgumentException::class.java) {
                NativeXadesPolicyXml.verify(parent, different)
            }
        }
    }

    private fun newContainer(): Pair<Document, Element> {
        val doc = NativeSigningXml.newDocument()
        val root = doc.createElementNS(NativeSigningXml.XADES, "xades:SignedSignatureProperties")
        root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xades", NativeSigningXml.XADES)
        root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:ds", NativeSigningXml.DS)
        doc.appendChild(root)
        return doc to root
    }

    private fun parsePolicy(
        oid: String,
        algorithm: String,
        digest: ByteArray,
        qualifier: String? = null,
    ): NativeCadesPolicy {
        val props = buildMap {
            put("policyIdentifier", oid)
            put("policyIdentifierHashAlgorithm", algorithm)
            put("policyIdentifierHash", Base64.getEncoder().encodeToString(digest))
            if (qualifier != null) put("policyQualifier", qualifier)
        }
        return checkNotNull(NativeCadesPolicy.parse(props))
    }
}
