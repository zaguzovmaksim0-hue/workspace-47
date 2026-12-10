package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.math.BigInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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

    @Test fun sha1ReferenceDigestDowngradeIsRejectedForStrongSignatureMethods() {
        val random = Random(260613)
        val rsa = freshSyntheticIdentity()
        val cases = listOf(
            SigningAlgorithm.SHA256_WITH_RSA to rsa,
            SigningAlgorithm.SHA384_WITH_RSA to rsa,
            SigningAlgorithm.SHA512_WITH_RSA to rsa,
            SigningAlgorithm.SHA256_WITH_ECDSA to syntheticEcIdentity("secp256r1"),
            SigningAlgorithm.SHA384_WITH_ECDSA to syntheticEcIdentity("secp384r1"),
            SigningAlgorithm.SHA512_WITH_ECDSA to syntheticEcIdentity("secp521r1"),
        )
        for ((algorithm, identity) in cases.shuffled(random)) {
            val payload = facturaePayload("3.2.2",
                "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml", random.nextInt())
            val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPED, payload,
                algorithm = algorithm, identity = identity)
            val valid = signPolicy(fixture, "Ohixl6upD6av8N7pEvDABhEL6hM=")
            assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(valid, null).cryptographicStatus)
            for (index in listOf(0, 1, 2).shuffled(random)) {
                val downgraded = XsigSyntheticFixtures.resign(NativeSigningXml.parse(valid), fixture, index)
                assertEquals("$algorithm ref=$index", XsigCryptographicStatus.INVALID,
                    XsigVerifier.verify(downgraded, null).cryptographicStatus)
            }
        }
    }

    @Test fun parseSerialNumberEnforcesAsciiDigitsAndLengthBound() {
        val random = Random(260615)
        val validCases = mutableListOf("0", "1", "-1", "+42", "9".repeat(49), "9".repeat(64), "-" + "9".repeat(63))
        repeat(16) {
            val sign = when (random.nextInt(3)) {
                0 -> ""
                1 -> "+"
                else -> "-"
            }
            val digitsLen = random.nextInt(1, 65 - sign.length)
            val digits = buildString(digitsLen) { repeat(digitsLen) { append('0' + random.nextInt(10)) } }
            validCases.add(sign + digits)
        }
        for (value in validCases) {
            assertEquals(BigInteger(value), parseFacturaeSerialNumber(value))
        }
        val invalidCases = mutableListOf(
            "", "-", "+", " 123", "123 ", "\u0661\u0662\u0663", "12a",
            "9".repeat(65), "-" + "9".repeat(64), "9".repeat(4_096),
        )
        repeat(12) {
            val length = random.nextInt(65, 513)
            invalidCases.add(buildString(length) { repeat(length) { append('0' + random.nextInt(10)) } })
        }
        for (value in invalidCases) {
            assertThrows(IllegalArgumentException::class.java) {
                parseFacturaeSerialNumber(value)
            }
        }
    }

    @Test fun oversizedAndMalformedX509SerialNumbersAreRejected() {
        val random = Random(260614)
        val payload = facturaePayload("3.2.2",
            "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml", random.nextInt())
        val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPED, payload,
            algorithm = SigningAlgorithm.SHA256_WITH_RSA, identity = freshSyntheticIdentity())
        val valid = signPolicy(fixture, "Ohixl6upD6av8N7pEvDABhEL6hM=")
        val actualSerial = fixture.identity.certificate.serialNumber.toString()
        val atBoundDoc = NativeSigningXml.parse(valid)
        atBoundDoc.getElementsByTagNameNS(NativeSigningXml.DS, "X509SerialNumber").item(0).textContent =
            actualSerial.padStart(64, '0')
        assertEquals(XsigCryptographicStatus.VERIFIED,
            XsigVerifier.verify(XsigSyntheticFixtures.resign(atBoundDoc, fixture), null).cryptographicStatus)
        val arabicIndic = actualSerial.map { ('\u0660'.code + (it - '0')).toChar() }.joinToString("")
        val badSerials = mutableListOf(
            "", "-", "+", " $actualSerial", arabicIndic,
            actualSerial.padStart(65, '0'), actualSerial.padStart(4_096, '0'),
        )
        repeat(8) {
            badSerials.add(actualSerial.padStart(random.nextInt(65, 513), '0'))
        }
        for (serial in badSerials) {
            val doc = NativeSigningXml.parse(valid)
            doc.getElementsByTagNameNS(NativeSigningXml.DS, "X509SerialNumber").item(0).textContent = serial
            val tampered = XsigSyntheticFixtures.resign(doc, fixture)
            assertEquals("serialLen=${serial.length}", XsigCryptographicStatus.INVALID,
                XsigVerifier.verify(tampered, null).cryptographicStatus)
        }
    }

    private fun facturaePayload(version: String, ns: String, nonce: Int): ByteArray =
        ("<fe:Facturae xmlns:fe='$ns'><FileHeader><SchemaVersion>$version</SchemaVersion>" +
            "</FileHeader><Invoices><Invoice>Peña Ávila $nonce</Invoice></Invoices></fe:Facturae>").toByteArray()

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
