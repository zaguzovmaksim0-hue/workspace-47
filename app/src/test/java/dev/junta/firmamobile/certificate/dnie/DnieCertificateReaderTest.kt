package dev.junta.firmamobile.certificate.dnie

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.time.Instant
import java.util.Date
import java.util.Random
import java.util.zip.DeflaterOutputStream
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DnieCertificateReaderTest {
    @Test fun fullSyntheticCardChecksBothRolesAcrossAuthenticatedBinaryChunks() {
        val files = syntheticFiles()
        val link = SyntheticCertificateLink(files)
        val report = DniePace(VectorEntropy()).read(link, syntheticCan(), DnieCertificateReader::inspect)
        assertEquals(end, report.authentication.until)
        assertEquals(end.plusSeconds(86400), report.signature.until)
        assertTrue(link.done)
        link.assertCleared()
        val wrong = SyntheticCertificateLink(files, wrongSelectedId = true)
        assertThrows(DnieFailure::class.java) {
            DniePace(VectorEntropy()).read(wrong, syntheticCan(), DnieCertificateReader::inspect)
        }
        assertEquals(10, wrong.count)
        wrong.assertCleared()
        for (step in 8..link.count) {
            val lost = SyntheticCertificateLink(files, loseAt = step)
            val failure = assertThrows(DnieFailure::class.java) {
                DniePace(VectorEntropy()).read(lost, syntheticCan(), DnieCertificateReader::inspect)
            }
            assertEquals(DnieFailure.Reason.CONNECTION_LOST, failure.reason)
            assertEquals(step, lost.count)
            lost.assertCleared()
        }
    }

    @Test fun exposesOnlyRoleDatesReadingEachPublicFileOnceAndWipesAllRawMaterial() {
        val frames = mutableListOf<ByteArray>()
        val requests = mutableListOf<DnieFile>()
        val report = DnieCertificateReader.inspect { file ->
            requests += file
            when (file) {
                DnieFile.DIRECTORY -> certificateDirectory()
                DnieFile.AUTHENTICATION -> compressed(auth)
                DnieFile.SIGNATURE -> sign.copyOf()
            }.also(frames::add)
        }
        assertEquals(listOf(DnieFile.DIRECTORY, DnieFile.AUTHENTICATION, DnieFile.SIGNATURE), requests)
        assertTrue(frames.all { bytes -> bytes.all { it == 0.toByte() } })
        assertEquals(start, report.authentication.from)
        assertEquals(end, report.authentication.until)
        assertEquals(end.plusSeconds(86400), report.signature.until)
        assertFalse(report.toString().contains("Synthetic"))
        assertEquals(DnieDateState.NOT_YET, report.signature.stateAt(start.minusSeconds(1)))
        assertEquals(DnieDateState.IN_RANGE, report.authentication.stateAt(start))
        assertEquals(DnieDateState.IN_RANGE, report.authentication.stateAt(end))
        assertEquals(DnieDateState.EXPIRED, report.authentication.stateAt(end.plusSeconds(1)))
    }

    @Test fun noUnrelatedReadsForAmbiguousRedirectedOrTruncatedDirectories() {
        val a = entry("CertAutenticacion", "60617001")
        val b = entry("CertFirmaDigital", "60617002")
        val invalid = listOf(
            a, b, a + a + b, a + b + b,
            a + entry("CertFirmaDigital", "60617001"),
            a + entry("CertFirmaDigital", "60617003"),
            a + entry("CertFirmaDigital", "50156001"),
            a + entry("CertFirmaDigital", "3F0060617002"),
            a + entry("CertFirmaDigital ", "60617002"),
            a + entry("CertFirmaDigital", "60617002", partial = true),
            a + b + "3000".bytes(), a + b + "FF00".bytes(), ByteArray(8193),
        ) + b.indices.map { a + b.copyOf(it) }
        invalid.forEach { directory ->
            var reads = 0
            assertThrows(DnieFailure::class.java) {
                DnieCertificateReader.inspect {
                    assertEquals(DnieFile.DIRECTORY, it)
                    reads++
                    directory.copyOf()
                }
            }
            assertEquals(1, reads)
        }
    }

    @Test fun matchingPolicyAndKeyUsageAreBothRequiredButDoNotProveTrust() {
        val wrong = listOf(
            sign, auth + auth, auth + 0, auth.copyOf(auth.size - 1),
            certificate(AUTH, KeyUsage.nonRepudiation),
            certificate(AUTH, KeyUsage.digitalSignature or KeyUsage.nonRepudiation),
            certificate(SIGN, KeyUsage.digitalSignature),
            certificate(AUTH, KeyUsage.digitalSignature, ca = true),
            certificate(AUTH, KeyUsage.digitalSignature, includePolicy = false),
            certificate(AUTH, KeyUsage.digitalSignature, small = true),
            certificate(AUTH, KeyUsage.digitalSignature, extraPolicy = SIGN),
        )
        wrong.forEach { candidate ->
            var reads = 0
            val bytes = candidate.copyOf()
            val failure = assertThrows(DnieFailure::class.java) {
                DnieCertificateReader.inspect {
                    reads++
                    if (it == DnieFile.DIRECTORY) certificateDirectory() else bytes
                }
            }
            assertEquals(2, reads)
            assertTrue(bytes.all { it == 0.toByte() })
            assertEquals(null, failure.cause)
        }
    }

    @Test fun impossibleCalendarDatesCannotTurnIntoAMarchValidityPeriod() {
        // Change only a public test fixture's fixed-width validity fields. No signature trust is inferred.
        fun replaceTime(before: String, after: String): ByteArray {
            val encoded = sign.toString(Charsets.ISO_8859_1)
            check(before.length == after.length && before in encoded)
            return encoded.replaceFirst(before, after).toByteArray(Charsets.ISO_8859_1)
        }
        val invalid = listOf(
            replaceTime("250102120000Z", "250229120000Z"),
            replaceTime("280103120000Z", "270229120000Z"),
            replaceTime("280103120000Z", "280231120000Z"),
        )
        for (candidate in invalid) {
            assertThrows(DnieFailure::class.java) { DnieX509.dates(candidate, DnieFile.SIGNATURE) }
        }
        val leap = replaceTime("280103120000Z", "280229120000Z")
        val dates = DnieX509.dates(leap, DnieFile.SIGNATURE)
        assertEquals(Instant.parse("2028-02-29T12:00:00Z"), dates.until)
    }

    @Test fun boundedZlibRequiresExactLengthsChecksumAndNoAdditionalPayload() {
        val packed = compressed(auth)
        val valid = DnieCertificateBytes.unpack(packed)
        assertArrayEquals(auth, valid)
        val malicious = listOf(
            packed + 1, packed.copyOf(packed.lastIndex),
            packed.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() },
            packed.copyOf().also { it[0]++ }, packed.copyOf().also { it[0]-- },
            packed.copyOf().also { it[4]++ }, packed.copyOf().also { it[4]-- },
            packed.copyOf().also { it[3] = -1 },
            packed.copyOf().also { it[7] = -1 },
            compressed(ByteArray(100_000)), compressed(ByteArray(100_000)).also { it[2] = 0; it[1] = 1 },
            ByteArray(0), ByteArray(7), ByteArray(8), ByteArray(8193),
        )
        malicious.forEach { assertThrows(DnieFailure::class.java) { DnieCertificateBytes.unpack(it) } }
    }

    @Test fun nestingAndAllSeededCorruptionStayBoundedWithoutProviderExceptions() {
        var der: ASN1Primitive = DEROctetString(byteArrayOf())
        repeat(45) { der = DERSequence(der) }
        val random = Random(0x6004)
        val invalid = listOf(der.encoded, "308030000000".bytes(), "3082000130".bytes())
        invalid.forEach { value ->
            assertThrows(DnieFailure::class.java) { DnieX509.dates(value, DnieFile.SIGNATURE) }
        }
        repeat(1024) {
            val input = ByteArray(random.nextInt(2048)).also(random::nextBytes)
            if (input.isNotEmpty()) input[0] = 0x30
            assertThrows(DnieFailure::class.java) { DnieX509.dates(input, DnieFile.AUTHENTICATION) }
        }
    }

    @Test fun seededMutationsNeverExposeAProviderExceptionOrGrantAValidationResult() {
        val random = Random(0x7002)
        repeat(1024) {
            val mutated = sign.copyOf()
            val index = random.nextInt(mutated.size)
            mutated[index] = (mutated[index].toInt() xor (1 shl random.nextInt(8))).toByte()
            val result = runCatching { DnieX509.dates(mutated, DnieFile.SIGNATURE) }
            if (result.isFailure) assertTrue(result.exceptionOrNull() is DnieFailure)
            else assertTrue(result.getOrThrow().from < result.getOrThrow().until)
        }
        // Deliberately unsigned evidence: this reader does not verify an issuer signature.
        val changed = sign.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertEquals(end.plusSeconds(86400), DnieX509.dates(changed, DnieFile.SIGNATURE).until)
    }

    companion object {
        private const val AUTH = "2.16.724.1.2.2.2.4"
        private const val SIGN = "2.16.724.1.2.2.2.3"
        private val start = Instant.parse("2025-01-02T12:00:00Z")
        private val end = Instant.parse("2028-01-02T12:00:00Z")
        private fun key(size: Int, seed: Int) = KeyPairGenerator.getInstance("RSA").apply {
            initialize(size, SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed.toLong()) })
        }.generateKeyPair()
        private val authority by lazy { key(2048, 100) }
        private val authKey by lazy { key(2048, 200) }
        private val signKey by lazy { key(2048, 300) }
        private val auth by lazy { certificate(AUTH, KeyUsage.digitalSignature) }
        private val sign by lazy { certificate(SIGN, KeyUsage.nonRepudiation) }

        private fun certificate(
            policy: String,
            usage: Int,
            ca: Boolean = false,
            includePolicy: Boolean = true,
            small: Boolean = false,
            extraPolicy: String? = null,
        ): ByteArray {
            val pair = when {
                small -> key(1024, 400)
                policy == AUTH -> authKey
                else -> signKey
            }
            val until = if (policy == AUTH) end else end.plusSeconds(86400)
            val builder = JcaX509v3CertificateBuilder(
                X500Name("CN=Synthetic Test"), BigInteger.ONE, Date.from(start), Date.from(until),
                X500Name("CN=Synthetic Holder"), pair.public,
            )
            builder.addExtension(Extension.keyUsage, true, KeyUsage(usage))
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(ca))
            if (includePolicy) {
                val policies = listOfNotNull(policy, extraPolicy).map { PolicyInformation(ASN1ObjectIdentifier(it)) }
                builder.addExtension(Extension.certificatePolicies, false, CertificatePolicies(policies.toTypedArray()))
            }
            return builder.build(JcaContentSignerBuilder("SHA256withRSA").build(authority.private)).encoded
        }

        private fun entry(label: String, path: String, partial: Boolean = false): ByteArray {
            val encoded = DEROctetString(path.bytes())
            val route = if (partial) DERSequence(arrayOf(encoded, DEROctetString(byteArrayOf()))) else DERSequence(encoded)
            val fields = arrayOf(
                DERSequence(DERUTF8String(label)), DERSequence(DEROctetString(byteArrayOf(1))),
                DERTaggedObject(true, 1, DERSequence(route)),
            )
            return DERSequence(fields).encoded
        }

        internal fun syntheticFiles(): Map<DnieFile, ByteArray> = mapOf(
            DnieFile.DIRECTORY to certificateDirectory(),
            DnieFile.AUTHENTICATION to compressed(auth),
            DnieFile.SIGNATURE to sign.copyOf(),
        )

        private fun certificateDirectory(): ByteArray = entry("CertFirmaDigital", "60617002") +
            entry("CertCAIntermediaDGP", "60617003") + entry("CertAutenticacion", "60617001")

        private fun compressed(data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            DeflaterOutputStream(out).use { it.write(data) }
            val zipped = out.toByteArray()
            return ByteBuffer.allocate(8 + zipped.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(data.size).putInt(zipped.size).put(zipped).array()
        }
    }
}
