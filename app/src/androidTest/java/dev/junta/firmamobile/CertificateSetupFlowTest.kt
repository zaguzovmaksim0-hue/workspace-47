package dev.junta.firmamobile

import android.net.Uri
import android.util.Base64
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.certificate.CertificateDocumentAccess
import dev.junta.firmamobile.certificate.CertificateDocumentMetadata
import dev.junta.firmamobile.certificate.CertificateReferenceStore
import dev.junta.firmamobile.certificate.CertificateRepository
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSessionState
import dev.junta.firmamobile.certificate.Pkcs12Loader
import dev.junta.firmamobile.certificate.StoredCertificateReference
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CertificateSetupFlowTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun wrongPasswordThenUnlockBackgroundRecreateAndManualLockKeepsKeyMemoryOnly() {
        val uri = Uri.parse("content://dev.junta.firmamobile.tests/synthetic-identity.p12")
        val bytes = syntheticPkcs12()
        val reference = StoredCertificateReference(
            uri = uri,
            displayName = "synthetic-identity.p12",
            mimeType = CertificateRepository.MIME_X_PKCS12,
            size = bytes.size.toLong(),
            summary = null,
        )
        val repository = CertificateRepository(
            documentAccess = SyntheticDocumentAccess(uri, bytes),
            referenceStore = MemoryReferenceStore(reference),
            loader = Pkcs12Loader(),
        )
        val session = CertificateSession()

        TestCertificateDependencies.install(repository, session).use {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var strings: android.content.res.Resources
                scenario.onActivity { strings = it.resources }
                val password = strings.getString(R.string.certificate_password)
                rule.waitUntil(timeoutMillis = 15_000) {
                    rule.onAllNodesWithContentDescription(password).fetchSemanticsNodes().isNotEmpty()
                }
                rule.onNodeWithContentDescription(strings.getString(R.string.certificate_password))
                    .performScrollTo()
                    .assertIsDisplayed()
                assertScreenshotsAllowed(scenario)

                enterPassword("wrong-password", strings)
                waitForText(
                    strings.getString(R.string.error_password_or_file),
                )
                rule.onNodeWithText(
                    strings.getString(R.string.error_password_or_file),
                ).performScrollTo().assertIsDisplayed()
                rule.onNodeWithText("wrong-password").assertDoesNotExist()
                assertScreenshotsAllowed(scenario)

                enterPassword(TEST_PASSPHRASE, strings)
                waitForText(strings.getString(R.string.home_status_ready))
                rule.onNodeWithText(strings.getString(R.string.home_status_ready)).assertIsDisplayed()
                rule.onNodeWithText(strings.getString(R.string.certificate_owner, "Persona de Prueba"), substring = true)
                    .performScrollTo()
                    .assertIsDisplayed()
                rule.runOnIdle {
                    check(session.state() is CertificateSessionState.Unlocked)
                }
                assertScreenshotsAllowed(scenario)

                scenario.moveToState(Lifecycle.State.CREATED)
                rule.runOnIdle {
                    check(session.state() is CertificateSessionState.Unlocked)
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                waitForText(strings.getString(R.string.home_status_ready))
                rule.onNodeWithContentDescription(strings.getString(R.string.certificate_password)).assertDoesNotExist()
                assertScreenshotsAllowed(scenario)

                scenario.recreate()
                waitForText(strings.getString(R.string.home_status_ready))
                rule.onNodeWithContentDescription(strings.getString(R.string.certificate_password)).assertDoesNotExist()
                rule.runOnIdle {
                    check(session.state() is CertificateSessionState.Unlocked)
                }
                assertScreenshotsAllowed(scenario)

                rule.onNodeWithContentDescription(strings.getString(R.string.certificate_options))
                    .performScrollTo()
                    .performClick()
                rule.onNodeWithText(strings.getString(R.string.lock_certificate))
                    .performClick()
                rule.onNodeWithContentDescription(strings.getString(R.string.certificate_password))
                    .performScrollTo()
                    .assertIsDisplayed()
                rule.runOnIdle {
                    check(session.state() is CertificateSessionState.Locked)
                }
                assertScreenshotsAllowed(scenario)
            }
        }
    }

    private fun enterPassword(
        password: String,
        strings: android.content.res.Resources,
    ) {
        rule.onNodeWithContentDescription(strings.getString(R.string.certificate_password))
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(password)) }
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        rule.onNodeWithText(strings.getString(R.string.unlock_certificate))
            .performScrollTo()
            .performClick()
    }

    private fun waitForText(text: String) {
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun assertScreenshotsAllowed(
        scenario: ActivityScenario<MainActivity>,
    ) {
        scenario.onActivity { activity ->
            check(activity.window.attributes.flags and FLAG_SECURE == 0) {
                "FLAG_SECURE must stay disabled so screenshots remain available"
            }
        }
    }

    private fun syntheticPkcs12(): ByteArray {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val base64 = testContext.assets.open("synthetic-identity.p12.b64")
            .bufferedReader()
            .use { it.readText() }
        return Base64.decode(base64, Base64.DEFAULT)
    }

    private class SyntheticDocumentAccess(
        private val expectedUri: Uri,
        private val bytes: ByteArray,
    ) : CertificateDocumentAccess {
        override fun queryMetadata(uri: Uri) = CertificateDocumentMetadata(
            displayName = "synthetic-identity.p12",
            mimeType = CertificateRepository.MIME_X_PKCS12,
            size = bytes.size.toLong(),
        )

        override fun takePersistableReadPermission(uri: Uri) = Unit

        override fun releasePersistableReadPermission(uri: Uri) = Unit

        override fun open(uri: Uri): InputStream {
            check(uri == expectedUri)
            return ByteArrayInputStream(bytes)
        }
    }

    private class MemoryReferenceStore(
        private var reference: StoredCertificateReference?,
    ) : CertificateReferenceStore {
        override suspend fun read(): StoredCertificateReference? = reference

        override suspend fun write(reference: StoredCertificateReference) {
            this.reference = reference
        }

        override suspend fun clear() {
            reference = null
        }
    }

    companion object {
        private const val TEST_PASSPHRASE = "test-password-123"
    }
}
