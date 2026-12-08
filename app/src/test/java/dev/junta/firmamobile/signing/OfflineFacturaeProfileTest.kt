package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class OfflineFacturaeProfileTest {
    @Test fun exactFacturaeVersionsRequireBoundPolicyAndWholeInvoice() {
        val versions = listOf(
            "3.2" to "http://www.facturae.es/Facturae/2009/v3.2/Facturae",
            "3.2.1" to "http://www.facturae.es/Facturae/2014/v3.2.1/Facturae",
            "3.2.2" to "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml",
        )
        val random = Random(260612)
        for ((version, ns) in versions) {
            val value = random.nextInt().toString()
            val payload = "<fe:Facturae xmlns:fe='$ns'><FileHeader><SchemaVersion>$version</SchemaVersion>" +
                "</FileHeader><Invoices><Invoice>$value</Invoice></Invoices></fe:Facturae>"
            val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPED, payload.toByteArray())
            val correct = signPolicy(fixture, "Ohixl6upD6av8N7pEvDABhEL6hM=")
            assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(correct, null).cryptographicStatus)
            assertEquals(XsigCryptographicStatus.INVALID,
                XsigVerifier.verify(correct, byteArrayOf()).cryptographicStatus)
            val bad = NativeSigningXml.parse(correct)
            bad.getElementsByTagName("Invoice").item(0).textContent = "changed"
            assertEquals(XsigCryptographicStatus.INVALID,
                XsigVerifier.verify(NativeSigningXml.serialize(bad), null).cryptographicStatus)
            val wrongPolicy = signPolicy(fixture, "AAAAAAAAAAAAAAAAAAAAAAAAAAA=")
            assertEquals(XsigCryptographicStatus.UNSUPPORTED,
                XsigVerifier.verify(wrongPolicy, null).cryptographicStatus)
            assertEquals(XsigCryptographicStatus.UNSUPPORTED,
                XsigVerifier.verify(fixture.bytes, null).cryptographicStatus)
        }
    }

    private fun signPolicy(fixture: SyntheticXsig, hash: String): ByteArray {
        val doc = NativeSigningXml.parse(fixture.bytes)
        val xa = NativeSigningXml.XADES
        val ds = NativeSigningXml.DS
        fun element(ns: String, name: String, value: String? = null) =
            doc.createElementNS(ns, name).apply { if (value != null) textContent = value }
        val container = doc.getElementsByTagNameNS(xa, "SignaturePolicyIdentifier").item(0)
        container.removeChild(container.firstChild)
        val policy = element(xa, "xades:SignaturePolicyId")
        container.appendChild(policy)
        val id = element(xa, "xades:SigPolicyId")
        policy.appendChild(id)
        id.appendChild(element(xa, "xades:Identifier",
            "http://www.facturae.es/politica_de_firma_formato_facturae/politica_de_firma_formato_facturae_v3_1.pdf"))
        val digest = element(xa, "xades:SigPolicyHash")
        policy.appendChild(digest)
        digest.appendChild(element(ds, "ds:DigestMethod").apply { setAttribute("Algorithm", ds + "sha1") })
        digest.appendChild(element(ds, "ds:DigestValue", hash))
        val props = doc.getElementsByTagNameNS(xa, "SignedProperties").item(0) as Element
        val info = doc.getElementsByTagNameNS(ds, "SignedInfo").item(0)
        val ref = NativeSigningXml.children(info).single {
            it.getAttribute("URI") == "#" + props.getAttribute("Id")
        }
        val updated = MessageDigest.getInstance("SHA-256").digest(NativeSigningXml.canonical(props))
        NativeSigningXml.one(ref, ds, "DigestValue").textContent = Base64.getEncoder().encodeToString(updated)
        val signature = fixture.identity.withPrivateKey { key ->
            Signature.getInstance("SHA256withRSA").run {
                initSign(key)
                update(NativeSigningXml.canonical(info))
                sign()
            }
        }
        doc.getElementsByTagNameNS(ds, "SignatureValue").item(0).textContent =
            Base64.getEncoder().encodeToString(signature)
        return NativeSigningXml.serialize(doc)
    }
}
