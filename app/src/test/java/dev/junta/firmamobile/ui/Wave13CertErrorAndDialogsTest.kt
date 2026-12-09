package dev.junta.firmamobile.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaParameter
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.Locale
import kotlin.random.Random
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave13CertErrorAndDialogsTest {
    @get:Rule val rule = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun everyDiagnosisHasAnActionInEachLanguageRegardlessOfOrder() {
        val seed = Random(130603)
        for (language in listOf("es", "en", "ca", "eu", "gl").shuffled(seed)) {
            val resources = context.createConfigurationContext(
                Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
            ).resources
            for (error in CertificateUiError.entries.shuffled(seed)) {
                val title = resources.getString(error.helpTitleRes)
                val hint = resources.getString(error.recoveryHintRes)
                assertTrue("$language: $error", title.isNotBlank() && hint.isNotBlank())
                assertNotEquals("$language: $error", title, hint)
            }
        }
        assertEquals(R.string.wave13_dialogs_password_file, CertificateUiError.PASSWORD_INVALID_OR_FILE.recoveryHintRes)
        assertEquals(R.string.wave13_dialogs_password, CertificateUiError.INVALID_PASSWORD.recoveryHintRes)
        assertEquals(R.string.wave13_dialogs_file, CertificateUiError.INVALID_PKCS12_FILE.recoveryHintRes)
        assertEquals(R.string.wave13_dialogs_expired, CertificateUiError.CERTIFICATE_EXPIRED.recoveryHintRes)
        assertEquals(R.string.wave13_dialogs_early, CertificateUiError.CERTIFICATE_NOT_YET_VALID.recoveryHintRes)
    }

    @Test fun consentUsesOnlyTheDestinationHostEvenForLongPortalLinks() {
        val seed = Random(130617)
        repeat(160) {
            val host = "s${seed.nextInt(10000)}.example.es"
            val path = "expedientes/${seed.nextInt()}?ticket=private${seed.nextLong()}#receipt"
            assertEquals(host, BrowserAddressPresentation.hostForConfirmation(host.uppercase(Locale.ROOT)))
            assertEquals(host, BrowserAddressPresentation.hostForConfirmation("https://$host/$path"))
            assertNull(BrowserAddressPresentation.hostForConfirmation("https://user@$host/$path"))
        }
        assertNull(BrowserAddressPresentation.hostForConfirmation("file:///secret"))
        assertNull(BrowserAddressPresentation.hostForConfirmation("a\u202eb.example"))
    }

    @Test fun helpOpensWithActionableAdviceAndBackReturnsToTheInformationMenu() {
        val help = context.getString(R.string.wave13_dialogs_help_title)
        rule.setContent { JuntaFirmaTheme { LegalInformationDialog(onDismiss = {}) } }
        rule.onNodeWithText(help).performScrollTo().performClick()
        rule.onNodeWithTag("certificate-help-list").assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.wave13_dialogs_password)).assertIsDisplayed()
        rule.onNodeWithContentDescription(context.getString(R.string.legal_back)).performClick()
        rule.onNodeWithTag("certificate-help-list").assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.legal_privacy)).performScrollTo().assertIsDisplayed()
    }

    @Test fun returningFromALicenseKeepsTheEntryYouWereReading() {
        val documents = context.assets.open("legal/documents.json").bufferedReader().use { JSONArray(it.readText()) }
        val index = (0 until documents.length()).first {
            documents.getJSONObject(it).getString("asset").startsWith("legal/dependencies/")
        }
        val title = documents.getJSONObject(index).getString("title")
        rule.setContent { JuntaFirmaTheme { LegalInformationDialog(onDismiss = {}) } }
        rule.onNodeWithText(context.getString(R.string.legal_licenses)).performScrollTo().performClick()
        waitForList()
        rule.onNodeWithTag("legal-license-list").performScrollToIndex(index)
        rule.onNodeWithText(title).performClick()
        rule.onNodeWithContentDescription(context.getString(R.string.legal_back)).performClick()
        waitForList()
        // No second scroll: restoring the index rather than the loading view is the regression.
        rule.onNodeWithText(title).assertIsDisplayed()
    }

    @Test fun desktopMenuAnnouncesTheActualModeAfterEachSingleTapAtDoubleFontSize() {
        val desktop = mutableStateOf(false)
        var taps = 0
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    DesktopSiteMenuItem(desktop.value) { taps++; desktop.value = !desktop.value }
                }
            }
        }
        for (label in listOf(R.string.wave13_dialogs_desktop_off, R.string.wave13_dialogs_desktop_on)) {
            rule.onNodeWithTag("browser-desktop-site").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, context.getString(label)),
            ).performClick()
        }
        rule.runOnIdle { assertEquals(2, taps); assertEquals(false, desktop.value) }
    }

    @Test fun anExternalRequestIsOnlyOpenedAfterConfirmationAndDetailsAreOptional() {
        val request = AfirmaRequest(
            rawUri = "afirma://sign?dat=secret", origin = TrustedOrigin("https", "sede.example.es", 443),
            operation = AfirmaOperation.SIGN,
            parameters = mapOf("format" to listOf(AfirmaParameter("CAdES", "CAdES"))),
        )
        val format = context.getString(R.string.afirma_request_format, "CAdES")
        var launches = 0
        rule.setContent { JuntaFirmaTheme { AfirmaObservationDialog(request, "Ana", {}, { launches++ }) } }
        rule.onNodeWithText(format).assertDoesNotExist()
        rule.onNodeWithText(request.rawUri, substring = true).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.native_consent_show_details)).performScrollTo().performClick()
        rule.onNodeWithText(format).performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, launches) }
        rule.onNodeWithText(context.getString(R.string.open_official_autofirma)).performClick()
        rule.runOnIdle { assertEquals(1, launches) }
    }

    @Test fun dependencyTitlesToleratePaddingWithoutCleaningUnsafeContentIntoAHeading() {
        val random = Random(130623)
        repeat(48) {
            val label = "Biblioteca ${random.nextInt()}"
            val padding = " ".repeat(random.nextInt(1, 8))
            assertEquals(label, readableLegalTitle("$padding$label$padding"))
            assertNull(readableLegalTitle("$padding$label\u202e"))
        }
        assertNull(readableLegalTitle(" "))
        assertNull(readableLegalTitle("a".repeat(181)))
    }

    private fun waitForList() {
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("legal-license-list").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
