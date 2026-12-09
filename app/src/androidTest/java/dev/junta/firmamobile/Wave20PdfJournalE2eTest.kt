package dev.junta.firmamobile

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
import dev.junta.firmamobile.ui.history.JOURNAL_EXPORT_FILENAME
import dev.junta.firmamobile.ui.history.verificationJournalHome
import java.io.Closeable
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import java.util.UUID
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
                pickPdf(fixture)
                offline("verify").assertIsNotEnabled()
                offline("result").assertDoesNotExist()
                assertTrue(fixture.journal.snapshot().entries.isEmpty())

                pickPdf(fixture)
                offline("result").assertDoesNotExist()
                assertTrue(fixture.journal.snapshot().entries.isEmpty())
                clickDisplayed("offline-verification-verify")
                awaitResult(fixture.resources, R.string.signature_verification_invalid)
                rule.onNodeWithText(
                    fixture.resources.getString(R.string.offline_verification_pdf_signer_count, 0, 0),
                ).performScrollTo().assertIsDisplayed()
                offline("signer-1").assertDoesNotExist()
                val failed = fixture.journal.snapshot().entries.single()
                assertEquals(OperationKind.VERIFY, failed.kind)
                assertEquals(LocalOutcome.FAILED, failed.outcome)

                // Cancelling a replacement selection must preserve the existing verdict and journal.
                pickPdf(fixture)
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
                pickPdf(fixture)
                offline("result").assertDoesNotExist()
                assertTrue(fixture.journal.snapshot().entries.isEmpty())
                clickDisplayed("offline-verification-verify")
                awaitResult(fixture.resources, R.string.offline_verification_verified)
                offline("document-result").assertExists()
                rule.onNodeWithText(
                    fixture.resources.getString(R.string.offline_verification_pdf_signer_count, 1, 1),
                ).performScrollTo().assertIsDisplayed()
                offline("signer-1").performScrollTo().assertIsDisplayed()
                offline("signer-2").assertDoesNotExist()
                rule.onNodeWithText(
                    fixture.resources.getString(R.string.signature_verification_unsigned_changes),
                ).assertDoesNotExist()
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
        // A real click must create the ticket and launch the production CreateDocument picker.
        // Hold the result until CHOOSING is observable; only the picker Activity is replaced.
        assertEquals(null, fixture.registry.pending)
        val destination = fixture.newDocument("json", "application/json", byteArrayOf())
        journal("export").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = TIMEOUT_MS) { fixture.registry.pending != null }
        journal("export-status").performScrollTo().assertIsDisplayed().assertTextEquals(
            fixture.resources.getString(R.string.verification_journal_choosing),
        )
        journal("export").performScrollTo().assertIsNotEnabled()
        assertArrayEquals(byteArrayOf(), fixture.readDocument(destination))
        rule.runOnIdle {
            val launch = checkNotNull(fixture.registry.pending)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, launch.intent.action)
            assertEquals("application/json", launch.intent.type)
            assertEquals(JOURNAL_EXPORT_FILENAME, launch.intent.getStringExtra(Intent.EXTRA_TITLE))
            fixture.registry.deliver(destination)
        }
        rule.waitUntil(timeoutMillis = TIMEOUT_MS) {
            rule.onAllNodes(
                hasTestTag("verification-journal-export-status") and
                    hasText(fixture.resources.getString(R.string.verification_journal_exported)),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        journal("export-status").performScrollTo().assertIsDisplayed().assertTextEquals(
            fixture.resources.getString(R.string.verification_journal_exported),
        )
        val actual = fixture.readDocument(destination)
        assertArrayEquals(OperationJournalJson.toUtf8(snapshot), actual)
        // Independent wire-format oracle, including exact outcome, sequence and timestamp.
        val expected = "{\"schemaVersion\":1,\"entries\":[{\"sequence\":${entry.sequence}," +
            "\"occurredAt\":\"${entry.occurredAt}\",\"kind\":\"VERIFY\",\"outcome\":\"COMPLETED\"}]}\n"
        assertArrayEquals(expected.toByteArray(Charsets.UTF_8), actual)
        assertEquals(snapshot.entries, fixture.journal.snapshot().entries)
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

    private fun pickPdf(fixture: Session) {
        assertEquals(null, fixture.registry.pending)
        offline("pick-cms").performScrollTo().assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis = TIMEOUT_MS) { fixture.registry.pending != null }
        rule.runOnIdle {
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, checkNotNull(fixture.registry.pending).intent.action)
            fixture.registry.deliver(fixture.responses.next())
        }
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
        Session(ApplicationProvider.getApplicationContext<Context>()).use { fixture ->
            fixture.responses = picks.map { pdf ->
                pdf?.let { fixture.newDocument("pdf", "application/pdf", it.bytes) }
            }.iterator()
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> fixture.render(activity, fontScale) }
                block(fixture)
                rule.runOnIdle { assertEquals(null, fixture.registry.pending) }
                assertFalse(fixture.responses.hasNext())
            }
        }
    }

    private class Session(context: Context) : Closeable {
        lateinit var resources: Resources
            private set
        val journal = InMemoryOperationJournal()
        val registry = CapturingRegistry(context)
        lateinit var responses: Iterator<Uri?>
        private val resolver = context.contentResolver
        private val documents = mutableListOf<Uri>()

        // API 36 permits app-owned pending Downloads entries without storage permission.
        // Synthetic fixtures only: no external picker UI and no shared/published documents.
        fun newDocument(extension: String, mime: String, bytes: ByteArray): Uri {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "wave20-${UUID.randomUUID()}.$extension")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = checkNotNull(resolver.insert(collection, values))
            documents.add(uri)
            checkNotNull(resolver.openOutputStream(uri, "w")).use { it.write(bytes) }
            return uri
        }

        fun readDocument(uri: Uri): ByteArray = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

        fun render(activity: ComponentActivity, fontScale: Float) {
            resources = activity.resources
            activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale),
                    LocalActivityResultRegistryOwner provides registry.owner,
                ) {
                    MaterialTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            verificationJournalHome(journal)
                        }
                    }
                }
            }
        }

        override fun close() {
            val failures = mutableListOf<Throwable>()
            documents.forEach { uri ->
                runCatching {
                    if (resolver.delete(uri, null, null) == 0) {
                        val args = Bundle().apply {
                            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                        }
                        checkNotNull(
                            resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), args, null),
                        ) { "Cannot verify cleanup of $uri" }.use { cursor ->
                            check(!cursor.moveToFirst()) { "Temporary document still exists: $uri" }
                        }
                    }
                }.onFailure { cause ->
                    failures.add(IllegalStateException("Failed to clean up $uri", cause))
                }
            }
            if (failures.isNotEmpty()) {
                // Session.use suppresses this aggregate if the test body already failed.
                val cleanup = IllegalStateException("Failed to clean up ${failures.size} temporary documents")
                failures.forEach { cleanup.addSuppressed(it) }
                throw cleanup
            }
        }
    }

    private data class Launch(val code: Int, val intent: Intent)

    private class CapturingRegistry(private val context: Context) : ActivityResultRegistry() {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = this@CapturingRegistry
        }
        @Volatile var pending: Launch? = null
            private set

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            check(pending == null)
            pending = Launch(requestCode, contract.createIntent(context, input))
        }

        fun deliver(uri: Uri?) {
            val launch = checkNotNull(pending)
            pending = null
            check(dispatchResult(
                launch.code,
                if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                uri?.let { Intent().setData(it) },
            ))
        }
    }

    private class MemoryPdf(val bytes: ByteArray) : Closeable {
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
