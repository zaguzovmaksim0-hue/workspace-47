package dev.junta.firmamobile.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w390dp-h720dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra11CertificateHelpSaveableTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun recreationRestoresRawQueryAndMatchesButNotAfterClearingOrClosingHelp() {
        launchHost().use { scenario ->
            val open = mutableStateOf(true)
            val search = rule.onNodeWithTag("certificate-help-search")
            val clear = rule.onNodeWithTag("certificate-help-clear")
            fun assertQuery(value: String) =
                assertEquals(value, search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)

            scenario.showHelp(open)
            val query = "  FÁBRICA, CADUCADO "
            search.performTextReplacement(query)
            scenario.recreate()
            scenario.showHelp(open)
            assertQuery(query)
            rule.onNodeWithTag("certificate-help-CERTIFICATE_EXPIRED").assertIsDisplayed()
            rule.onNodeWithTag("certificate-help-INVALID_PASSWORD").assertDoesNotExist()

            clear.performClick()
            scenario.recreate()
            scenario.showHelp(open)
            assertQuery("")
            clear.assertDoesNotExist()

            search.performTextReplacement("   FNMT, contrasen\u0303a  ")
            rule.runOnIdle { open.value = false }
            search.assertDoesNotExist()
            rule.runOnIdle { open.value = true }
            assertQuery("")
            clear.assertDoesNotExist()
        }
    }

    @Test
    fun filteredViewportIsRestoredInsteadOfJumpingToTheFirstResult() {
        launchHost().use { scenario ->
            val open = mutableStateOf(true)
            scenario.showHelp(open)
            val search = rule.onNodeWithTag("certificate-help-search")
            search.performTextReplacement("FNMT")
            search.performImeAction()
            val list = rule.onNodeWithTag("certificate-help-list")
            fun offset() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

            list.performScrollToIndex(8)
            val scrolled = offset()
            assertTrue(scrolled > 0f)
            scenario.recreate()
            scenario.showHelp(open)
            assertEquals(scrolled, offset(), 1f)
        }
    }

    @Test
    fun oversizedPastesNeverSaveASecretPrefixOrInventATokenOnRecreation() {
        val random = Random(251_173)
        val entries = localizedEntries("es")
        repeat(128) {
            val accepted = "FNMT".padEnd(random.nextInt(4, 513), ' ')
            assertEquals(accepted, certificateHelpSavedQuery(accepted))
            val padding = " ".repeat(random.nextInt(513, 2049))
            for (raw in listOf("FNMT" + padding, padding + "FNMT", padding + "\uD801\uDC00")) {
                assertTrue(filterCertificateHelp(entries, raw).isEmpty())
                assertEquals(null, certificateHelpSavedQuery(raw))
            }
            assertEquals("", certificateHelpSavedQuery(padding))
        }
    }

    @Test
    fun oversizedQueryIsBoundedAcrossRecreationAndPreservesRejection() {
        val entries = localizedEntries("es")
        val random = Random(370312)
        val cases = listOf(
            " ".repeat(600) + "FNMT",
            "a".repeat(509) + "\uD83D\uDE00" + "b".repeat(100),
            " ".repeat(1024),
        ) + List(16) {
            val lead = " ".repeat(random.nextInt(0, 600))
            val body = "x".repeat(random.nextInt(513, 1200))
            lead + body
        }
        for (raw in cases) {
            val saved = certificateHelpSavedQuery(raw)
            // A rejected paste carries no raw text or fabricated searchable prefix into saved state.
            assertEquals(if (raw.isBlank()) "" else null, saved)
            assertEquals(filterCertificateHelp(entries, raw), saved?.let { filterCertificateHelp(entries, it) }.orEmpty())
        }

        launchHost().use { scenario ->
            val open = mutableStateOf(true)
            scenario.showHelp(open)
            val search = rule.onNodeWithTag("certificate-help-search")
            val message = ApplicationProvider.getApplicationContext<Context>()
                .getString(R.string.wave25_cert_help_too_long)
            search.performTextReplacement(" ".repeat(600) + "FNMT")
            assertEquals("", search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            rule.onNodeWithTag("certificate-help-empty").assertIsDisplayed()
            rule.onNodeWithText(message).assertIsDisplayed()
            search.performImeAction()
            rule.onNodeWithText(message).assertIsDisplayed()
            scenario.recreate()
            scenario.showHelp(open)
            val restored = search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
            assertEquals("", restored)
            rule.onNodeWithTag("certificate-help-empty").assertIsDisplayed()
            rule.onNodeWithText(message).assertIsDisplayed()
            rule.onNodeWithTag("certificate-help-clear").performClick()
            rule.onNodeWithTag("certificate-help-empty").assertDoesNotExist()
            search.performTextReplacement("FNMT")
            rule.onNodeWithTag("certificate-help-INVALID_PASSWORD").assertIsDisplayed()
        }
    }

    @Test
    fun appRootLegalHelpSurvivesRecreationAndResetsAfterDismiss() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helpTitle = context.getString(R.string.wave13_dialogs_help_title)
        val backDesc = context.getString(R.string.legal_back)
        val closeDesc = context.getString(R.string.close)
        launchHost().use { scenario ->
            fun showRoot() = scenario.onActivity { activity ->
                activity.setContent { JuntaFirmaTheme { AppRoot() } }
            }
            showRoot()
            rule.onNodeWithTag("open-legal-information").performScrollTo().performClick()
            rule.onNodeWithTag("legal-information-dialog").assertIsDisplayed()
            rule.onNodeWithText(helpTitle).performClick()
            val search = rule.onNodeWithTag("certificate-help-search")
            search.performTextReplacement("CADUCADO")

            scenario.recreate()
            showRoot()
            rule.onNodeWithTag("legal-information-dialog").assertIsDisplayed()
            assertEquals("CADUCADO", search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            rule.onNodeWithTag("certificate-help-CERTIFICATE_EXPIRED").assertIsDisplayed()

            rule.onNodeWithContentDescription(backDesc).performClick()
            rule.onNodeWithContentDescription(closeDesc).performClick()
            rule.onNodeWithTag("legal-information-dialog").assertDoesNotExist()

            rule.onNodeWithTag("open-legal-information").performScrollTo().performClick()
            rule.onNodeWithText(helpTitle).performClick()
            assertEquals("", search.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }
    }

    private fun launchHost(): ActivityScenario<ComponentActivity> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = ComponentName(context, ComponentActivity::class.java)
        shadowOf(context.packageManager).addActivityIfNotPresent(host)
        return ActivityScenario.launch(Intent().setComponent(host))
    }

    private fun ActivityScenario<ComponentActivity>.showHelp(open: State<Boolean>) = onActivity { activity ->
        activity.setContent {
            JuntaFirmaTheme {
                if (open.value) Column(Modifier.fillMaxSize()) { certificateHelpList() }
            }
        }
    }

    @Test
    fun seededMultilingualQueriesKeepTheSameResultsAcrossCanonicalSpellingsAndTokenOrder() {
        val random = Random(370311)
        val synonyms = mapOf(
            "es" to "caducado", "en" to "expired", "ca" to "caducat", "eu" to "iraungi", "gl" to "caducou",
        )
        for ((language, expired) in synonyms) {
            val entries = localizedEntries(language)
            val words = listOf("FÁBRICA", expired)
            repeat(32) {
                val topics = entries.shuffled(random)
                val expected = filterCertificateHelp(topics, words.joinToString(" "))
                assertTrue(CertificateUiError.CERTIFICATE_EXPIRED in expected.map { it.error })
                val variant = words.shuffled(random).joinToString(listOf("  ", " / ", ", ").random(random)) { token ->
                    val accented = Normalizer.normalize(token, Normalizer.Form.NFD)
                    if (random.nextBoolean()) accented.lowercase(Locale.ROOT) else accented.uppercase(Locale.ROOT)
                }
                assertEquals(expected, filterCertificateHelp(topics, variant))
                assertTrue(filterCertificateHelp(topics, "$variant improbableterm").isEmpty())
            }
        }
    }

    private fun localizedEntries(language: String): List<CertificateHelpEntry> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
        }
        val resources = context.createConfigurationContext(configuration).resources
        return certificateHelpOrder.map { error ->
            CertificateHelpEntry(
                error, resources.getString(error.helpTitleRes), resources.getString(error.recoveryHintRes),
            )
        }
    }
}
