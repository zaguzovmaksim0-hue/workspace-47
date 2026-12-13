package dev.junta.firmamobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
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
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSessionState
import dev.junta.firmamobile.certificate.NoOpCertificateUnlockCache
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** API 36 real app flow; only SAF picker results and the synthetic identity source are fixtures. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave22OfflineSigningE2eInstrumentedTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun wrongPasswordThenSignSaveAndVerifyDetachedPdf() {
        val fixture = Wave22OfflineSigningFixture()
        fixture.withPdf { source ->
            fixture.withSignature { destination ->
                withUnlockedHome(fixture, source, result(destination)) { strings ->
                    openReview(strings, fixture.name(source))
                    showPreview(strings)
                    confirmReview(strings)
                    assertEquals(0, fixture.read(destination).size)
                    save(strings)
                    waitForText(strings.getString(R.string.local_signing_saved))
                    rule.onNodeWithText(strings.getString(R.string.local_signing_saved))
                        .performScrollTo().assertIsDisplayed()
                    assertPickerContracts(fixture.name(source), expectedSaves = 1)
                    val signature = fixture.read(destination)
                    assertTrue("Saved CMS is empty", signature.isNotEmpty())
                    assertArrayEquals(fixture.pdf, fixture.read(source))
                    assertEquals(OfflineCmsStatus.DETACHED_CONTENT_REQUIRED, OfflineCmsVerifier.verify(signature).status)
                    val verified = OfflineCmsVerifier.verify(signature, fixture.pdf)
                    assertEquals(OfflineCmsStatus.VERIFIED, verified.status)
                    assertEquals(1, verified.verifiedSigners)
                    // Change the PDF's drawing colour without changing its length or xref offsets.
                    val changed = fixture.pdf.toString(Charsets.US_ASCII)
                        .replace("0 0 1 RG", "1 0 0 RG").toByteArray(Charsets.US_ASCII)
                    assertEquals(fixture.pdf.size, changed.size)
                    assertTrue(!fixture.pdf.contentEquals(changed))
                    assertEquals(OfflineCmsStatus.INVALID, OfflineCmsVerifier.verify(signature, changed).status)
                }
            }
        }
    }

    @Test
    fun largeFontReviewAndSaveCancellationNeverCreateOutput() {
        val fixture = Wave22OfflineSigningFixture()
        fixture.withLargeFont {
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                fixture.context.resources.configuration.fontScale == 2.0f
            }
            fixture.withPdf { source ->
                withUnlockedHome(fixture, source, ActivityResult(Activity.RESULT_CANCELED, null), 2.0f) { strings ->
                    openReview(strings, fixture.name(source))
                    showPreview(strings)
                    waitForConfirmEnabled()
                    rule.onNodeWithTag("local-signing-confirm").assertIsDisplayed().assertIsEnabled()
                    cancelDialog()
                    assertPickerContracts(fixture.name(source), expectedSaves = 0)
                    fixture.assertNoSignatureRow()

                    openReview(strings, fixture.name(source))
                    confirmReview(strings)
                    save(strings)
                    waitForText(strings.getString(R.string.ux_w11_02_save_again))
                    rule.onNodeWithTag("local-signing-confirm").assertIsDisplayed().assertIsEnabled()
                    rule.onNodeWithText(strings.getString(R.string.local_signing_saved)).assertDoesNotExist()
                    cancelDialog()
                    assertPickerContracts(fixture.name(source), expectedSaves = 1, expectedOpens = 2)
                    fixture.assertNoSignatureRow()
                    assertArrayEquals(fixture.pdf, fixture.read(source))
                }
            }
        }
    }

    private fun withUnlockedHome(
        fixture: Wave22OfflineSigningFixture,
        source: Uri,
        saveResult: ActivityResult,
        expectedFontScale: Float? = null,
        block: (Resources) -> Unit,
    ) {
        fixture.withIdentity { repository ->
            val session = CertificateSession()
            TestCertificateDependencies.install(repository, session, NoOpCertificateUnlockCache).use {
                Intents.init()
                wave22WithCleanup(Intents::release) {
                    Intents.intending(hasAction(Intent.ACTION_OPEN_DOCUMENT)).respondWith(result(source))
                    Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT)).respondWith(saveResult)
                    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                        lateinit var strings: Resources
                        scenario.onActivity {
                            strings = it.resources
                            expectedFontScale?.let { scale -> assertEquals(scale, it.resources.configuration.fontScale, 0f) }
                        }
                        // Compose can be idle while deferred provider warmup still shows the waiting home.
                        val tileDescription = strings.getString(R.string.local_signing_title)
                        val password = strings.getString(R.string.certificate_password)
                        waitForContentDescription(password)
                        val tile = rule.onNodeWithContentDescription(tileDescription)
                        openSignCard()
                        waitForContentDescription(password)
                        tile.assertDoesNotExist()
                        enterPassword(strings, "wrong-password")
                        waitForText(strings.getString(R.string.error_password_or_file))
                        rule.onNodeWithText(strings.getString(R.string.error_password_or_file))
                            .performScrollTo().assertIsDisplayed()
                        rule.runOnIdle { assertTrue(session.state() !is CertificateSessionState.Unlocked) }
                        tile.assertDoesNotExist()

                        enterPassword(strings, WAVE22_PASSWORD)
                        waitForText(strings.getString(R.string.home_status_ready))
                        rule.onNodeWithText(strings.getString(R.string.home_status_ready)).assertIsDisplayed()
                        rule.runOnIdle { assertTrue(session.state() is CertificateSessionState.Unlocked) }
                        openSignCard()
                        waitForContentDescription(tileDescription)
                        tile.performScrollTo().assertIsEnabled()
                        block(strings)
                    }
                }
            }
        }
    }

    private fun openSignCard() {
        rule.onNodeWithTag("shell-tab-Documents").performClick()
        waitForTag("open-document-sign")
        rule.onNodeWithTag("open-document-sign").performScrollTo().assertIsEnabled().performClick()
    }

    private fun enterPassword(strings: Resources, password: String) {
        val passwordDescription = strings.getString(R.string.certificate_password)
        waitForContentDescription(passwordDescription)
        rule.onNodeWithContentDescription(passwordDescription)
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(password)) }
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        val unlockText = strings.getString(R.string.unlock_certificate)
        waitForText(unlockText)
        rule.onNodeWithText(unlockText).performScrollTo().performClick()
    }

    private fun openReview(strings: Resources, name: String) {
        rule.onNodeWithContentDescription(strings.getString(R.string.local_signing_title))
            .performScrollTo().assertIsEnabled().performClick()
        waitForTag("local-signing-name")
        rule.onNodeWithText(strings.getString(R.string.local_signing_name, name))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.ux_w11_02_pdf_format))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("pdf-preview-image").assertDoesNotExist()
    }

    private fun showPreview(strings: Resources) {
        rule.onNodeWithTag("pdf-preview-show").performScrollTo().assertIsEnabled().performClick()
        waitForTag("pdf-preview-image")
        rule.onNodeWithTag("pdf-preview-image").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(strings.getString(R.string.pdf_preview_page_indicator, 1, 1))
            .performScrollTo().assertIsDisplayed()
    }

    private fun confirmReview(strings: Resources) {
        waitForConfirmEnabled()
        rule.onNodeWithTag("local-signing-confirm").assertIsDisplayed().assertIsEnabled().performClick()
        waitForText(strings.getString(R.string.local_signing_ready))
    }

    private fun waitForConfirmEnabled() {
        // The real UI arms consent after presentation frames, not a fixed wall-clock sleep.
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithTag("local-signing-confirm").fetchSemanticsNodes().any { node ->
                !node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }
    }

    private fun save(strings: Resources) {
        rule.onNodeWithText(strings.getString(R.string.local_signing_save)).assertIsDisplayed()
        rule.onNodeWithTag("local-signing-confirm").assertIsEnabled().performClick()
    }

    private fun cancelDialog() {
        rule.onNodeWithTag("local-signing-cancel").assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis = TIMEOUT) {
            rule.onAllNodesWithTag("local-signing-dialog").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun assertPickerContracts(name: String, expectedSaves: Int, expectedOpens: Int = 1) {
        val intents = Intents.getIntents()
        val opens = intents.filter { it.action == Intent.ACTION_OPEN_DOCUMENT }
        assertEquals(expectedOpens, opens.size)
        opens.forEach {
            assertTrue(it.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
            assertTrue(it.hasCategory(Intent.CATEGORY_OPENABLE))
        }
        val saves = intents.filter { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(expectedSaves, saves.size)
        saves.forEach {
            assertEquals(WAVE22_SIGNATURE_MIME, it.type)
            assertEquals("$name.csig", it.getStringExtra(Intent.EXTRA_TITLE))
        }
    }

    private fun result(uri: Uri) = ActivityResult(Activity.RESULT_OK, Intent().setData(uri))

    private fun waitForText(text: String) = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForContentDescription(description: String) = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForTag(tag: String) = rule.waitUntil(timeoutMillis = TIMEOUT) {
        rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
