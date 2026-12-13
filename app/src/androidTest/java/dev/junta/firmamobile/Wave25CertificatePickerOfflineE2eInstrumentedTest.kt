package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave25CertificatePickerOfflineE2eInstrumentedTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val picker = hasAction(Intent.ACTION_OPEN_DOCUMENT)

    @Test
    fun firstSelectionCanBeCancelledAndRetriedAtNormalAndLargeFontScales() {
        val context = instrumentation.targetContext
        val originalSetting = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(originalSetting == "null" || originalSetting.toFloatOrNull()?.isFinite() == true)
        withCleanup({
            shell(
                if (originalSetting == "null") "settings delete system font_scale"
                else "settings put system font_scale $originalSetting",
            )
            val restored = shell("settings get system font_scale").trim()
            if (originalSetting == "null") {
                assertEquals("null", restored)
            } else {
                assertEquals(originalSetting.toFloat(), restored.toFloat(), 0f)
            }
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.fontScale == originalScale
            }
        }) {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    context.resources.configuration.fontScale == scale
                }
                exerciseFirstSelection(scale)
            }
        }
    }

    private fun exerciseFirstSelection(scale: Float) {
        val bytes = instrumentation.context.assets.open("synthetic-identity.p12.b64")
            .bufferedReader().use { Base64.decode(it.readText(), Base64.DEFAULT) }
        val store = MemoryReferenceStore()
        val documents = SyntheticDocumentAccess(bytes)
        val session = CertificateSession()
        val repository = CertificateRepository(documents, store, Pkcs12Loader())

        TestCertificateDependencies.install(repository, session, NoOpCertificateUnlockCache).use {
            Intents.init()
            withCleanup({ Intents.release() }) {
                // Stub broadly: even a malformed picker intent must not open real DocumentsUI.
                Intents.intending(picker).respondWith(ActivityResult(Activity.RESULT_CANCELED, null))
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    lateinit var strings: Resources
                    scenario.onActivity {
                        strings = it.resources
                        assertEquals(scale, strings.configuration.fontScale, 0f)
                    }
                    cancelFirstSelection(strings, store, documents)
                    retryAndUnlock(strings, store, documents, session)
                }
            }
        }
    }

    private fun cancelFirstSelection(
        strings: Resources,
        store: MemoryReferenceStore,
        documents: SyntheticDocumentAccess,
    ) {
        val select = strings.getString(R.string.select_certificate)
        waitForText(select)
        assertNull(store.snapshot)
        rule.onNodeWithText(select).performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        waitForPickerCount(1)
        rule.waitForIdle()
        waitForText(select)
        rule.onNodeWithText(select).performScrollTo().assertIsDisplayed().assertIsEnabled()
        assertNull("Cancellation must not select a certificate", store.snapshot)
        assertEquals("Cancellation must not write a reference", 0, store.writes.get())
        assertEquals("Cancellation must not access a document", 0, documents.accesses.get())
        rule.onNodeWithContentDescription(strings.getString(R.string.certificate_password)).assertDoesNotExist()
    }

    private fun retryAndUnlock(
        strings: Resources,
        store: MemoryReferenceStore,
        documents: SyntheticDocumentAccess,
        session: CertificateSession,
    ) {
        // Espresso uses the most recently registered matching stub.
        val result = Intent().setData(FIXTURE_URI)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        Intents.intending(picker).respondWith(ActivityResult(Activity.RESULT_OK, result))
        rule.onNodeWithText(strings.getString(R.string.select_certificate))
            .performScrollTo().performClick()
        waitForPickerCount(2)

        val passwordLabel = strings.getString(R.string.certificate_password)
        val unlock = strings.getString(R.string.unlock_certificate)
        waitForPassword(passwordLabel)
        val selected = checkNotNull(store.snapshot)
        assertEquals(FIXTURE_URI, selected.uri)
        assertEquals(FIXTURE_NAME, selected.displayName)
        assertEquals(CertificateRepository.MIME_X_PKCS12, selected.mimeType)
        assertEquals(1, documents.grants.get())

        rule.onNodeWithTag("certificate-password-next").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText(unlock).assertDoesNotExist()
        rule.onNodeWithContentDescription(passwordLabel)
            .performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(TEST_PASSPHRASE)) }
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        rule.onNodeWithText(unlock).performScrollTo().assertIsEnabled().performClick()

        val ready = strings.getString(R.string.home_status_ready)
        waitForText(ready)
        rule.onNodeWithText(ready).assertIsDisplayed()
        rule.waitForIdle()
        rule.onNodeWithContentDescription(passwordLabel).assertDoesNotExist()
        rule.onNodeWithText(TEST_PASSPHRASE, useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { assertTrue(session.state() is CertificateSessionState.Unlocked) }
        assertEquals(FIXTURE_URI, checkNotNull(store.snapshot).uri)
        assertTrue("Unlock must read the synthetic PKCS#12", documents.opens.get() > 0)

        // Returning to the locked UI must not resurrect the submitted password.
        rule.onNodeWithContentDescription(strings.getString(R.string.certificate_options))
            .performScrollTo().performClick()
        rule.onNodeWithText(strings.getString(R.string.lock_certificate)).performClick()
        waitForPassword(passwordLabel)
        rule.onNodeWithTag("certificate-password-next").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText(unlock).assertDoesNotExist()
        rule.onNodeWithText(TEST_PASSPHRASE, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(2, Intents.getIntents().count(picker::matches))
    }

    private fun waitForPickerCount(expected: Int) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            Intents.getIntents().count(picker::matches) >= expected
        }
        val requests = Intents.getIntents().filter(picker::matches)
        assertEquals(expected, requests.size)
        val request = requests.last()
        assertEquals("*/*", request.type)
        assertTrue(request.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals(
            listOf("application/x-pkcs12", "application/pkcs12", "application/octet-stream"),
            request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList(),
        )
    }

    private fun waitForText(text: String) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForPassword(label: String) {
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText() }

    private fun <T> withCleanup(cleanup: () -> Unit, block: () -> T): T {
        var primary: Throwable? = null
        try {
            return block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                cleanup()
            } catch (failure: Throwable) {
                if (primary == null) throw failure
                if (primary !== failure) primary.addSuppressed(failure)
            }
        }
    }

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
        val accesses = AtomicInteger()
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
            accesses.incrementAndGet()
            check(uri == FIXTURE_URI)
        }
    }

    companion object {
        private const val TIMEOUT = 25_000L
        private const val FIXTURE_NAME = "synthetic-identity.p12"
        private const val TEST_PASSPHRASE = "test-password-123"
        private val FIXTURE_URI = Uri.parse("content://dev.junta.firmamobile.tests/wave25/synthetic-identity.p12")
    }
}
