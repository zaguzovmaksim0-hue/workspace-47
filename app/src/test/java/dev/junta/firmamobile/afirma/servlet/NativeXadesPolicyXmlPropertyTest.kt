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

class NativeXadesPolicyXmlPropertyTest {
    @Test
    fun impliedPolicyBuildsSingleChildAndVerifiesThroughXmlRoundTrip() {
        val doc = NativeSigningXml.newDocument()
        val parent = newParent(doc)
        val built = NativeXadesPolicyXml.build(doc, null)
        parent.appendChild(built)

        assertEquals(XADES_NS, built.namespaceURI)
        assertEquals("SignaturePolicyIdentifier", built.localName)
        val children = NativeSigningXml.children(built)
        assertEquals(1, children.size)
        assertEquals("SignaturePolicyImplied", children.single().localName)
        assertEquals(XADES_NS, children.single().namespaceURI)

        NativeXadesPolicyXml.verify(parent, null)
        val reparsed = NativeSigningXml.parse(NativeSigningXml.serialize(doc))
        NativeXadesPolicyXml.verify(reparsed.documentElement, null)

        val explicit = parsePolicy("2.16.724.1.3.1.1.2.1.9", "SHA-256", ByteArray(32) { 1 }, null)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXadesPolicyXml.verify(parent, explicit)
        }
    }

    @Test
    fun explicitPolicyMapsAllDigestAlgorithmsAndOmitsAbsentQualifier() {
        val specs = listOf(
            Triple("SHA-1", 20, "http://www.w3.org/2000/09/xmldsig#sha1"),
            Triple("SHA-256", 32, "http://www.w3.org/2001/04/xmlenc#sha256"),
            Triple("SHA-384", 48, "http://www.w3.org/2001/04/xmldsig-more#sha384"),
            Triple("SHA-512", 64, "http://www.w3.org/2001/04/xmlenc#sha512"),
        )
        specs.forEach { (algorithm, digestLen, expectedUri) ->
            val digest = ByteArray(digestLen) { (it + 3).toByte() }
            val policy = parsePolicy("1.2.840.113549.1.9.16", algorithm, digest, null)
            val doc = NativeSigningXml.newDocument()
            val parent = newParent(doc)
            val built = NativeXadesPolicyXml.build(doc, policy)
            parent.appendChild(built)

            val policyId = NativeSigningXml.one(built, XADES_NS, "SignaturePolicyId")
            val sigId = NativeSigningXml.one(policyId, XADES_NS, "SigPolicyId")
            val identifier = NativeSigningXml.one(sigId, XADES_NS, "Identifier")
            assertEquals("urn:oid:1.2.840.113549.1.9.16", identifier.textContent)
            assertEquals("OIDAsURN", identifier.getAttribute("Qualifier"))

            val sigHash = NativeSigningXml.one(policyId, XADES_NS, "SigPolicyHash")
            val method = NativeSigningXml.one(sigHash, DS_NS, "DigestMethod")
            val value = NativeSigningXml.one(sigHash, DS_NS, "DigestValue")
            assertEquals(expectedUri, method.getAttribute("Algorithm"))
            assertEquals(Base64.getEncoder().encodeToString(digest), value.textContent)
            assertEquals(2, NativeSigningXml.children(policyId).size)
            NativeXadesPolicyXml.verify(parent, policy)
        }
    }

    @Test
    fun randomPoliciesRoundTripThroughDomAndXmlSerializationProperty() {
        val random = Random(SEED)
        val algorithms = listOf(
            Triple("SHA-1", 20, "http://www.w3.org/2000/09/xmldsig#sha1"),
            Triple("SHA-256", 32, "http://www.w3.org/2001/04/xmlenc#sha256"),
            Triple("SHA-384", 48, "http://www.w3.org/2001/04/xmldsig-more#sha384"),
            Triple("SHA-512", 64, "http://www.w3.org/2001/04/xmlenc#sha512"),
        )
        repeat(ITERATIONS) { iteration ->
            val (algorithm, digestLen, expectedUri) = algorithms[random.nextInt(algorithms.size)]
            val oid = randomOid(random)
            val digest = random.nextBytes(digestLen)
            val scheme = if (random.nextBoolean()) "https" else "http"
            val qualifier = if (random.nextBoolean()) {
                "$scheme://policy.example.org/p/$iteration/${random.nextInt(1, 9999)}"
            } else {
                null
            }
            val policy = parsePolicy(oid, algorithm, digest, qualifier)
            val doc = NativeSigningXml.newDocument()
            val parent = newParent(doc)
            val first = NativeXadesPolicyXml.build(doc, policy)
            assertTrue("seed=$SEED iter=$iteration", first.isEqualNode(NativeXadesPolicyXml.build(doc, policy)))
            parent.appendChild(first)
            NativeXadesPolicyXml.verify(parent, policy)
            val reparsed = NativeSigningXml.parse(NativeSigningXml.serialize(doc))
            NativeXadesPolicyXml.verify(reparsed.documentElement, policy)

            val policyId = child(
                reparsed.documentElement,
                XADES_NS to "SignaturePolicyIdentifier",
                XADES_NS to "SignaturePolicyId",
            )
            val idEl = child(policyId, XADES_NS to "SigPolicyId", XADES_NS to "Identifier")
            assertEquals("urn:oid:$oid", idEl.textContent)
            assertEquals("OIDAsURN", idEl.getAttribute("Qualifier"))
            val methodEl = child(policyId, XADES_NS to "SigPolicyHash", DS_NS to "DigestMethod")
            val valueEl = child(policyId, XADES_NS to "SigPolicyHash", DS_NS to "DigestValue")
            assertEquals(expectedUri, methodEl.getAttribute("Algorithm"))
            assertEquals(Base64.getEncoder().encodeToString(digest), valueEl.textContent)
            assertEquals(if (qualifier != null) 3 else 2, NativeSigningXml.children(policyId).size)
            if (qualifier != null) {
                val spuri = child(
                    policyId,
                    XADES_NS to "SigPolicyQualifiers",
                    XADES_NS to "SigPolicyQualifier",
                    XADES_NS to "SPURI",
                )
                assertEquals(qualifier, spuri.textContent)
            }
            assertThrows(IllegalArgumentException::class.java) { NativeXadesPolicyXml.verify(parent, null) }
        }
    }

    @Test
    fun verifyRejectsTamperedIdentifierAlgorithmDigestAndQualifier() {
        val digest = ByteArray(32) { (it * 7 + 1).toByte() }
        val policy = parsePolicy(
            oid = "2.16.724.1.3.1.1.2.1.9",
            algorithm = "SHA-256",
            digest = digest,
            qualifier = "https://sede.administracion.gob.es/politica_de_firma_anexo_1.pdf",
        )
        val tamperedDigest = digest.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
        val mutations: List<(Element) -> Unit> = listOf(
            { root ->
                child(root, XADES_NS to "SignaturePolicyId", XADES_NS to "SigPolicyId", XADES_NS to "Identifier")
                    .textContent = "urn:oid:2.16.724.1.3.1.1.2.1.8"
            },
            { root ->
                child(root, XADES_NS to "SignaturePolicyId", XADES_NS to "SigPolicyId", XADES_NS to "Identifier")
                    .removeAttribute("Qualifier")
            },
            { root ->
                child(root, XADES_NS to "SignaturePolicyId", XADES_NS to "SigPolicyHash", DS_NS to "DigestMethod")
                    .setAttributeNS(null, "Algorithm", "http://www.w3.org/2001/04/xmlenc#sha512")
            },
            { root ->
                child(root, XADES_NS to "SignaturePolicyId", XADES_NS to "SigPolicyHash", DS_NS to "DigestValue")
                    .textContent = Base64.getEncoder().encodeToString(tamperedDigest)
            },
            { root ->
                child(
                    root,
                    XADES_NS to "SignaturePolicyId",
                    XADES_NS to "SigPolicyQualifiers",
                    XADES_NS to "SigPolicyQualifier",
                    XADES_NS to "SPURI",
                ).textContent = "https://evil.example.org/policy.pdf"
            },
            { root ->
                val policyId = child(root, XADES_NS to "SignaturePolicyId")
                policyId.removeChild(child(policyId, XADES_NS to "SigPolicyQualifiers"))
            },
        )
        mutations.forEach { mutate ->
            val doc = NativeSigningXml.newDocument()
            val parent = newParent(doc)
            val built = NativeXadesPolicyXml.build(doc, policy)
            parent.appendChild(built)
            mutate(built)
            assertThrows(IllegalArgumentException::class.java) {
                NativeXadesPolicyXml.verify(parent, policy)
            }
        }
    }

    @Test
    fun verifyRejectsMissingDuplicateWrongNamespaceAndExtraChildren() {
        val emptyDoc = NativeSigningXml.newDocument()
        val emptyParent = newParent(emptyDoc)
        assertThrows(NoSuchElementException::class.java) {
            NativeXadesPolicyXml.verify(emptyParent, null)
        }

        val wrongNs = emptyDoc.createElementNS("urn:wrong", "xades:SignaturePolicyIdentifier")
        emptyParent.appendChild(wrongNs)
        assertThrows(NoSuchElementException::class.java) {
            NativeXadesPolicyXml.verify(emptyParent, null)
        }

        val dupDoc = NativeSigningXml.newDocument()
        val dupParent = newParent(dupDoc)
        dupParent.appendChild(NativeXadesPolicyXml.build(dupDoc, null))
        dupParent.appendChild(NativeXadesPolicyXml.build(dupDoc, null))
        assertThrows(IllegalArgumentException::class.java) {
            NativeXadesPolicyXml.verify(dupParent, null)
        }

        val extraDoc = NativeSigningXml.newDocument()
        val extraParent = newParent(extraDoc)
        val extra = NativeXadesPolicyXml.build(extraDoc, null)
        extra.appendChild(extraDoc.createElementNS(XADES_NS, "xades:Extra"))
        extraParent.appendChild(extra)
        assertThrows(IllegalArgumentException::class.java) {
            NativeXadesPolicyXml.verify(extraParent, null)
        }
    }

    private fun child(root: Element, vararg steps: Pair<String, String>): Element =
        steps.fold(root) { current, (ns, local) -> NativeSigningXml.one(current, ns, local) }

    private fun newParent(doc: Document): Element =
        doc.createElementNS(XADES_NS, "xades:SignedSignatureProperties").apply {
            setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xades", XADES_NS)
            setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:ds", DS_NS)
            doc.appendChild(this)
        }

    private fun parsePolicy(
        oid: String,
        algorithm: String,
        digest: ByteArray,
        qualifier: String?,
    ): NativeCadesPolicy {
        val props = linkedMapOf(
            "policyIdentifier" to oid,
            "policyIdentifierHashAlgorithm" to algorithm,
            "policyIdentifierHash" to Base64.getEncoder().encodeToString(digest),
        )
        if (qualifier != null) props["policyQualifier"] = qualifier
        return checkNotNull(NativeCadesPolicy.parse(props))
    }

    private fun randomOid(random: Random): String {
        val first = random.nextInt(0, 3)
        val second = if (first == 2) random.nextInt(0, 100) else random.nextInt(0, 40)
        val tailCount = random.nextInt(1, 7)
        val tail = List(tailCount) { random.nextInt(0, 10_000) }.joinToString(".")
        return "$first.$second.$tail"
    }

    private companion object {
        const val SEED = 13031
        const val ITERATIONS = 64
        const val XADES_NS = "http://uri.etsi.org/01903/v1.3.2#"
        const val DS_NS = "http://www.w3.org/2000/09/xmldsig#"
    }
}
