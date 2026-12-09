package dev.junta.firmamobile

import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.afirma.servlet.NativePadesEngine
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalJson
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.ui.history.JournalExportDestination
import dev.junta.firmamobile.ui.history.JournalExportStatus
import dev.junta.firmamobile.ui.history.VerificationJournalController
import dev.junta.firmamobile.ui.history.verificationJournalDialog
import dev.junta.firmamobile.ui.history.verificationJournalEntry
import dev.junta.firmamobile.ui.offlineverification.OfflineDocumentSource
import dev.junta.firmamobile.ui.offlineverification.OfflineInputKind
import dev.junta.firmamobile.ui.offlineverification.OfflineOpenedDocument
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationController
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationDialog
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationEntry
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationOutcome
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real crypto, UI, session journal and export; only the two system picker boundaries are substituted. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave20PdfJournalE2eTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun signedPdfBecomesOneCompletedVerificationAndExportsExactSnapshot() {
        signedPdfJourney(fontScale = 1f)
    }

    @Test
    fun signedPdfJourneyRemainsReachableAtDoubleFontScale() {
        signedPdfJourney(fontScale = 2f)
    }

    @Test
    fun unsignedPdfFailsAndCancelledPickerNeverRecordsAVerification() {
        MemoryPdf(nativeInstrumentedPdf()).use { unsigned ->
            withSession(listOf(null, unsigned, null), 1f) { fixture ->
                openVerification()
                offline("verify").assertIsNotEnabled()
                pickPdf()
                offline("verify").assertIsNotEnabled()
                offline("result").assertDoesNotExist()
                assertTrue(fixture.journal.snapshot().entries.isEmpty())

                pickPdf()
                offline("result").assertDoesNotExist()
                assertTrue(fixture.journal.snapshot().entries.isEmpty())
                clickDisplayed("offline-verification-verify")
                awaitResult(fixture.resources, R.string.signature_verification_invalid)
                rule.runOnIdle {
                    val state = fixture.verifier.state.value
                    assertEquals(OfflineVerificationOutcome.INVALID, state.outcome)
                    assertEquals(0, state.verifiedSigners)
                    assertFalse(state.document?.signatures.orEmpty().any { it.verified })
                }
                val failed = fixture.journal.snapshot().entries.single()
                assertEquals(OperationKind.VERIFY, failed.kind)
                assertEquals(LocalOutcome.FAILED, failed.outcome)

                // Cancelling a replacement selection must preserve the existing verdict and journal.
                pickPdf()
                offline("result").assertTextEquals(
                    fixture.resources.getString(R.string.signature_verification_invalid),
                )
                assertEquals(listOf(failed), fixture.journal.snapshot().entries)
                closeVerification()
                openJournal()
                assertJournalRow(fixture, LocalOutcome.FAILED)
                clickDisplayed("verification-journal-close")
                assertEquals(listOf(failed), fixture.journal.snapshot().entries)
            }
        }
    }

    private fun signedPdfJourney(fontScale: Float) {
        MemoryPdf(signedPdf()).use { pdf ->
            withSession(listOf(pdf), fontScale) { fixture ->
                openVerification()
                offline("verify").assertIsNotEnabled()
                pickPdf()
                offline("result").assertDoesNotExist()
                assertTrue(fixture.journal.snapshot().entries.isEmpty())
                clickDisplayed("offline-verification-verify")
                awaitResult(fixture.resources, R.string.offline_verification_verified)
                offline("document-result").assertExists()
                rule.onNodeWithText(
                    fixture.resources.getString(R.string.offline_verification_pdf_signer_count, 1, 1),
                ).performScrollTo().assertIsDisplayed()
                rule.runOnIdle {
                    val state = fixture.verifier.state.value
                    assertEquals(OfflineVerificationOutcome.VERIFIED, state.outcome)
                    assertEquals(1, state.verifiedSigners)
                    val document = checkNotNull(state.document)
                    assertTrue(document.signatures.single().verified)
                    assertFalse(document.unsignedChanges)
                }
                closeVerification()
                openJournal()
                assertJournalRow(fixture, LocalOutcome.COMPLETED)
                exportSnapshot(fixture)
                clickDisplayed("verification-journal-close")
                journal("dialog").assertDoesNotExist()
                assertEquals(1, fixture.journal.snapshot().entries.size)
            }
        }
    }

    private fun exportSnapshot(fixture: Session) {
        val snapshot = fixture.journal.snapshot()
        val entry = snapshot.entries.single()
        // The real dialog wires Export to SAF; check its reachability, then inject the
        // picker result synchronously at the controller boundary (no external Activity).
        journal("export").performScrollTo().assertIsDisplayed().assertIsEnabled()
        ByteArrayOutputStream().use { destination ->
            rule.runOnIdle {
                assertEquals(snapshot.entries, fixture.exporter.state.value.snapshot.entries)
                val ticket = checkNotNull(fixture.exporter.beginExport())
                fixture.exporter.exportTo(ticket, JournalExportDestination { destination })
            }
            awaitTag("verification-journal-export-status")
            rule.waitUntil(timeoutMillis = TIMEOUT_MS) {
                fixture.exporter.state.value.exportStatus == JournalExportStatus.EXPORTED
            }
            journal("export-status").performScrollTo().assertIsDisplayed().assertTextEquals(
                fixture.resources.getString(R.string.verification_journal_exported),
            )
            val actual = destination.toByteArray()
            assertArrayEquals(OperationJournalJson.toUtf8(snapshot), actual)
            // Independent wire-format oracle, including exact outcome, sequence and timestamp.
            val expected = "{\"schemaVersion\":1,\"entries\":[{\"sequence\":${entry.sequence}," +
                "\"occurredAt\":\"${entry.occurredAt}\",\"kind\":\"VERIFY\",\"outcome\":\"COMPLETED\"}]}\n"
            assertArrayEquals(expected.toByteArray(Charsets.UTF_8), actual)
            assertEquals(snapshot.entries, fixture.journal.snapshot().entries)
        }
    }

    private fun assertJournalRow(fixture: Session, outcome: LocalOutcome) {
        val entries = fixture.journal.snapshot().entries
        val entry = entries.single()
        assertEquals(1L, entry.sequence)
        assertEquals(OperationKind.VERIFY, entry.kind)
        assertEquals(outcome, entry.outcome)
        journal("row-${entry.sequence}").performScrollTo().assertIsDisplayed()
        val label = if (outcome == LocalOutcome.COMPLETED) R.string.verification_journal_completed
            else R.string.verification_journal_failed
        rule.onNode(
            hasText(fixture.resources.getString(label)) and
                hasAnyAncestor(hasTestTag("verification-journal-row-${entry.sequence}")),
        ).performScrollTo().assertIsDisplayed()
        journal("row-2").assertDoesNotExist()
    }

    private fun awaitResult(resources: Resources, verdict: Int) {
        awaitTag("offline-verification-result")
        offline("result").performScrollTo().assertIsDisplayed().assertTextEquals(resources.getString(verdict))
    }

    private fun awaitTag(tag: String) {
        rule.waitUntil(timeoutMillis = TIMEOUT_MS) {
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openVerification() {
        rule.onNodeWithTag("open-offline-verification").performScrollTo().assertIsDisplayed().performClick()
        offline("dialog").assertExists()
    }

    private fun pickPdf() {
        offline("pick-cms").performScrollTo().assertIsDisplayed().performClick()
    }

    private fun closeVerification() {
        clickDisplayed("offline-verification-close")
        offline("dialog").assertDoesNotExist()
    }

    private fun openJournal() {
        rule.onNodeWithTag("open-verification-journal").performScrollTo().assertIsDisplayed().performClick()
        journal("dialog").assertExists()
    }

    private fun clickDisplayed(tag: String) {
        rule.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().performClick()
    }

    private fun offline(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")
    private fun journal(suffix: String) = rule.onNodeWithTag("verification-journal-$suffix")

    private fun withSession(picks: List<MemoryPdf?>, fontScale: Float, block: (Session) -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var fixture: Session
            scenario.onActivity { activity ->
                fixture = Session(activity, picks, fontScale)
            }
            block(fixture)
        }
    }

    private class Session(activity: ComponentActivity, picks: List<MemoryPdf?>, fontScale: Float) {
        val resources: Resources = activity.resources
        val journal = InMemoryOperationJournal()
        lateinit var verifier: OfflineVerificationController
            private set
        lateinit var exporter: VerificationJournalController
            private set

        init {
            val scope = activity.lifecycleScope
            val responses = picks.iterator()
            val verificationVisible = mutableStateOf(false)
            val journalVisible = mutableStateOf(false)
            activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    MaterialTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            OfflineVerificationEntry {
                                verifier = OfflineVerificationController(scope, onTerminal = {
                                    journal.append(OperationKind.VERIFY, it, Instant.now())
                                })
                                verificationVisible.value = true
                            }
                            verificationJournalEntry {
                                exporter = VerificationJournalController(journal, scope)
                                journalVisible.value = true
                            }
                        }
                        if (verificationVisible.value) {
                            OfflineVerificationDialog(
                                controller = verifier,
                                onPickCms = {
                                    val token = checkNotNull(verifier.beginSelection(OfflineInputKind.CMS))
                                    verifier.completeSelection(token, responses.next())
                                },
                                onPickOriginal = { error("PAdES does not need detached content") },
                                onDismiss = { verificationVisible.value = false },
                            )
                        }
                        if (journalVisible.value) {
                            verificationJournalDialog(exporter) { journalVisible.value = false }
                        }
                    }
                }
            }
        }
    }

    private class MemoryPdf(private val bytes: ByteArray) : OfflineDocumentSource, Closeable {
        override fun declaredSize() = bytes.size.toLong()
        override fun open() = OfflineOpenedDocument(declaredSize(), bytes.inputStream())
        override fun close() = bytes.fill(0)
    }

    private fun signedPdf(): ByteArray {
        // Fresh software-only key, no alias, KeyStore, serialization or temporary file.
        // Its provider-owned memory becomes unreachable when this helper returns.
        val now = Instant.parse("2030-01-02T03:04:05Z")
        val before = now.minusSeconds(600)
        val after = now.plusSeconds(3600)
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Wave20 synthetic PDF fixture")
        val provider = BouncyCastleProvider()
        val holder = JcaX509v3CertificateBuilder(
            name, BigInteger.ONE, Date.from(before), Date.from(after), name, pair.public,
        ).build(JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(pair.private))
        val certificate = JcaX509CertificateConverter().getCertificate(holder)
        val identity = UnlockedIdentity(
            pair.private, certificate, listOf(certificate),
            CertificateSummary("Synthetic only", "Synthetic only", before, after),
        )
        val original = nativeInstrumentedPdf()
        try {
            val engine = NativePadesEngine(clock = Clock.fixed(now, ZoneOffset.UTC))
            val result = engine.sign(original, identity, SigningAlgorithm.SHA256_WITH_RSA)
            assertTrue(result.toString(), result is LocalSignatureResult.Success)
            return (result as LocalSignatureResult.Success).signature.use { signature ->
                signature.withBytes { it.copyOf() }
            }
        } finally {
            original.fill(0)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}
