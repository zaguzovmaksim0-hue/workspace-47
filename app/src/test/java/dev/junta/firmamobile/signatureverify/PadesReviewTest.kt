package dev.junta.firmamobile.signatureverify

import dev.junta.firmamobile.signing.SigningAlgorithm
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PadesReviewTest {
    @Test fun cadesRsaRevealsOnlyTheBoundSubjectAndSignerClaimNotIndependentTrust() {
        val pdf = SyntheticPades.sign()
        val before = pdf.copyOf()
        val result = PadesReview.inspect(pdf)
        assertArrayEquals(before, pdf)
        assertEquals(PdfIntegrity.COVERED_BY_SIGNATURE, result.integrity)
        assertEquals(TrustAssessment.NOT_CHECKED, result.certificateTrust)
        assertEquals(TrustAssessment.NOT_CHECKED, result.revocation)
        assertEquals(TrustAssessment.NOT_CHECKED, result.timestampTrust)
        val row = result.signatures.single()
        assertEquals(RevisionStatus.VERIFIED, row.status)
        assertEquals(pdf.size, row.revisionEnd)
        assertFalse(row.hasLaterBytes)
        val claims = checkNotNull(row.certificateClaims)
        assertEquals("Fixture Person", claims.commonName)
        assertEquals("12345678Z", claims.personNif)
        assertEquals("B12345674", claims.organizationNif)
        assertEquals(Instant.parse(SyntheticPades.UTC), row.dates?.pdfClaim)
        assertNull(row.dates?.cmsClaim)
        for (value in listOf(result, result.signatures, row, claims, row.dates)) {
            for (secret in listOf("Fixture", "1234567", "Not the signer", "2026-04-03")) {
                assertFalse(value.toString().contains(secret))
            }
        }
    }

    @Test fun allIncrementalSignaturesAreOrderedAndChangesAreRelativeToEachSigner() {
        val rsa = SyntheticPades.sign()
        val ec = SyntheticPades.sign(rsa, elliptic = true, subject = "CN=Fixture EC")
        val review = PadesReview.inspect(ec)
        assertEquals(PdfIntegrity.COVERED_BY_SIGNATURE, review.integrity)
        assertEquals(listOf(RevisionStatus.VERIFIED, RevisionStatus.VERIFIED), review.signatures.map { it.status })
        assertEquals(listOf("Fixture Person", "Fixture EC"), review.signatures.map { it.certificateClaims?.commonName })
        assertEquals(listOf(SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA256_WITH_ECDSA),
            review.signatures.map { it.algorithm })
        assertEquals(listOf(rsa.size, ec.size), review.signatures.map { it.revisionEnd })
        assertEquals(listOf(true, false), review.signatures.map { it.hasLaterBytes })
        assertFalse(review.unsignedChanges)
        for (updated in listOf(SyntheticPades.unsignedUpdate(ec), ec + "% extra bytes\n".toByteArray())) {
            val changed = PadesReview.inspect(updated)
            assertEquals(PdfIntegrity.CHANGES_AFTER_SIGNING, changed.integrity)
            assertTrue(changed.unsignedChanges)
            assertEquals(2, changed.signatures.size)
            assertTrue(changed.signatures.all { it.status == RevisionStatus.VERIFIED && it.hasLaterBytes })
        }
    }

    @Test fun brokenCoveredBytesNeverIdentifyAnUnverifiedSignerEvenWithAValidLaterSignature() {
        val pdf = SyntheticPades.sign().also { it[it.asText().indexOf("test revision")] = 'T'.code.toByte() }
        val result = PadesReview.inspect(pdf)
        assertEquals(PdfIntegrity.NOT_VERIFIED, result.integrity)
        assertEquals(RevisionStatus.NOT_VERIFIED, result.signatures.single().status)
        assertNull(result.signatures.single().certificateClaims)
        assertNull(result.signatures.single().dates)
        val later = PadesReview.inspect(SyntheticPades.sign(pdf, elliptic = true, subject = "CN=Second"))
        assertEquals(PdfIntegrity.NOT_VERIFIED, later.integrity)
        assertEquals(listOf(RevisionStatus.NOT_VERIFIED, RevisionStatus.VERIFIED), later.signatures.map { it.status })
        assertNull(later.signatures.first().certificateClaims)
        assertEquals("Second", later.signatures.last().certificateClaims?.commonName)
    }

    @Test fun invalidRangeCertificateDigestOrSignatureValueFailClosed() {
        val pdf = SyntheticPades.sign()
        val range = pdf.copyOf().also { it[it.asText().lastIndexOf("/ByteRange [") + 12] = '1'.code.toByte() }
        val cms = pdf.copyOf().also {
            val pos = it.asText().lastIndexOf("/Contents <") + "/Contents <".length
            val posInSignature = it.asText().indexOf("0".repeat(256), pos) - 16
            check(posInSignature > pos)
            it[posInSignature] = if (it[posInSignature] == '0'.code.toByte()) '1'.code.toByte() else '0'.code.toByte()
        }
        assertEquals(RevisionStatus.NOT_VERIFIED, PadesReview.inspect(cms).signatures.single().status)
        for (bad in listOf(range, cms, SyntheticPades.sign(wrongBinding = true), SyntheticPades.sign(binding = false))) {
            val result = PadesReview.inspect(bad)
            assertEquals(PdfIntegrity.NOT_VERIFIED, result.integrity)
            assertTrue(result.signatures.none { it.status == RevisionStatus.VERIFIED || it.certificateClaims != null })
        }
    }

    @Test fun unsupportedSubfilterAndUnsignedDocumentsAreNotConfused() {
        val unsupported = PadesReview.inspect(SyntheticPades.sign(filter = "other.detached"))
        assertEquals(PdfIntegrity.UNSUPPORTED, unsupported.integrity)
        assertEquals(RevisionStatus.UNSUPPORTED, unsupported.signatures.single().status)
        assertNull(unsupported.signatures.single().certificateClaims)
        assertEquals(PdfIntegrity.NO_SIGNATURES, PadesReview.inspect(SyntheticPades.document()).integrity)
        assertEquals(PdfIntegrity.NOT_VERIFIED, PadesReview.inspect("text".toByteArray()).integrity)
        assertEquals(PdfIntegrity.LIMIT_EXCEEDED, PadesReview.inspect(ByteArray(PadesReview.MAX_BYTES + 1)).integrity)
    }

    @Test fun datesStaySeparateWithConflictsAndNoGuessedZone() {
        val conflict = PadesReview.inspect(SyntheticPades.sign(cmsDate = "2025-10-10T10:10:10Z"))
        val dates = checkNotNull(conflict.signatures.single().dates)
        assertEquals(Instant.parse(SyntheticPades.UTC), dates.pdfClaim)
        assertEquals(Instant.parse("2025-10-10T10:10:10Z"), dates.cmsClaim)
        assertTrue(dates.conflict)
        val matching = PadesReview.inspect(SyntheticPades.sign(cmsDate = SyntheticPades.UTC))
        assertFalse(checkNotNull(matching.signatures.single().dates).conflict)
        for (value in listOf(null, "D:20260230000000Z", "20260228", "D:20260228000000", "not-a-date")) {
            val row = PadesReview.inspect(SyntheticPades.sign(pdfDate = value, cmsDate = SyntheticPades.UTC))
                .signatures.single()
            assertNull(row.dates?.pdfClaim)
            assertEquals(Instant.parse(SyntheticPades.UTC), row.dates?.cmsClaim)
        }
    }

    @Test fun legacyDetachedCmsWithoutCertificateBindingDoesNotAttributeIdentity() {
        val pdf = SyntheticPades.sign(binding = false, filter = "adbe.pkcs7.detached")
        val result = PadesReview.inspect(pdf)
        assertEquals(PdfIntegrity.COVERED_BY_SIGNATURE, result.integrity)
        assertNull(result.signatures.single().certificateClaims)
    }

    @Test fun opaqueOrAmbiguousAttributesNeverBecomeARecognizedIdentifier() {
        val subjects = listOf(
            "CN=Holder 12345678Z,C=ES,SERIALNUMBER=12345678Z,O=VATES-B12345674",
            "CN=Fixture,C=ES,SERIALNUMBER=IDCES-12345678A,2.5.4.97=VATES-B12345673",
            "CN=Fixture,C=PT,SERIALNUMBER=IDCES-12345678Z,2.5.4.97=VATES-B12345674",
            "CN=Fixture,C=ES,SERIALNUMBER=IDCES-12345678Z,SERIALNUMBER=IDCES-12345678Z",
        )
        for (subject in subjects) {
            val cert = checkNotNull(PadesReview.inspect(SyntheticPades.sign(subject = subject))
                .signatures.single().certificateClaims)
            assertNull(cert.personNif)
            assertNull(cert.organizationNif)
        }
        val cert = PadesReview.inspect(SyntheticPades.sign(subject = "CN=one,CN=two,C=ES,SERIALNUMBER=IDCES-X1234567L"))
            .signatures.single().certificateClaims
        assertNull(cert?.commonName)
        assertEquals("X1234567L", cert?.personNif)
    }

    @Test fun aTerminalTimestampProvesOnlyItsOwnCoverageAndNeverBecomesTheSigner() {
        val signed = SyntheticPades.sign()
        val stamped = SyntheticPades.timestamp(signed)
        val proof = PadesReview.inspect(stamped)
        assertEquals(PdfIntegrity.COVERED_BY_DOCUMENT_TIMESTAMP, proof.integrity)
        assertEquals(TrustAssessment.NOT_CHECKED, proof.timestampTrust)
        val signer = proof.signatures.single()
        assertEquals("Fixture Person", signer.certificateClaims?.commonName)
        assertEquals(signed.size, signer.revisionEnd)
        assertTrue(signer.hasLaterBytes)
        assertEquals(Instant.parse(SyntheticPades.UTC), signer.dates?.pdfClaim)
        val invalidTimeStamp = stamped.copyOf().also {
            val afterSignature = it.asText().lastIndexOf("Field2")
            check(afterSignature > signed.size)
            it[afterSignature] = 'W'.code.toByte()
        }
        val damaged = PadesReview.inspect(invalidTimeStamp)
        assertEquals(PdfIntegrity.NOT_VERIFIED, damaged.integrity)
        assertEquals(RevisionStatus.VERIFIED, damaged.signatures.single().status)
        val changed = PadesReview.inspect(SyntheticPades.unsignedUpdate(stamped))
        assertEquals(PdfIntegrity.CHANGES_AFTER_SIGNING, changed.integrity)
        assertTrue(changed.unsignedChanges)
    }

    @Test fun verifyAllTheWayToTheHistoryBudgetNeverSilentlyDropTheNinthEntry() {
        var pdf = SyntheticPades.document()
        repeat(8) { index -> pdf = SyntheticPades.sign(pdf, elliptic = true, subject = "CN=Test $index") }
        val result = PadesReview.inspect(pdf)
        assertEquals(PdfIntegrity.COVERED_BY_SIGNATURE, result.integrity)
        assertEquals((0..7).map { "Test $it" }, result.signatures.map { it.certificateClaims?.commonName })
        assertTrue(result.signatures.dropLast(1).all { it.hasLaterBytes })
        assertFalse(result.signatures.last().hasLaterBytes)
        val over = PadesReview.inspect(SyntheticPades.sign(pdf))
        assertEquals(PdfIntegrity.NOT_VERIFIED, over.integrity)
        assertTrue(over.signatures.isEmpty())
    }

    @Test fun displayNamesRemoveDirectionOverridesAndDoNotMineAttributeLikeStringsForIds() {
        val name = "CN=Test\u202e Name 12345678Z,C=ES,OU=IDCES-12345678Z,O=VATES-B12345674"
        val result = PadesReview.inspect(SyntheticPades.sign(subject = name))
        val claims = checkNotNull(result.signatures.single().certificateClaims)
        assertEquals("Test Name 12345678Z", claims.commonName)
        assertNull(claims.organizationNif)
        assertNull(claims.personNif)
    }

    @Test fun signedChangesAndUnverifiedProfilesRemainDistinctInAMixedHistory() {
        val unsupported = SyntheticPades.sign(filter = "other.detached")
        val second = SyntheticPades.sign(unsupported, elliptic = true, subject = "CN=Second")
        val result = PadesReview.inspect(second)
        assertEquals(PdfIntegrity.UNSUPPORTED, result.integrity)
        assertEquals(listOf(RevisionStatus.UNSUPPORTED, RevisionStatus.VERIFIED),
            result.signatures.map { it.status })
        assertNull(result.signatures.first().certificateClaims)
        assertEquals("Second", result.signatures.last().certificateClaims?.commonName)
    }

    private fun ByteArray.asText(): String = toString(Charsets.ISO_8859_1)
}
