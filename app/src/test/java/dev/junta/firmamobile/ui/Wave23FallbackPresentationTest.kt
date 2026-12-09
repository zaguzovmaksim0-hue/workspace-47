package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaFallbackPrompt
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class Wave23FallbackPresentationTest {
    @Test
    fun validityAndReasonMatrix() {
        val reasons = listOf(
            null, "unknown_reason", "protocol_version", "operation_not_implemented",
            "desktop_websocket_not_implemented", "signandsave_not_implemented",
            "native_operation_unavailable", "missing_storage_url",
        )
        for (reason in reasons) {
            for (invalid in listOf(false, true)) {
                val prompt = AfirmaFallbackPrompt(UUID.randomUUID(), invalid = invalid, reason = reason)
                val expected = when {
                    invalid -> Wave23FallbackPresentation(
                        Wave23FallbackAction.CLOSE, null, R.string.wave23_fallback_retry_invalid,
                    )
                    reason == "native_operation_unavailable" -> Wave23FallbackPresentation(
                        Wave23FallbackAction.CLOSE, Wave23FallbackAction.OPEN_OFFICIAL,
                        R.string.wave23_fallback_retry_native,
                    )
                    else -> Wave23FallbackPresentation(
                        Wave23FallbackAction.OPEN_OFFICIAL, Wave23FallbackAction.CLOSE,
                        R.string.wave23_fallback_try_official,
                    )
                }
                assertEquals("$reason / $invalid", expected, wave23FallbackPresentation(prompt))
            }
        }
    }

    @Test
    fun arbitraryUnknownReasonsAndTokensCannotOverrideValidity() {
        val random = Random(2303)
        repeat(256) {
            val reason = "unknown_${random.nextLong()}"
            val token = UUID(random.nextLong(), random.nextLong())
            val valid = AfirmaFallbackPrompt(token, invalid = false, reason = reason)
            assertEquals(Wave23FallbackAction.OPEN_OFFICIAL, wave23FallbackPresentation(valid).primary)
            assertEquals(Wave23FallbackAction.CLOSE, wave23FallbackPresentation(valid).secondary)
            val invalid = wave23FallbackPresentation(valid.copy(invalid = true))
            assertEquals(Wave23FallbackAction.CLOSE, invalid.primary)
            assertEquals(null, invalid.secondary)
        }
    }
}
