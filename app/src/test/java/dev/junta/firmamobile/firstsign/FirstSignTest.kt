package dev.junta.firmamobile.firstsign

import java.security.Signature
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSignTest {
    private val session = FirstSign()

    @Test
    fun lessonsRejectUnsafeAnswersAndDoNotAcceptARealPin() {
        assertEquals(5, Step.entries.size)
        assertEquals(Step.CERTIFICATE, session.page.step)
        assertNull(session.page.document)
        assertSame(session.page, send(Action.SignSample))
        assertSame(session.page, send(Answer.KEEP_PRIVATE))
        assertEquals(Cue.CHECK_AUTHORITY, send(Answer.ANY_CERTIFICATE).advice)
        assertEquals(Step.CERTIFICATE, session.page.step)
        assertEquals(Step.PIN, send(Answer.CHECK_ROLE).step)
        assertNull(session.page.advice)
        assertEquals(setOf(Answer.SHARE_PIN, Answer.KEEP_PRIVATE), session.page.answers.toSet())
        assertEquals(Cue.NO_SHARING, send(Answer.SHARE_PIN).advice)
        assertEquals(Step.PIN, session.page.step)
        assertEquals(Step.DESTINATION, send(Answer.KEEP_PRIVATE).step)
        assertNull(session.page.advice)
        assertNull(session.page.proof)
    }

    @Test
    fun bothTheOfficeAndTheFullDestinationMustMatchThePreview() {
        send(Answer.CHECK_ROLE)
        val preview = checkNotNull(send(Answer.KEEP_PRIVATE).document)
        assertTrue(preview.contains(Route.MATCH.office))
        assertTrue(preview.contains(Route.MATCH.host))
        assertEquals(Cue.WRONG_OFFICE, send(Route.DIFFERENT_OFFICE).advice)
        assertEquals(Cue.WRONG_HOST, send(Route.LOOKALIKE).advice)
        assertEquals(Step.DESTINATION, session.page.step)
        assertSame(session.page, send(Action.SignSample))
        assertEquals(Step.SAMPLE, send(Route.MATCH).step)
        assertEquals(preview, session.page.document)
        assertNull(session.page.proof)
        assertSame(session.page, send(Action.Mark(Check.SAVE_RECEIPT, true)))
        assertEquals(Step.DESTINATION, send(Action.Back).step)
        assertNull(session.page.proof)
    }

    @Test
    fun independentlyVerifyExactReviewedTextAndRejectAlteredArtifactsAndOtherSessions() {
        val review = reviewSample()
        val text = checkNotNull(review.document)
        assertTrue(text.contains("SIN VALIDEZ"))
        val first = checkNotNull(send(Action.SignSample).proof)
        assertEquals(Step.CHECKLIST, session.page.step)
        assertEquals(text, session.page.document)
        assertTrue(verify(first, text))
        assertFalse(verify(first, text.replace(Route.MATCH.office, Route.DIFFERENT_OFFICE.office)))
        assertFalse(verify(first, text.replace(Route.MATCH.host, Route.LOOKALIKE.host)))
        assertFalse(verify(first, text + " "))
        val exported = first.signatureCopy()
        exported.fill(0)
        assertTrue(verify(first, text))
        assertSame(session.page, session.submit(review, Action.SignSample))
        assertSame(first, send(Action.SignSample).proof)
        send(Action.Restart)
        reviewSample()
        val second = checkNotNull(send(Action.SignSample).proof)
        assertFalse(first.publicKey.encoded.contentEquals(second.publicKey.encoded))
        assertFalse(verify(first, text, second))
    }

    @Test
    fun readinessIsReversibleAndCannotSurviveAReturnToTheDocument() {
        reviewSample()
        val initial = send(Action.SignSample)
        assertFalse(initial.practiceComplete)
        for (item in Check.entries) {
            val marked = send(Action.Mark(item, true))
            assertTrue(marked.isChecked(item))
            assertSame(marked, send(Action.Mark(item, true)))
        }
        assertTrue(session.page.practiceComplete)
        for (item in Check.entries) {
            assertFalse(send(Action.Mark(item, false)).practiceComplete)
            assertTrue(send(Action.Mark(item, true)).practiceComplete)
        }
        val revised = send(Action.Back)
        assertEquals(Step.SAMPLE, revised.step)
        assertNull(revised.proof)
        assertFalse(revised.practiceComplete)
        assertFalse(Check.entries.any(revised::isChecked))
        val repeated = send(Action.SignSample)
        assertNotSame(initial.proof, repeated.proof)
        assertFalse(repeated.practiceComplete)
        assertSame(repeated, session.submit(initial, Action.Mark(Check.SAVE_RECEIPT, true)))
    }

    @Test
    fun twoSimultaneousTapsReturnTheSamePracticeProofAndStaleActionsCannotSign() {
        val old = reviewSample()
        send(Action.Restart)
        val current = reviewSample()
        assertSame(current, session.submit(old, Action.SignSample))
        assertSame(current, session.submit(FirstSign().page, Action.Restart))
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = pool.invokeAll(List(2) { Callable { session.submit(current, Action.SignSample) } })
            val page = results.first().get()
            assertNotNull(page.proof)
            assertSame(page, results.last().get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun eachInstructionAndCorrectionHasFiveTranslationsAndASpanishFallback() {
        for (cue in Cue.entries) {
            val spanish = cue.text(Locale.forLanguageTag("es-ES"))
            assertEquals(spanish, cue.text(Locale.ROOT))
            assertEquals(spanish, cue.text(Locale.JAPAN))
            for (language in listOf("es", "en", "ca", "eu", "gl")) {
                val text = cue.text(Locale.forLanguageTag(language))
                assertTrue(text.isNotBlank())
                assertEquals(text.trim(), text)
            }
        }
        assertArrayEquals(
            arrayOf("Certificado", "Certificate", "Certificat", "Ziurtagiria", "Certificado"),
            listOf("es", "en", "ca", "eu", "gl").map { Cue.CERTIFICATE.text(Locale.forLanguageTag(it)) }.toTypedArray(),
        )
    }

    private fun send(action: Action) = session.submit(session.page, action)

    private fun reviewSample(): PracticePage {
        send(Answer.CHECK_ROLE)
        send(Answer.KEEP_PRIVATE)
        return send(Route.MATCH)
    }

    private fun verify(proof: SampleProof, text: String, signer: SampleProof = proof): Boolean =
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(signer.publicKey)
            update(text.toByteArray(Charsets.UTF_8))
            verify(proof.signatureCopy())
        }
}
