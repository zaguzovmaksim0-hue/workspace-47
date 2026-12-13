package dev.junta.firmamobile.voicesummary

import dev.junta.firmamobile.certificate.CertificateValidityPresentation
import dev.junta.firmamobile.errordecoder.ErrorSource
import dev.junta.firmamobile.errordecoder.Issue
import dev.junta.firmamobile.errordecoder.NextStep
import dev.junta.firmamobile.errordecoder.decodePortalError
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.random.Random

class VoiceSafetyTest {
    private val languages = listOf("es-ES", "en-GB", "ca-ES", "eu-ES", "gl-ES").map(Locale::forLanguageTag)
    private val en = VoiceSummary(Locale.ENGLISH)

    @Test
    fun unsafeSiteUncertainDeliveryAndCancellationHaveDifferentActions() {
        val stop = "Do not continue or enter data. Check the official address and the date on your phone."
        for (issue in Issue.entries.filter { it.nextStep == NextStep.STOP_AT_SITE }) {
            assertEquals(stop, en.error(issue))
        }
        assertEquals(
            "Delivery unconfirmed. Check for a portal receipt before repeating.",
            en.error(decodePortalError(ErrorSource.AF_LEGACY, "ERR-18")),
        )
        assertEquals(
            "Operation cancelled. If that was intentional, no further action is needed.",
            en.error(decodePortalError(ErrorSource.AF_LEGACY, "ERR-11")),
        )
        assertTrue(en.error(Issue.DAILY_LOCK).contains("Do not try again today."))
        assertTrue(en.error(Issue.INVALID_PIN).contains("Do not reuse"))
        assertTrue(en.error(Issue.INTEGRITY_FAILED).contains("Keep the original"))
        assertTrue(en.error(Issue.PARTIAL_LOGOUT).contains("still be open"))
        assertTrue(en.error(Issue.UNKNOWN).contains("Stop and check"))
    }

    @Test
    fun allRecoveryActionsRemainDistinctWithoutSpeakingDiagnosticData() {
        val actions = Issue.entries.groupBy { it.nextStep }
        assertEquals(NextStep.entries.toSet(), actions.keys)
        for (locale in languages) {
            val voice = VoiceSummary(locale)
            val spoken = mutableMapOf<String, NextStep>()
            for (issue in Issue.entries) {
                val text = voice.error(issue)
                checkSpeech(text)
                assertFalse(text.any(Char::isDigit))
                assertFalse(text.contains(issue.name))
                val previous = spoken.put(text, issue.nextStep)
                assertTrue("$locale: $issue", previous == null || previous == issue.nextStep)
            }
        }
    }

    @Test
    fun arbitraryProtocolSuffixesNeverBecomeSpeechEvenWhenTheCodeIsRecognised() {
        val random = Random(38950)
        repeat(350) {
            val hex = buildString { repeat(64) { append("0123456789abcdef".random(random)) } }
            val marker = "not-a-person-$hex@example.invalid"
            val source = "SAF_11: $marker"
            val decoded = decodePortalError(ErrorSource.AF_DESKTOP, source)
            assertEquals(Issue.DELIVERY_UNCERTAIN, decoded)
            val unrecognised = decodePortalError(ErrorSource.AF_DESKTOP, "$source\u202e")
            assertEquals(Issue.UNKNOWN, unrecognised)
            val voice = VoiceSummary(languages.random(random))
            assertEquals(voice.error(Issue.DELIVERY_UNCERTAIN), voice.error(decoded))
            assertEquals(voice.error(Issue.UNKNOWN), voice.error(unrecognised))
            assertFalse(voice.error(decoded).contains(hex))
            assertEquals(
                voice.batch(listOf(BatchItem.UNKNOWN)),
                voice.batch(listOf(BatchItem.fromCode("OK$marker"))),
            )
        }
    }

    @Test
    fun theAppLocaleOverridesTheSystemAndAnUnsupportedLanguageFallsBackToSpanish() {
        val dates = CertificateValidityPresentation.evaluate(
            Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, ZoneOffset.UTC,
        )
        val expected = listOf(
            "Certificado bloqueado. Caduca hoy.",
            "Certificate locked. Expires today.",
            "Certificat bloquejat. Caduca avui.",
            "Ziurtagiria blokeatuta. Gaur iraungiko da.",
            "Certificado bloqueado. Caduca hoxe.",
        )
        val spoken = languages.map { VoiceSummary(it).certificate(CertificateAccess.LOCKED, dates) }
        assertEquals(expected, spoken)
        val fallback = VoiceSummary(Locale.forLanguageTag("ja-JP-x-private"))
        assertEquals(expected.first(), fallback.certificate(CertificateAccess.LOCKED, dates))
        for (issue in Issue.entries) {
            assertEquals(VoiceSummary(Locale.ROOT).error(issue), fallback.error(issue))
        }
    }

    @Test
    fun exhaustiveScreensFitAnOverviewWithoutCuttingTheLastWarning() {
        val journal = InMemoryOperationJournal()
        val end = Instant.EPOCH.plusSeconds(30L * 86400)
        val dates = CertificateValidityPresentation.evaluate(Instant.EPOCH, end, Instant.EPOCH, ZoneOffset.UTC)
        val batch = List(128) { BatchItem.entries[it % BatchItem.entries.size] }
        repeat(InMemoryOperationJournal.MAX_CAPACITY) {
            journal.append(OperationKind.SIGN, LocalOutcome.entries[it % LocalOutcome.entries.size], end)
        }
        for (locale in languages) {
            val voice = VoiceSummary(locale)
            CertificateAccess.entries.forEach { checkSpeech(voice.certificate(it, dates)) }
            checkSpeech(voice.batchReview(128))
            val result = voice.batch(batch)
            checkSpeech(result)
            assertTrue(result, result.endsWith(VoiceText.CHECK_RECEIPT.render(locale)))
            for (kind in OperationKind.entries) {
                for (outcome in LocalOutcome.entries) {
                    journal.append(kind, outcome, Instant.MIN)
                    val state = journal.snapshot()
                    checkSpeech(voice.history(state))
                    LocalOutcome.entries.forEach { checkSpeech(voice.history(state, it)) }
                }
            }
        }
    }

    @Test
    fun everyLocaleTakesExactlyTheSameBoundedArguments() {
        for (line in VoiceText.entries) {
            for (locale in languages) {
                val text = when (line) {
                    VoiceText.HISTORY, VoiceText.BATCH -> line.render(locale, 17, 46)
                    VoiceText.DAYS, VoiceText.REVIEW, VoiceText.FAILED, VoiceText.CANCELLATIONS,
                    VoiceText.UNSAVED, VoiceText.SKIPPED, VoiceText.UNKNOWN -> line.render(locale, 17)
                    else -> line.render(locale)
                }
                checkSpeech(text)
            }
        }
        for (count in listOf(Int.MIN_VALUE, -1, 129, Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { VoiceText.REVIEW.render(Locale.ROOT, count) }
        }
        assertThrows(IllegalArgumentException::class.java) { VoiceText.HISTORY.render(Locale.ROOT, 1) }
    }

    private fun checkSpeech(text: String) {
        assertTrue(text, text.length in 4..192)
        assertTrue(text, text.endsWith('.'))
        assertFalse(text, text.contains("  "))
        assertFalse(text, text.any { it.isISOControl() || it.category == CharCategory.FORMAT })
        assertFalse(text, text.any { it in "@_#%/=[]{}" })
        assertFalse(text, Regex("[0-9]{4}").containsMatchIn(text))
    }
}
