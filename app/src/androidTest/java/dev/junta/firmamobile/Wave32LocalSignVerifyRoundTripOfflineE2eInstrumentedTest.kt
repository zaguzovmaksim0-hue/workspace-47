package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateDocumentAccess
import dev.junta.firmamobile.certificate.CertificateDocumentMetadata
import dev.junta.firmamobile.certificate.CertificateReferenceStore
import dev.junta.firmamobile.certificate.CertificateRepository
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSessionState
import dev.junta.firmamobile.certificate.NoOpCertificateUnlockCache
import dev.junta.firmamobile.certificate.Pkcs12Loader
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real local signer, SAF I/O, detached verifier and journal; picker and synthetic identity source are fixtures. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave32LocalSignVerifyRoundTripOfflineE2eInstrumentedTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val opener = hasAction(Intent.ACTION_OPEN_DOCUMENT)
    private val saver = hasAction(Intent.ACTION_CREATE_DOCUMENT)

    @Test
    fun localSignCancelSaveRetryAndVerifyAtBothSystemFontScales() {
        val raw = shell("settings get system font_scale")
        val originalScale = context.resources.configuration.fontScale
        check(raw == "null" || raw.toFloatOrNull()?.let { it.isFinite() && it > 0f } == true)
        wave22WithCleanup({
            shell(if (raw == "null") "settings delete system font_scale" else "settings put system font_scale $raw")
            assertEquals(raw, shell("settings get system font_scale"))
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.fontScale == originalScale
            }
        }) {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    context.resources.configuration.fontScale == scale
                }
                exercise(scale)
            }
        }
    }

    private fun exercise(scale: Float) {
        val original = "Synthetic Wave32 original document A".toByteArray(Charsets.UTF_8)
        val tampered = original.copyOf().apply { this[lastIndex] = 'B'.code.toByte() }
        Documents(context).use { documents ->
            val source = documents.create("original.bin", "application/octet-stream", original)
            val mismatch = documents.create("tampered.bin", "application/octet-stream", tampered)
            val identity = instrumentation.context.assets.open("synthetic-identity.p12.b64")
                .bufferedReader().use { Base64.decode(it.readText(), Base64.DEFAULT) }
            wave22WithCleanup({ identity.fill(0) }) {
                withHome(identity, scale) { strings, journal ->
                    assertOutcomes(journal)
                    signAndCancel(strings, source, documents.name(source))
                    assertArrayEquals(original, documents.read(source))

                    // Allocate a real empty destination only after the cancelled picker has returned.
                    val destination = documents.createSignature(source)
                    assertEquals("${documents.name(source)}.csig", documents.name(destination))
                    assertEquals(0, documents.read(destination).size)
                    retrySave(strings, destination, documents.name(source))
                    val persisted = documents.read(destination)
                    assertTrue("Saved signature must not be empty", persisted.isNotEmpty())
                    assertArrayEquals(original, documents.read(source))
                    assertArrayEquals(tampered, documents.read(mismatch))
                    assertEquals(
                        OfflineCmsStatus.DETACHED_CONTENT_REQUIRED, OfflineCmsVerifier.verify(persisted).status,
                    )
                    val verified = OfflineCmsVerifier.verify(persisted, original)
                    assertEquals(OfflineCmsStatus.VERIFIED, verified.status)
                    assertEquals(1, verified.verifiedSigners)
                    assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(persisted, tampered).status)

                    verifyThroughHome(strings, journal, destination, source, mismatch)
                    inspectJournal(strings, journal)
                    assertArrayEquals(persisted, documents.read(destination))
                    assertArrayEquals(original, documents.read(source))
                    assertArrayEquals(tampered, documents.read(mismatch))
                }
            }
        }
    }

    private fun withHome(
        identity: ByteArray,
        scale: Float,
        journey: (Resources, InMemoryOperationJournal) -> Unit,
    ) {
        val store = MemoryReferenceStore()
        val access = SyntheticDocumentAccess(identity)
        val session = CertificateSession()
        val repository = CertificateRepository(access, store, Pkcs12Loader())
        TestCertificateDependencies.install(repository, session, NoOpCertificateUnlockCache).use {
            Intents.init()
            wave22WithCleanup(Intents::release) {
                Intents.intending(opener).respondWith(
                    result(FIXTURE_URI, Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
                )
                Intents.intending(saver).respondWith(ActivityResult(Activity.RESULT_CANCELED, null))
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var strings: Resources
                    lateinit var journal: InMemoryOperationJournal
                    scenario.onActivity { activity ->
                        strings = activity.resources
                        assertEquals(scale, strings.configuration.fontScale, 0f)
                        val field = MainActivity::class.java.getDeclaredField("verificationJournal")
                        field.isAccessible = true
                        journal = field.get(activity) as InMemoryOperationJournal
                    }
                    importAndUnlock(strings, store, access, session)
                    journey(strings, journal)
                }
            }
        }
    }

    private fun importAndUnlock(
        strings: Resources,
        store: MemoryReferenceStore,
        access: SyntheticDocumentAccess,
        session: CertificateSession,
    ) {
        val select = strings.getString(R.string.select_certificate)
        waitForText(select)
        assertNull(store.snapshot)
        rule.onNodeWithText(select).performScrollTo().assertIsEnabled().performClick()
        val request = awaitIntentCount(Intent.ACTION_OPEN_DOCUMENT, 1)
        assertTrue(request.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("*/*", request.type)
        assertEquals(
            listOf("application/x-pkcs12", "application/pkcs12", "application/octet-stream"),
            request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList(),
        )
        val passwordLabel = strings.getString(R.string.certificate_password)
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithContentDescription(passwordLabel).fetchSemanticsNodes().isNotEmpty()
        }
        val selected = checkNotNull(store.snapshot)
        assertEquals(FIXTURE_URI, selected.uri)
        assertEquals(FIXTURE_NAME, selected.displayName)
        assertEquals(CertificateRepository.MIME_X_PKCS12, selected.mimeType)
        assertEquals(1, access.grants.get())
        assertEquals(1, store.writes.get())
        val unlock = rule.onNodeWithText(strings.getString(R.string.unlock_certificate))
        rule.onNodeWithTag("certificate-password-next").performScrollTo().assertIsNotEnabled()
        unlock.assertDoesNotExist()
        rule.onNodeWithContentDescription(passwordLabel).performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(WAVE22_PASSWORD)) }
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        unlock.performScrollTo().assertIsEnabled().performClick()
        waitForText(strings.getString(R.string.home_status_ready))
        rule.onNodeWithText(strings.getString(R.string.home_status_ready)).assertIsDisplayed()
        rule.runOnIdle { assertTrue(session.state() is CertificateSessionState.Unlocked) }
        assertTrue(access.opens.get() > 0)
        rule.onNodeWithContentDescription(passwordLabel).assertDoesNotExist()
    }

    private fun signAndCancel(strings: Resources, source: Uri, name: String) {
        rule.onNodeWithTag("shell-tab-Documents").performClick()
        awaitTag("open-document-sign")
        rule.onNodeWithTag("open-document-sign").performScrollTo().assertIsEnabled().performClick()
        Intents.intending(opener).respondWith(result(source))
        rule.onNodeWithContentDescription(strings.getString(R.string.local_signing_title))
            .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        awaitLocalOpen(2)
        awaitTag("local-signing-name")
        rule.onNodeWithText(strings.getString(R.string.local_signing_name, name))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.local_signing_scope)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.signing_confirm)).assertIsDisplayed()
        assertEquals(0, requests(Intent.ACTION_CREATE_DOCUMENT).size)
        val confirm = rule.onNodeWithTag("local-signing-confirm")
        awaitConfirmEnabled()
        confirm.assertIsDisplayed().assertIsEnabled().performClick()
        waitForText(strings.getString(R.string.local_signing_ready))
        rule.onNodeWithText(strings.getString(R.string.local_signing_save)).assertIsDisplayed()
        assertEquals(0, requests(Intent.ACTION_CREATE_DOCUMENT).size)

        confirm.assertIsEnabled().performClick()
        awaitSave(name, 1)
        waitForText(strings.getString(R.string.ux_w11_02_save_again))
        rule.onNodeWithText(strings.getString(R.string.wave25_local_retry_ready))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.local_signing_ready)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.wave19_local_signature_filename, "$name.csig"))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.local_signing_saved)).assertDoesNotExist()
        rule.onNodeWithTag("local-signing-name").assertDoesNotExist()
        awaitConfirmEnabled()
        confirm.assertIsDisplayed().assertIsEnabled()
        assertEquals(2, requests(Intent.ACTION_OPEN_DOCUMENT).size)
    }

    private fun retrySave(strings: Resources, destination: Uri, name: String) {
        Intents.intending(saver).respondWith(result(destination, Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        rule.onNodeWithTag("local-signing-confirm").assertIsEnabled().performClick()
        awaitSave(name, 2)
        waitForText(strings.getString(R.string.local_signing_saved))
        rule.onNodeWithText(strings.getString(R.string.local_signing_saved)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("local-signing-confirm").assertDoesNotExist()
        rule.onNodeWithText(strings.getString(R.string.ux_w11_02_save_again)).assertDoesNotExist()
        assertEquals(2, requests(Intent.ACTION_OPEN_DOCUMENT).size)
        rule.onNodeWithTag("local-signing-cancel").assertIsDisplayed().performClick()
        rule.onNodeWithTag("local-signing-dialog").assertDoesNotExist()
        rule.onNodeWithText(strings.getString(R.string.close)).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun verifyThroughHome(
        strings: Resources,
        journal: InMemoryOperationJournal,
        signature: Uri,
        source: Uri,
        mismatch: Uri,
    ) {
        assertOutcomes(journal)
        rule.onNodeWithTag("open-offline-verification")
            .performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        offline("verify").assertIsNotEnabled()
        pick("pick-cms", signature, 3)
        awaitStage(strings, R.string.wave20_offline_ready)
        pick("pick-original", source, 4)
        awaitOriginalSelected(strings)
        assertOutcomes(journal)
        offline("verify").assertIsEnabled().performClick()
        awaitVerdict(strings, R.string.offline_verification_verified)
        rule.onNodeWithText(strings.getString(R.string.offline_verification_signer_count, 1))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.signature_verification_scope)).assertExists()
        assertOutcomes(journal, LocalOutcome.COMPLETED)

        pick("pick-original", mismatch, 5)
        awaitOriginalSelected(strings)
        offline("result").assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.COMPLETED)
        offline("verify").assertIsEnabled().performClick()
        awaitVerdict(strings, R.string.signature_verification_invalid)
        rule.onNodeWithText(strings.getString(R.string.offline_verification_verified)).assertDoesNotExist()
        rule.onNodeWithText(strings.getString(R.string.offline_verification_signer_count, 1)).assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.COMPLETED, LocalOutcome.FAILED)
        offline("close").assertIsDisplayed().performClick()
        offline("dialog").assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.COMPLETED, LocalOutcome.FAILED)
        assertEquals(5, requests(Intent.ACTION_OPEN_DOCUMENT).size)
        assertEquals(2, requests(Intent.ACTION_CREATE_DOCUMENT).size)
    }

    private fun inspectJournal(strings: Resources, journal: InMemoryOperationJournal) {
        rule.onNodeWithTag("open-verification-journal").performScrollTo().assertIsDisplayed().performClick()
        awaitTag("verification-journal-dialog")
        rule.onNodeWithTag("verification-journal-count").performScrollTo()
            .assertTextEquals(strings.getString(R.string.verification_journal_count, 2, 2))
        val labels = listOf(R.string.verification_journal_completed, R.string.verification_journal_failed)
        labels.forEachIndexed { index, label ->
            val tag = "verification-journal-row-${index + 1}"
            rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            rule.onNode(hasText(strings.getString(label)) and hasAnyAncestor(hasTestTag(tag)))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("verification-journal-row-kind-${index + 1}")
                .performScrollTo().assertTextEquals(strings.getString(R.string.wave25_journal_kind_verify))
        }
        rule.onNodeWithTag("verification-journal-row-3").assertDoesNotExist()
        rule.onNodeWithTag("verification-journal-close").assertIsDisplayed().performClick()
        rule.onNodeWithTag("verification-journal-dialog").assertDoesNotExist()
        assertOutcomes(journal, LocalOutcome.COMPLETED, LocalOutcome.FAILED)
    }

    private fun pick(suffix: String, uri: Uri, count: Int) {
        Intents.intending(opener).respondWith(result(uri))
        offline(suffix).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        awaitLocalOpen(count)
    }

    private fun awaitOriginalSelected(strings: Resources) {
        awaitStage(strings, R.string.wave20_offline_ready)
        waitForText(strings.getString(R.string.offline_verification_original_selected))
        rule.onNodeWithText(strings.getString(R.string.offline_verification_original_selected))
            .performScrollTo().assertIsDisplayed()
    }

    private fun awaitStage(strings: Resources, label: Int) {
        val text = strings.getString(label)
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodes(hasTestTag("offline-verification-stage") and hasText(text))
                .fetchSemanticsNodes().isNotEmpty()
        }
        offline("stage").performScrollTo().assertTextEquals(text)
    }

    private fun awaitVerdict(strings: Resources, label: Int) {
        val text = strings.getString(label)
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodes(hasTestTag("offline-verification-result") and hasText(text))
                .fetchSemanticsNodes().isNotEmpty()
        }
        offline("result").performScrollTo().assertIsDisplayed().assertTextEquals(text)
    }

    private fun assertOutcomes(journal: InMemoryOperationJournal, vararg expected: LocalOutcome) {
        rule.waitForIdle()
        val entries = journal.snapshot().entries
        assertEquals(expected.toList(), entries.map { it.outcome })
        assertEquals(expected.indices.map { it + 1L }, entries.map { it.sequence })
        assertTrue(entries.all { it.kind == OperationKind.VERIFY })
    }

    private fun awaitConfirmEnabled() = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithTag("local-signing-confirm").fetchSemanticsNodes().any {
            !it.config.contains(SemanticsProperties.Disabled)
        }
    }

    private fun awaitLocalOpen(count: Int) {
        val request = awaitIntentCount(Intent.ACTION_OPEN_DOCUMENT, count)
        assertTrue(request.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(request.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertEquals(listOf("*/*"), request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())
    }

    private fun awaitSave(name: String, count: Int) {
        val request = awaitIntentCount(Intent.ACTION_CREATE_DOCUMENT, count)
        assertEquals(WAVE22_SIGNATURE_MIME, request.type)
        assertEquals("$name.csig", request.getStringExtra(Intent.EXTRA_TITLE))
    }

    private fun requests(action: String) = Intents.getIntents().filter { it.action == action }

    private fun awaitIntentCount(action: String, count: Int): Intent {
        rule.waitUntil(timeoutMillis = TIMEOUT) { requests(action).size >= count }
        val intents = requests(action)
        assertEquals(count, intents.size)
        return intents.last()
    }

    private fun result(uri: Uri, flags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION) =
        ActivityResult(Activity.RESULT_OK, Intent().setData(uri).addFlags(flags))

    private fun waitForText(text: String) = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitTag(tag: String) = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun offline(suffix: String) = rule.onNodeWithTag("offline-verification-$suffix")

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText().trim() }

    private class MemoryReferenceStore : CertificateReferenceStore {
        @Volatile
        var snapshot: StoredCertificateReference? = null
            private set
        val writes = AtomicInteger()

        override suspend fun read(): StoredCertificateReference? = snapshot

        override suspend fun write(reference: StoredCertificateReference) {
            snapshot = reference
            writes.incrementAndGet()
        }

        override suspend fun clear() {
            snapshot = null
        }
    }

    private class SyntheticDocumentAccess(private val bytes: ByteArray) : CertificateDocumentAccess {
        val grants = AtomicInteger()
        val opens = AtomicInteger()

        override fun queryMetadata(uri: Uri): CertificateDocumentMetadata {
            checkFixture(uri)
            return CertificateDocumentMetadata(
                displayName = FIXTURE_NAME,
                mimeType = CertificateRepository.MIME_X_PKCS12,
                size = bytes.size.toLong(),
            )
        }

        override fun takePersistableReadPermission(uri: Uri) {
            checkFixture(uri)
            grants.incrementAndGet()
        }

        override fun releasePersistableReadPermission(uri: Uri) {
            checkFixture(uri)
        }

        override fun open(uri: Uri): InputStream {
            checkFixture(uri)
            opens.incrementAndGet()
            return ByteArrayInputStream(bytes)
        }

        private fun checkFixture(uri: Uri) {
            check(uri == FIXTURE_URI)
        }
    }

    private class Documents(context: Context) : Closeable {
        private val resolver = context.contentResolver
        private val owned = mutableListOf<Uri>()
        private val prefix = "wave32-${UUID.randomUUID()}"

        fun create(name: String, mime: String, bytes: ByteArray): Uri =
            createNamed("$prefix-$name", mime, bytes)

        fun createSignature(source: Uri): Uri =
            createNamed("${name(source)}.csig", "application/octet-stream", byteArrayOf())

        private fun createNamed(name: String, mime: String, bytes: ByteArray): Uri {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = checkNotNull(resolver.insert(collection, values))
            owned.add(uri)
            checkNotNull(resolver.openOutputStream(uri, "w")).use { it.write(bytes) }
            return uri
        }

        fun read(uri: Uri): ByteArray = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }

        fun name(uri: Uri): String = checkNotNull(
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null),
        ).use {
            check(it.moveToFirst())
            it.getString(0)
        }

        override fun close() {
            val failures = owned.mapNotNull { uri ->
                runCatching {
                    val args = Bundle().apply {
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    }
                    when (resolver.delete(uri, args)) {
                        0 -> checkNotNull(
                            resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), args, null),
                        ) { "Cannot verify cleanup of $uri" }.use { cursor ->
                            check(!cursor.moveToFirst()) { "Temporary document still exists: $uri" }
                        }
                        1 -> Unit
                        else -> error("Unexpected deletion count for $uri")
                    }
                }.exceptionOrNull()
            }
            if (failures.isNotEmpty()) {
                val error = IllegalStateException("Failed to remove owned Wave32 documents")
                failures.forEach { error.addSuppressed(it) }
                throw error
            }
        }
    }

    private companion object {
        const val TIMEOUT = 25_000L
        const val FIXTURE_NAME = "synthetic-identity.p12"
        val FIXTURE_URI = Uri.parse("content://dev.junta.firmamobile.tests/wave32/synthetic-identity.p12")
    }
}
