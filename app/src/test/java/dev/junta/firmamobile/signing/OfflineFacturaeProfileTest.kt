package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.certificate.UnlockedIdentity
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineFacturaeProfileTest {
    @Test fun exactFacturaeVersionsRequireBoundPolicyAndWholeInvoice() {
        val algorithms = listOf(
            SigningAlgorithm.SHA256_WITH_RSA to freshSyntheticIdentity(),
            SigningAlgorithm.SHA256_WITH_ECDSA to syntheticEcIdentity("secp256r1"),
            SigningAlgorithm.SHA384_WITH_ECDSA to syntheticEcIdentity("secp384r1"),
            SigningAlgorithm.SHA512_WITH_ECDSA to syntheticEcIdentity("secp521r1"),
        )
        algorithms.forEach { (algorithm, identity) -> verifyFacturaeVersions(algorithm, identity) }
    }

    private fun verifyFacturaeVersions(algorithm: SigningAlgorithm, identity: UnlockedIdentity) {
        val versions = listOf(
            "3.2" to "http://www.facturae.es/Facturae/2009/v3.2/Facturae",
            "3.2.1" to "http://www.facturae.es/Facturae/2014/v3.2.1/Facturae",
            "3.2.2" to "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml",
        )
        val random = Random(260612)
        for ((version, ns) in versions) {
            val value = "Peña Ávila " + random.nextInt()
            val payload = "<fe:Facturae xmlns:fe='$ns'><FileHeader><SchemaVersion>$version</SchemaVersion>" +
                "</FileHeader><Invoices><Invoice>$value</Invoice></Invoices></fe:Facturae>"
            val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPED, payload.toByteArray(),
                algorithm = algorithm, identity = identity)
            val correct = signPolicy(fixture, "Ohixl6upD6av8N7pEvDABhEL6hM=")
            assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(correct, null).cryptographicStatus)
            assertEquals(XsigCryptographicStatus.INVALID,
                XsigVerifier.verify(correct, byteArrayOf()).cryptographicStatus)
            val v2 = NativeSigningXml.parse(correct)
            XsigSyntheticFixtures.useV2(v2)
            val signedV2 = XsigSyntheticFixtures.resign(v2, fixture)
            assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(signedV2, null).cryptographicStatus)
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
        return XsigSyntheticFixtures.resign(doc, fixture)
    }
}
