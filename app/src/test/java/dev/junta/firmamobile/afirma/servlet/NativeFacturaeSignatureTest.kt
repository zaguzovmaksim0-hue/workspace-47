package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.signing.facturae.SyntheticFacturae
import dev.junta.firmamobile.signing.nonExportableSyntheticIdentity
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.security.PublicKey
import javax.xml.crypto.URIDereferencer
import javax.xml.crypto.dsig.XMLSignatureFactory
import javax.xml.crypto.dsig.dom.DOMValidateContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class NativeFacturaeSignatureTest {
    private val rsa = SigningAlgorithm.SHA256_WITH_RSA
    private val issuer = requireNotNull(NativeFacturaePolicy.options(emptyMap()))

    @Test fun sixRolesThreeSchemasAndBothKeyFamiliesVerifyIndependently() {
        val key = nonExportableSyntheticIdentity()
        val ec = syntheticEcIdentity()
        val roles = listOf("emisor", "receptor", "tercero", "supplier", "customer", "third party")
        for ((index, role) in roles.withIndex()) {
            val identity = if (index < 3) key.identity else ec
            val algorithm = if (identity === ec) SigningAlgorithm.SHA256_WITH_ECDSA else rsa
            val engine = NativeXadesEngine(generalClockFor(identity))
            val version = SyntheticFacturae.schemas.keys.elementAt(index % 3)
            val bytes = SyntheticFacturae.invoice(version).encodeToByteArray()
            val options = requireNotNull(NativeFacturaePolicy.options(mapOf("signerClaimedRoles" to role.uppercase())))
            val result = engine.sign(bytes, identity, algorithm, options)
            assertTrue("sign $version $role", result is LocalSignatureResult.Success)
            (result as LocalSignatureResult.Success).signature.use { signature ->
                signature.withBytes { xml ->
                    val document = NativeSigningXml.parse(xml)
                    assertProfile(document, role)
                    assertTrue(independent(document, identity.certificate.publicKey))
                    assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(xml, null).cryptographicStatus)
                    assertTrue(engine.verify(xml, bytes, identity.certificate, algorithm, options))
                    val changedRole = if (role == "emisor") FacturaeRole.THIRD else FacturaeRole.ISSUER
                    val other = options.copy(facturaeRole = changedRole)
                    assertFalse(engine.verify(xml, bytes, identity.certificate, algorithm, other))
                }
            }
        }
        assertEquals(0, key.encodedReads.get())
    }

    @Test fun signatureCoversInvoiceClaimAndPolicyAndRefusesUnsignedSubstitutions() {
        val key = nonExportableSyntheticIdentity().identity
        val engine = NativeXadesEngine(generalClockFor(key))
        val bytes = SyntheticFacturae.invoice().encodeToByteArray()
        val result = engine.sign(bytes, key, rsa, issuer) as LocalSignatureResult.Success
        result.signature.use { signature ->
            signature.withBytes { xml ->
                for ((from, replacement) in listOf(
                    "SYNSELL01" to "SYNSELL02", "SYNBUY002" to "SYNBUY003", "106.00" to "107.00",
                    "emisor" to "tercero", "v3_1.pdf" to "v3_0.pdf", "a/vDoue" to "b/vDoue",
                )) {
                    val altered = xml.decodeToString().replaceFirst(from, replacement).encodeToByteArray()
                    assertFalse(xml.contentEquals(altered))
                    assertFalse(engine.verify(altered, bytes, key.certificate, rsa, issuer))
                    assertFalse(independent(NativeSigningXml.parse(altered), key.certificate.publicKey))
                }
                assertTrue(engine.sign(xml, key, rsa, issuer) is LocalSignatureResult.Failure)
            }
        }
    }

    @Test fun policyIsNotAnArbitraryOidAndCannotBeCombinedWithDetachedDataOrWeakHashes() {
        val id = nonExportableSyntheticIdentity().identity
        val engine = NativeXadesEngine(generalClockFor(id))
        val bytes = SyntheticFacturae.invoice().encodeToByteArray()
        assertTrue(engine.sign("not invoice".encodeToByteArray(), id, rsa, issuer) is LocalSignatureResult.Failure)
        assertTrue(engine.sign(bytes, id, SigningAlgorithm.SHA1_WITH_RSA, issuer) is LocalSignatureResult.Failure)
        for (options in listOf(
            issuer.copy(facturaeRole = null),
            issuer.copy(packaging = NativeXadesPackaging.EXTERNALLY_DETACHED),
            issuer.copy(contentDescription = "not reviewed"),
            issuer.copy(mimeType = "application/octet-stream"),
        )) {
            assertTrue(engine.sign(bytes, id, rsa, options) is LocalSignatureResult.Failure)
        }
        assertEquals("FacturaE", NativeRemoteOptions.wireFormat("FacturaEtri"))
        assertTrue(NativeRemoteOptions.isTriphaseFormat("FacturaEtri"))
    }

    private fun assertProfile(document: Document, role: String) {
        val signature = NativeSigningXml.one(document.documentElement, DS, "Signature")
        val info = NativeSigningXml.one(signature, DS, "SignedInfo")
        val refs = NativeSigningXml.children(info).filter { it.localName == "Reference" }
        assertEquals(3, refs.size)
        assertTrue(refs.first().hasAttribute("URI"))
        assertEquals("", refs.first().getAttribute("URI"))
        val transforms = NativeSigningXml.one(refs.first(), DS, "Transforms")
        assertEquals(
            DS + "enveloped-signature", NativeSigningXml.children(transforms).single().getAttribute("Algorithm"),
        )
        assertEquals(role, document.unique(XA, "ClaimedRole").textContent)
        assertEquals("text/xml", document.unique(XA, "MimeType").textContent)
        assertEquals(
            "http://www.facturae.es/politica_de_firma_formato_facturae/politica_de_firma_formato_facturae_v3_1.pdf",
            document.unique(XA, "Identifier").textContent,
        )
        val hash = document.unique(XA, "SigPolicyHash")
        assertEquals(
            "http://www.w3.org/2001/04/xmlenc#sha256",
            NativeSigningXml.one(hash, DS, "DigestMethod").getAttribute("Algorithm"),
        )
        assertEquals(
            "a/vDoueJq9zxWGCFwdsXdlXtkFSEek4XVtmlQCEDaE8=",
            NativeSigningXml.one(hash, DS, "DigestValue").textContent,
        )
    }

    /** The independent JDK provider may resolve exactly two approved IDs and the entire invoice. */
    private fun independent(doc: Document, publicKey: PublicKey): Boolean {
        val ctx = DOMValidateContext(publicKey, doc.unique(DS, "Signature"))
        ctx.setProperty("org.jcp.xml.dsig.secureValidation", true)
        val local = listOf(doc.unique(XA, "SignedProperties"), doc.unique(DS, "KeyInfo"))
        local.forEach { ctx.setIdAttributeNS(it, null, "Id") }
        val allowed = local.map { "#" + it.getAttribute("Id") } + ""
        val factory = XMLSignatureFactory.getInstance("DOM", "XMLDSig")
        ctx.uriDereferencer = URIDereferencer { ref, context ->
            require(ref.uri in allowed)
            factory.uriDereferencer.dereference(ref, context)
        }
        return factory.unmarshalXMLSignature(ctx).validate(ctx)
    }

    private fun Document.unique(namespace: String, name: String): Element {
        val list = getElementsByTagNameNS(namespace, name)
        assertEquals(1, list.length)
        return list.item(0) as Element
    }

    private companion object {
        const val DS = NativeSigningXml.DS
        const val XA = NativeSigningXml.XADES
    }
}
