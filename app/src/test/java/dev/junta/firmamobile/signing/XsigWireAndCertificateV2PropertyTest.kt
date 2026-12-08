package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import java.nio.charset.Charset
import java.security.cert.X509Certificate
import java.util.Base64
import kotlin.random.Random
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.IssuerSerial
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class XsigWireAndCertificateV2PropertyTest {
    private val charsets = listOf(Charsets.UTF_8, Charsets.ISO_8859_1, Charsets.UTF_16LE, Charsets.UTF_16BE, Charsets.UTF_16)

    @Test fun physicalEncodingDoesNotChangeTheVerifiedSignedInfoset() {
        val random = Random(829733)
        val cases = listOf(
            SigningAlgorithm.SHA256_WITH_RSA to freshSyntheticIdentity(),
            SigningAlgorithm.SHA256_WITH_ECDSA to syntheticEcIdentity("secp256r1"),
            SigningAlgorithm.SHA384_WITH_ECDSA to syntheticEcIdentity("secp384r1"),
            SigningAlgorithm.SHA512_WITH_ECDSA to syntheticEcIdentity("secp521r1"),
        )
        cases.forEach { (algorithm, identity) ->
            for (packaging in NativeXadesPackaging.values()) {
                val data = "<informe>Peña &amp; Ávila ${random.nextInt()}</informe>".toByteArray()
                val fixture = XsigSyntheticFixtures.sign(packaging, data, "application/xml", "A Coruña", algorithm, identity)
                val original = data.takeIf { packaging == NativeXadesPackaging.EXTERNALLY_DETACHED }
                val document = NativeSigningXml.parse(fixture.bytes)
                val issuer = issuerSerial(identity.certificate).takeIf { random.nextBoolean() }
                XsigSyntheticFixtures.useV2(document, issuer)
                val v2 = XsigSyntheticFixtures.resign(document, fixture)
                for (bytes in listOf(fixture.bytes, v2)) {
                    for (charset in charsets.shuffled(random)) {
                        val wire = reencode(bytes, charset)
                        val copy = wire.copyOf()
                        val result = XsigVerifier.verify(wire, original)
                        assertEquals("$algorithm $packaging $charset", XsigCryptographicStatus.VERIFIED, result.cryptographicStatus)
                        assertEquals(XsigCertificateTrust.NOT_EVALUATED, result.certificateTrust)
                        assertArrayEquals(copy, wire)
                    }
                }
            }
        }
    }

    @Test fun independentlyResignedSha256WithSha1DataOrPropertiesIsInvalid() {
        val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPING, "original".toByteArray())
        assertWeakReferencesRejected(fixture, listOf(0, 1, 2))
    }

    @Test fun seededMixedDigestPolicyAcrossKeyTypesAndPackaging() {
        val random = Random(489012)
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
            for (packaging in NativeXadesPackaging.values().toList().shuffled(random)) {
                val data = "<informe>Peña ${random.nextInt()}</informe>".toByteArray()
                val fixture = XsigSyntheticFixtures.sign(packaging, data, "application/xml", null, algorithm, identity)
                assertWeakReferencesRejected(fixture, listOf(0, 1, 2).shuffled(random))
            }
        }
    }

    private fun assertWeakReferencesRejected(fixture: SyntheticXsig, indices: List<Int>) {
        val original = fixture.payload.takeIf { fixture.options.packaging == NativeXadesPackaging.EXTERNALLY_DETACHED }
        val document = NativeSigningXml.parse(fixture.bytes)
        XsigSyntheticFixtures.useV2(document)
        val valid = XsigSyntheticFixtures.resign(document, fixture)
        assertEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(valid, original).cryptographicStatus)
        for (index in indices) {
            val weak = XsigSyntheticFixtures.resign(NativeSigningXml.parse(valid), fixture, index)
            assertEquals("${fixture.algorithm} ${fixture.options.packaging} ref=$index",
                XsigCryptographicStatus.INVALID, XsigVerifier.verify(weak, original).cryptographicStatus)
        }
    }

    @Test fun resignedV2WithIncorrectCertificateBindingIsStillInvalid() {
        val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPING, "original".toByteArray())
        val other = freshSyntheticIdentity()
        for (differentIssuer in listOf(false, true)) {
            val document = NativeSigningXml.parse(fixture.bytes)
            XsigSyntheticFixtures.useV2(document, issuerSerial(if (differentIssuer) other.certificate else fixture.identity.certificate))
            if (!differentIssuer) {
                val binding = document.getElementsByTagNameNS(NativeSigningXml.XADES, "CertDigest").item(0)
                NativeSigningXml.one(binding, NativeSigningXml.DS, "DigestValue").textContent =
                    Base64.getEncoder().encodeToString(ByteArray(32))
            }
            val signed = XsigSyntheticFixtures.resign(document, fixture)
            assertEquals(XsigCryptographicStatus.INVALID, XsigVerifier.verify(signed, null).cryptographicStatus)
        }
    }

    @Test fun v2StillBindsTheOriginalDocumentAndSignatureValue() {
        val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.EXTERNALLY_DETACHED, "original".toByteArray())
        val document = NativeSigningXml.parse(fixture.bytes)
        XsigSyntheticFixtures.useV2(document)
        val signed = XsigSyntheticFixtures.resign(document, fixture)
        assertEquals(XsigCryptographicStatus.ORIGINAL_REQUIRED, XsigVerifier.verify(signed, null).cryptographicStatus)
        assertEquals(XsigCryptographicStatus.INVALID, XsigVerifier.verify(signed, "different".toByteArray()).cryptographicStatus)
        val parsed = NativeSigningXml.parse(signed)
        parsed.getElementsByTagNameNS(NativeSigningXml.DS, "SignatureValue").item(0).textContent = "AA=="
        assertEquals(XsigCryptographicStatus.INVALID,
            XsigVerifier.verify(NativeSigningXml.serialize(parsed), fixture.payload).cryptographicStatus)
    }

    @Test fun conflictingOrUnknownEncodingsAndDoctypesRemainUnsupported() {
        val fixture = XsigSyntheticFixtures.sign(NativeXadesPackaging.ENVELOPING, byteArrayOf(123))
        val content = String(fixture.bytes, Charsets.UTF_8).substringAfter("?>")
        val falselyDeclared = ("<?xml version='1.0' encoding='UTF-8'?>" + content).toByteArray(Charsets.UTF_16)
        assertNotEquals(XsigCryptographicStatus.VERIFIED, XsigVerifier.verify(falselyDeclared, null).cryptographicStatus)
        for (charset in charsets) {
            val doc = "<?xml version='1.0' encoding='${charset.name()}'?><!DOCTYPE Signature>$content"
            assertEquals(XsigCryptographicStatus.UNSUPPORTED, XsigVerifier.verify(doc.toByteArray(charset), null).cryptographicStatus)
        }
        val unknown = ("<?xml version='1.0' encoding='unsupported'?>" + content).toByteArray()
        assertEquals(XsigCryptographicStatus.UNSUPPORTED, XsigVerifier.verify(unknown, null).cryptographicStatus)
    }

    private fun issuerSerial(cert: X509Certificate): ByteArray =
        IssuerSerial(GeneralNames(GeneralName(X500Name.getInstance(cert.issuerX500Principal.encoded))), cert.serialNumber).getEncoded("DER")

    private fun reencode(bytes: ByteArray, charset: Charset): ByteArray {
        val xml = String(bytes, Charsets.UTF_8).substringAfter("?>")
        return ("<?xml version='1.0' encoding='${charset.name()}'?>" + xml).toByteArray(charset)
    }
}
