package dev.junta.firmamobile.browser

import dev.junta.firmamobile.R
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadChooserFeedbackTest {
    @Test
    fun semicolonsCommasAndProviderEntriesKeepFirstSeenMimeOrder() {
        val accept = arrayOf(null, " .JPEG; .PDF ,,", " .jpg ; .pNg ; application/xml ", ".xml")
        assertEquals(
            listOf("image/jpeg", "application/pdf", "image/png", "application/xml"),
            UploadAcceptTypes.resolve(accept),
        )
    }

    @Test
    fun signatureAndUnknownExtensionsNeverHideProviderDocuments() {
        for (uncertain in listOf(".XSiG", ".CsIG", ".not-known", "*/*")) {
            assertTrue(UploadAcceptTypes.resolve(arrayOf(".jpg; ${uncertain}; .pdf")).isEmpty())
        }
        assertEquals(
            listOf("application/pkcs7-signature", "application/pdf"),
            UploadAcceptTypes.resolve(arrayOf("application/pkcs7-signature; .pdf")),
        )
    }

    @Test
    fun seededSeparatorsCaseAndDuplicatesDoNotChangeThePickerHint() {
        val rng = Random(130208)
        val hints = listOf(
            ".jpeg" to "image/jpeg", ".jpg" to "image/jpeg", ".PDF" to "application/pdf",
            ".png" to "image/png", ".xml" to "application/xml", "image/*" to "image/*",
            ".xsig" to null, ".csig" to null, ".unknown" to null,
        )
        repeat(600) { case ->
            val tokens = List(rng.nextInt(1, 12)) { hints.random(rng) }
            val expected = if (tokens.any { it.second == null }) emptyList() else tokens.mapNotNull { it.second }.distinct()
            val accept = tokens.chunked(rng.nextInt(1, 5)).map { group ->
                group.map { (token, _) -> if (rng.nextBoolean()) token.uppercase() else token.lowercase() }
                    .joinToString(listOf(" , ", " ; ", ";", ",").random(rng))
            }.toTypedArray()
            assertEquals("case $case", expected, UploadAcceptTypes.resolve(accept))
        }
    }

    @Test
    fun cancellationIsSilentAndFailuresHaveCauseSpecificAdvice() {
        assertNull(UploadChooserFeedback.from(UploadChooserOutcome.Cancelled))
        val expected = mapOf(
            UploadChooserOutcome.UnreadableProviderFile to R.string.wave13_upload_unreadable,
            UploadChooserOutcome.UnsupportedMode to R.string.wave13_upload_unsupported,
            UploadChooserOutcome.PickerUnavailable to R.string.wave13_upload_picker_unavailable,
            UploadChooserOutcome.Busy to R.string.wave13_upload_busy,
        )
        for ((outcome, message) in expected) {
            val feedback = requireNotNull(UploadChooserFeedback.from(outcome))
            assertEquals(message, feedback.messageRes)
            assertNull(feedback.maxFiles)
        }
        assertEquals(32, UploadChooserFeedback.from(UploadChooserOutcome.TooManyFiles())?.maxFiles)
    }

    @Test
    fun seededLimitsAndCancellationDoNotLeakStateBetweenPickerRequests() {
        val rng = Random(130232)
        repeat(256) {
            val max = rng.nextInt(1, 257)
            val notice = requireNotNull(UploadChooserFeedback.from(UploadChooserOutcome.TooManyFiles(max)))
            assertEquals(R.string.wave13_upload_too_many, notice.messageRes)
            assertEquals(max, notice.maxFiles)
            assertNull(UploadChooserFeedback.from(UploadChooserOutcome.Cancelled))
        }
    }
}
