package dev.junta.firmamobile.modofacil

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsentEvidenceTest {
    private val origin = "sede.gob.es"
    private val document = ConsentEvidence(Payload.DOCUMENT)

    private fun review(operation: String?, format: String?, facts: ConsentEvidence = document) =
        ConsentRequest(origin, origin, operation, format, facts).card(Locale.ENGLISH)

    @Test
    fun recognizedFamiliesDoNotTurnIntoClaimsAboutFileContents() {
        val formats = mapOf(
            "CAdES" to "Data", "CAdES · detached" to "Data", "CAdES · attached" to "Data",
            "CAdES · co-sign · attached" to "Data", "CAdEStri" to "Data",
            "XAdES · EXTERNALLY_DETACHED" to "XML signature", "XAdES" to "XML signature",
            "XAdES · ENVELOPING" to "XML signature", "xades triphase" to "XML signature",
            "PDF · PAdES · adbe.pkcs7.detached" to "PDF", "PAdES" to "PDF", "PAdEStri" to "PDF",
            "Facturae · XAdES-EPES 3.1" to "E-invoice", "FacturaEtri" to "E-invoice",
        )
        formats.forEach { (format, description) ->
            val result = review("sign", format, ConsentEvidence())
            assertEquals(format, "Action: Sign · $description", result.rows[1])
            assertTrue(format, ConsentRisk.CONTENT_NOT_SHOWN in result.risks())
        }
    }

    @Test
    fun selectingOrUsingACertificateIsNotDocumentSigning() {
        val select = review("selectcert", null, ConsentEvidence())
        val login = review("client_tls_auth", null, ConsentEvidence())
        assertEquals("Action: Share your public certificate without signing", select.rows[1])
        assertEquals("Action: Sign in with your certificate", login.rows[1])
        listOf(select, login).forEach {
            assertEquals(listOf(ConsentRisk.CERTIFICATE_DISCLOSURE), it.risks())
            assertFalse(it.rows.joinToString().contains("document"))
        }
        val challenge = review("sign", "CAdES", ConsentEvidence(Payload.CHALLENGE))
        assertEquals("Action: Sign a code, not a document", challenge.rows[1])
        assertEquals(listOf(ConsentRisk.CHALLENGE), challenge.risks())
    }

    @Test
    fun addingASignatureAndSigningAnExistingSignatureAreDifferent() {
        assertEquals("Action: Add your signature · PDF", review("cosign", "PAdES").rows[1])
        val counter = review("countersign", "CAdES")
        assertEquals("Action: Sign an existing signature · Data", counter.rows[1])
        assertTrue(ConsentRisk.COUNTERSIGNATURE in counter.risks())
    }

    @Test
    fun aSuppliedFingerprintNeverBecomesAPreviewOrGetsPrinted() {
        val explicit = review("sign", "CAdES", ConsentEvidence(Payload.DIGEST))
        for (hash in listOf("SHA-256", "SHA-384", "SHA-512")) {
            val inferred = review("sign", "CAdES · precomputed $hash · detached", ConsentEvidence())
            assertEquals(explicit.rows, inferred.rows)
            assertEquals(listOf(ConsentRisk.DIGEST_ONLY), inferred.risks())
        }
        assertEquals("Action: Sign a document fingerprint without seeing the original", explicit.rows[1])
        val old = review("sign", "CAdES · precomputed SHA-1 · detached", ConsentEvidence())
        assertEquals(listOf(ConsentRisk.DIGEST_ONLY, ConsentRisk.LEGACY_ALGORITHM), old.risks())
    }

    @Test
    fun statusRelayIsNotTheRecipientOfALocallySavedSignature() {
        val saved = review("sign", "PAdES", document.copy(saveOnDevice = true))
        assertEquals("Requested by: sede.gob.es · Status to: sede.gob.es", saved.rows[0])
        assertEquals("Action: Sign and save on this device · PDF", saved.rows[1])
        assertEquals(saved.rows, review("signandsave", "PAdES").rows)
        assertFalse(saved.rows.any { it.contains("Recipient") })
        assertEquals("Check: Only the status goes back. Check where you save the file.", saved.rows[2])
    }

    @Test
    fun batchSizeIsBoundedAndPartialDigestEvidenceRemainsVisible() {
        for (count in listOf(1, 8, 32, 128)) {
            val batch = review("batch", "Batch", document.copy(batchItems = count, providedDigestItems = 1))
            assertEquals("Action: Batch signing · Documents: $count", batch.rows[1])
            assertEquals(listOf(ConsentRisk.BATCH_DIGEST, ConsentRisk.BATCH), batch.risks())
            assertTrue(batch.rows[2].endsWith("(+1)"))
        }
        for (count in listOf(null, Int.MIN_VALUE, 0, 129, Int.MAX_VALUE)) {
            val result = review("batch", "Batch", document.copy(batchItems = count))
            assertEquals(ConsentRisk.INVALID_BATCH, result.risks().first())
            assertEquals("Action: Batch signing · Documents: Unknown", result.rows[1])
        }
        listOf(-1, 4, Int.MAX_VALUE).forEach { invalid ->
            val invalidCounts = document.copy(batchItems = 3, providedDigestItems = invalid)
            assertEquals(ConsentRisk.INVALID_BATCH, review("batch", null, invalidCounts).risks().first())
        }
    }

    @Test
    fun inconsistentEvidenceCannotBeDowngradedToALoginOrKnownDocument() {
        val conflicts = listOf(
            review("selectcert", "PAdES", ConsentEvidence()),
            review("clientauth", null, document),
            review("sign", "CAdES", document.copy(batchItems = 2)),
            review("sign", "Batch", document.copy(providedDigestItems = 1)),
            review("sign", "CAdES · precomputed SHA-256 · detached"),
            review("cosign", "PAdES", document.copy(saveOnDevice = true)),
            review("signandsave", "CAdES", ConsentEvidence(Payload.DIGEST)),
        )
        conflicts.forEach {
            assertEquals("Action: Unclear request", it.rows[1])
            assertEquals(ConsentRisk.INCONSISTENT, it.risks().first())
        }
    }

    @Test
    fun unknownInputsDoNotFallThroughToAnOrdinarySignature() {
        val unknown = ConsentRequest(null, null, null).card(Locale.ENGLISH)
        assertEquals("Requested by: Unknown · Recipient: Unknown", unknown.rows[0])
        assertEquals("Action: Unknown operation", unknown.rows[1])
        assertEquals(
            listOf(ConsentRisk.UNKNOWN_OPERATION, ConsentRisk.UNKNOWN_CALLER, ConsentRisk.UNKNOWN_RECIPIENT),
            unknown.risks(),
        )
        val unknownFormats = listOf(
            null, "", "PAdES spoof", "PDF", "XAdES · ACTION", "CAdES\n", "PAdES" + " ".repeat(80),
        )
        for (invalid in unknownFormats) {
            val card = review("sign", invalid)
            assertEquals("Action: Sign · Unknown format", card.rows[1])
            assertEquals(listOf(ConsentRisk.UNKNOWN_FORMAT), card.risks())
        }
    }
}

internal fun ConsentCard.risks() = warnings.map { it.risk }
