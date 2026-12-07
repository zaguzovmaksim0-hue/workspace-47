package dev.junta.firmamobile.afirma.servlet

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaServletBoundariesPropertyTest {
    @Test fun invalidCarriersHaveOneOutwardFailureWithoutProviderDetails() {
        val failures = AfirmaAesParameters(ByteArray(16), ByteArray(16)).use { aes ->
            listOf("", "!", "AA==", Base64.getUrlEncoder().encodeToString(ByteArray(16))).map { wire ->
                assertThrows(IllegalArgumentException::class.java) { aes.decode(wire) }
            }
        } + listOf("8.AA==", "0.AA==", "1.").map { wire ->
            assertThrows(IllegalArgumentException::class.java) { AfirmaIntermediateCipher.decode(wire, "12345678") }
        }
        assertEquals(setOf("Invalid AutoFirma carrier"), failures.map { it.message }.toSet())
        assertTrue(failures.all { it.cause == null })
    }

    @Test fun seededOwnedCarriersRoundTripWithoutChangingCallerBuffers() {
        val random = Random(0xAFF162)
        repeat(50) {
            val key = random.nextBytes(listOf(16, 24, 32).random(random))
            val iv = random.nextBytes(16)
            val payload = random.nextBytes(random.nextInt(0, 257))
            val expected = payload.copyOf()
            val original = AfirmaAesParameters(key, iv)
            original.copy().use { copy ->
                val encoded = original.encode(payload)
                original.close()
                iv.fill(0); key.fill(0)
                assertArrayEquals(expected, copy.decode(encoded))
                assertThrows(IllegalStateException::class.java) { original.decode(encoded) }
            }
            val legacy = AfirmaIntermediateCipher.encode(payload, "12345678")
            val finalPiece = AfirmaIntermediateCipher.encodeLast(payload, "12345678")
            // AutoScript trims an additional block on the final wire piece.
            assertArrayEquals(expected + ByteArray(8), AfirmaIntermediateCipher.decode(finalPiece, "12345678"))
            assertArrayEquals(expected, AfirmaIntermediateCipher.decode(legacy, "12345678"))
            assertArrayEquals(expected, payload)
        }
    }

    @Test fun signingFilterExcludesDniAuthenticationButNotItsSigningOrAnOrdinaryCertificate() {
        val dni = "CN=AC DNIE Pruebas,OU=DNIE,O=DIRECCION GENERAL DE LA POLICIA,C=ES"
        val ordinary = certificate("CN=Entidad de pruebas,C=ES", KeyUsage.digitalSignature)
        val der = Base64.getEncoder().encodeToString(ordinary.encoded)
        assertNull(NativeCertificateConstraint.parse("encodedcert:encodedcert:$der"))
        val filter = requireNotNull(NativeCertificateConstraint.parse("signingCert:true"))
        filter.use {
            assertFalse(it.matches(certificate(dni, KeyUsage.digitalSignature)))
            assertTrue(it.matches(certificate(dni, KeyUsage.nonRepudiation)))
            assertTrue(it.matches(ordinary))
        }
    }

    @Test fun issuerRulesPreserveAccentsEscapeOctetsAndCombineWithoutLoosening() {
        val cert = certificate("CN=Peña Pública,O=Autonomía,C=ES", KeyUsage.digitalSignature)
        for (rule in listOf("(cn=peña pública)", "(CN=Pe\\c3\\b1a*)", "(&(cn=PE*A)(|(o=Autonomía)(c=PT)))",
            "(&(!(CN=CiberCentro*))(!(CN=GobCanCA))(!(O=PKI)))", "(2.5.4.3=*)")) {
            requireNotNull(NativeCertificateConstraint.parse("issuer.rfc2254:$rule")).use {
                assertTrue(rule, it.matches(cert))
            }
        }
        for (rule in listOf("(CN=Pena*)", "(C=PT)", "(&(CN=Peña*)(O=Distinta))", "(!(CN=*Pública))")) {
            requireNotNull(NativeCertificateConstraint.parse("issuer.rfc2254:$rule")).use {
                assertFalse(rule, it.matches(cert))
            }
        }
        for (invalid in listOf("CN=example", "()", "(&)", "(!(CN=a)(CN=b))", "(CN=\\xx)", "(CN=x)tail", "(CN~=x)")) {
            assertNull(NativeCertificateConstraint.parse("issuer.rfc2254:$invalid"))
        }
    }

    @Test fun seededDerBudgetAndPdfRangesStayWithinTheirEnvelopes() {
        val random = Random(0x47D0C)
        repeat(64) {
            val n = random.nextInt(1, 120)
            val leaf = byteArrayOf(4, n.toByte()) + random.nextBytes(n)
            assertTrue(NativeCmsBounds.accepts(leaf, leaf.size))
            assertFalse(NativeCmsBounds.accepts(leaf, leaf.size - 1))
            val prefix = "%PDF-fixture".toByteArray()
            val tail = random.nextBytes(random.nextInt(1, 64))
            val document = prefix + "<00>".toByteArray() + tail
            val range = intArrayOf(0, prefix.size, prefix.size + 4, tail.size)
            assertArrayEquals(prefix + tail, NativePdfByteRange.extract(document, range, prefix))
            range[2] = Int.MAX_VALUE
            assertNull(NativePdfByteRange.extract(document, range, prefix))
            assertNull(NativePdfRevisionRange.revisionEnd(document, range))
        }
        // X.690: numbers below 31 must use the single-octet tag.
        assertFalse(NativeCmsBounds.accepts(byteArrayOf(0x1f, 4, 0), 3))
        assertTrue(NativeCmsBounds.accepts(byteArrayOf(0x1f, 31, 0), 3))
    }

    @Test fun triphaseDocumentEnforcesSignCountOnInput() {
        fun xml(count: Int): ByteArray = buildString {
            append("<xml><firmas>")
            repeat(count) { append("<firma Id=\"doc$it\"/>") }
            append("</firmas></xml>")
        }.toByteArray()
        assertEquals(32, NativeTriphaseXml.parse(xml(32))?.signs?.size)
        assertNull(NativeTriphaseXml.parse(xml(33)))
    }

    private fun certificate(issuer: String, usage: Int): X509Certificate {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val builder = JcaX509v3CertificateBuilder(
            X500Name(issuer), BigInteger.ONE, Date(0), Date(4_000_000_000_000L),
            X500Name("CN=Persona de prueba,C=ES"), pair.public,
        )
        builder.addExtension(Extension.keyUsage, true, KeyUsage(usage))
        return JcaX509CertificateConverter().getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private))
        )
    }
}
