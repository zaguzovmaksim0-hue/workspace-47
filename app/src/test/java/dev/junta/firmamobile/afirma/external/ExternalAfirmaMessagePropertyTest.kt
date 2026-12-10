package dev.junta.firmamobile.afirma.external

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaReceiveResult
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalAfirmaMessagePropertyTest {
    @Test
    fun mapsEveryReceiveResultToItsExpectedLocalResource() {
        val expected = mapOf(
            ExternalAfirmaReceiveResult.OFFERED to null,
            ExternalAfirmaReceiveResult.BUSY to R.string.external_afirma_busy,
            ExternalAfirmaReceiveResult.UNAVAILABLE to R.string.wave15_afirma_unavailable,
            ExternalAfirmaReceiveResult.INVALID_REQUEST to R.string.external_afirma_invalid_request,
            ExternalAfirmaReceiveResult.INDIRECT_RETRIEVAL_UNSUPPORTED to R.string.wave15_afirma_download,
            ExternalAfirmaReceiveResult.DESKTOP_WEBSOCKET_UNSUPPORTED to
                R.string.external_afirma_websocket_unsupported,
            ExternalAfirmaReceiveResult.SIGN_AND_SAVE_UNSUPPORTED to
                R.string.external_afirma_signandsave_unsupported,
            ExternalAfirmaReceiveResult.CERTIFICATE_FILTER_UNSUPPORTED to R.string.wave15_afirma_certificate,
            ExternalAfirmaReceiveResult.REQUEST_CONSTRAINT_UNSUPPORTED to R.string.wave15_afirma_requirements,
            ExternalAfirmaReceiveResult.CONFIRMATION_REQUIRED to R.string.wave15_afirma_confirm,
            ExternalAfirmaReceiveResult.UNSUPPORTED_REQUEST to R.string.external_afirma_rejected,
            ExternalAfirmaReceiveResult.REVIEW_FAILED to R.string.wave15_afirma_review_failed,
        )
        assertEquals(ExternalAfirmaReceiveResult.entries.toSet(), expected.keys)
        for ((result, resource) in expected) {
            assertEquals(result.name, resource, externalAfirmaMessage(result))
        }
    }

    @Test
    fun nonOfferedResultsMapInjectivelyToDistinctNonNullResources() {
        val nonOffered = ExternalAfirmaReceiveResult.entries.filter { it != ExternalAfirmaReceiveResult.OFFERED }
        val resources = nonOffered.map { result ->
            val message = externalAfirmaMessage(result)
            assertNotNull(result.name, message)
            requireNotNull(message)
        }
        assertEquals(nonOffered.size, resources.toSet().size)
        assertNull(externalAfirmaMessage(ExternalAfirmaReceiveResult.OFFERED))
    }

    @Test
    fun seededDrawsArePureDeterministicAndNullOnlyForOffered() {
        val random = Random(13029)
        val entries = ExternalAfirmaReceiveResult.entries
        repeat(200) {
            val result = entries[random.nextInt(entries.size)]
            val first = externalAfirmaMessage(result)
            val second = externalAfirmaMessage(result)
            assertEquals(first, second)
            if (result == ExternalAfirmaReceiveResult.OFFERED) {
                assertNull(first)
            } else {
                assertNotNull(first)
            }
        }
    }

    @Test
    fun seededUnsupportedReasonsAlwaysResolveToLocalResourceIds() {
        val random = Random(13029)
        val knownReasons = listOf(
            "indirect_retrieval_not_allowed",
            "desktop_websocket_not_implemented",
            "signandsave_not_implemented",
            "certificate_filter_not_implemented",
            "minimum_client_or_key_constraint",
            "external_consent_suppression_not_allowed",
        )
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789_:/?="
        repeat(150) { index ->
            val reason = if (index % 3 == 0) {
                knownReasons[random.nextInt(knownReasons.size)]
            } else {
                CharArray(random.nextInt(0, 32)) { alphabet[random.nextInt(alphabet.length)] }.concatToString()
            }
            val result = ExternalAfirmaReceiveResult.unsupported(reason)
            val message = externalAfirmaMessage(result)
            assertNotNull(reason, message)
            if (reason !in knownReasons) {
                assertEquals(R.string.external_afirma_rejected, message)
            } else {
                assertTrue(message != R.string.external_afirma_rejected)
            }
        }
    }
}
