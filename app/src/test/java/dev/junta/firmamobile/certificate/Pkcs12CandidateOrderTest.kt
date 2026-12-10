package dev.junta.firmamobile.certificate

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Date
import kotlin.random.Random
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Pkcs12CandidateOrderTest {
    private val now = Instant.parse("2030-06-01T00:00:00Z")
    private val provider = BouncyCastleProvider()
    private val rsaKeys = KeyPairGenerator.getInstance("RSA").run { initialize(1024); generateKeyPair() }

    @Test
    fun permitsDocumentSigningAcceptsAbsentOrDigitalSignatureOrNonRepudiationOnly() {
        val absent = buildCert("CN=Absent", now.minusSeconds(60), now.plusSeconds(60), keyUsage = null)
        val digSig = buildCert("CN=DigSig", now.minusSeconds(60), now.plusSeconds(60), KeyUsage.digitalSignature)
        val nonRep = buildCert("CN=NonRep", now.minusSeconds(60), now.plusSeconds(60), KeyUsage.nonRepudiation)
        val encOnly = buildCert("CN=EncOnly", now.minusSeconds(60), now.plusSeconds(60), KeyUsage.keyEncipherment)
        val crlOnly = buildCert("CN=CrlOnly", now.minusSeconds(60), now.plusSeconds(60), KeyUsage.cRLSign)

        assertTrue(absent.permitsDocumentSigning())
        assertTrue(digSig.permitsDocumentSigning())
        assertTrue(nonRep.permitsDocumentSigning())
        assertFalse(encOnly.permitsDocumentSigning())
        assertFalse(crlOnly.permitsDocumentSigning())
    }

    @Test
    fun orderedPkcs12CandidatesHandlesEmptyMissingAndSanitizesNames() {
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        assertNull(orderedPkcs12Candidates(ks, emptyList(), now))
        assertNull(orderedPkcs12Candidates(ks, listOf("missing"), now))

        val bidiCert = buildCert(
            "CN=Owner\u202ETrap", now.minusSeconds(60), now.plusSeconds(600), KeyUsage.digitalSignature,
        )
        ks.setCertificateEntry("bidi", bidiCert)
        val ordered = orderedPkcs12Candidates(ks, listOf("bidi"), now)
        assertNotNull(ordered)
        val (alias, candidate) = ordered!!.single()
        assertEquals("bidi", alias)
        assertEquals(1, candidate.number)
        assertFalse(candidate.summary.ownerName.contains('\u202E'))
        assertEquals(sha256(bidiCert), candidate.certificateSha256)
    }

    @Test
    fun orderedPkcs12CandidatesPrioritizesEligibilityValidityBoundariesAndTieBreakers() {
        val eligibleLaterA = buildCert("CN=EligibleLaterA", now, now.plusSeconds(3_600), KeyUsage.digitalSignature)
        val eligibleLaterB = buildCert("CN=EligibleLaterB", now, now.plusSeconds(3_600), KeyUsage.digitalSignature)
        val eligibleBoundary = buildCert(
            "CN=EligibleBoundary", now.minusSeconds(100), now, KeyUsage.nonRepudiation,
        )
        val expired = buildCert("CN=Expired", now.minusSeconds(200), now.minusSeconds(1), KeyUsage.digitalSignature)
        val notYetValid = buildCert("CN=Future", now.plusSeconds(1), now.plusSeconds(7_200), KeyUsage.digitalSignature)
        val wrongUsage = buildCert(
            "CN=WrongUsage", now.minusSeconds(10), now.plusSeconds(9_999), KeyUsage.keyEncipherment,
        )

        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setCertificateEntry("b-alias", eligibleLaterB)
            setCertificateEntry("a-alias", eligibleLaterA)
            setCertificateEntry("boundary", eligibleBoundary)
            setCertificateEntry("expired", expired)
            setCertificateEntry("future", notYetValid)
            setCertificateEntry("wrong-usage", wrongUsage)
        }
        val aliases = listOf("expired", "wrong-usage", "b-alias", "future", "boundary", "a-alias")
        val ordered = orderedPkcs12Candidates(ks, aliases, now)!!

        val expectedLater = listOf(
            "a-alias" to sha256(eligibleLaterA),
            "b-alias" to sha256(eligibleLaterB),
        ).sortedBy { it.second }.map { it.first }
        assertEquals(
            expectedLater + listOf("boundary", "wrong-usage", "future", "expired"),
            ordered.map { it.first },
        )
        assertEquals((1..6).toList(), ordered.map { it.second.number })
    }

    @Test
    fun orderedPkcs12CandidatesIsPermutationInvariantProperty() {
        val random = Random(13025)
        val pool = (1..6).map { idx ->
            val fromOffset = random.nextLong(-5_000, 1_000)
            val untilOffset = fromOffset + random.nextLong(100, 10_000)
            val usage = when (idx % 3) {
                0 -> KeyUsage.digitalSignature
                1 -> KeyUsage.keyEncipherment
                else -> null
            }
            "alias-$idx" to buildCert(
                "CN=User-$idx",
                now.plusSeconds(fromOffset),
                now.plusSeconds(untilOffset),
                usage,
                serial = BigInteger.valueOf(idx.toLong()),
            )
        }
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            pool.forEach { (alias, cert) -> setCertificateEntry(alias, cert) }
        }
        val baseline = orderedPkcs12Candidates(ks, pool.map { it.first }, now)!!
        repeat(20) {
            val shuffled = pool.map { it.first }.shuffled(random)
            val actual = orderedPkcs12Candidates(ks, shuffled, now)!!
            assertEquals(baseline.map { it.first }, actual.map { it.first })
            assertEquals(baseline.map { it.second.number }, actual.map { it.second.number })
            assertEquals(baseline.map { it.second.certificateSha256 }, actual.map { it.second.certificateSha256 })
        }
    }

    private fun buildCert(
        dn: String,
        validFrom: Instant,
        validUntil: Instant,
        keyUsage: Int?,
        serial: BigInteger = BigInteger.ONE,
    ): X509Certificate {
        val name = X500Name(dn)
        val builder = JcaX509v3CertificateBuilder(
            name,
            serial,
            Date.from(validFrom),
            Date.from(validUntil),
            name,
            rsaKeys.public,
        )
        if (keyUsage != null) {
            builder.addExtension(Extension.keyUsage, true, KeyUsage(keyUsage))
        }
        val signer = JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(rsaKeys.private)
        return JcaX509CertificateConverter().setProvider(provider).getCertificate(builder.build(signer))
    }

    private fun sha256(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
}
