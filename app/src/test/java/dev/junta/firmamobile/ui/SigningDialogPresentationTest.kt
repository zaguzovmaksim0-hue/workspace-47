package dev.junta.firmamobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.junta.firmamobile.afirma.servlet.AfirmaCertificateEvidence
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaContext
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w412dp-h915dp-mdpi")
class SigningDialogPresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun endpointSummaryKeepsDistinctHostsPortsAndNonHttpsSchemes() {
        val rng = Random(47)
        repeat(128) {
            val host = "portal-" + rng.nextInt(100000) + ".example.invalid"
            val port = rng.nextInt(1024, 65536)
            assertEquals(host, consentEndpointSummary("https://" + host + "/storage"))
            assertEquals(host, consentEndpointSummary("https://" + host + ":443/storage"))
            assertEquals(host + ":" + port, consentEndpointSummary("https://" + host + ":" + port + "/storage"))
            val nonHttps = "http://" + host + ":" + port + "/storage"
            assertEquals(nonHttps, consentEndpointSummary(nonHttps))
        }
        assertEquals("[2001:db8::1]:8443", consentEndpointSummary("https://[2001:db8::1]:8443/storage"))
    }

    @Test fun seededRequestsKeepEssentialFactsAndWarningsButRevealTechnicalDataOnlyOnDemand() {
        val rng = Random(47)
        val cases = List(2) { Scenario.entries.shuffled(rng) }.flatten()
        val current = mutableStateOf(Fixture(0, cases.first(), false))
        var actions = 0
        val action: () -> Unit = { actions++ }
        rule.setContent {
            JuntaFirmaTheme {
                val fixture = current.value
                when (fixture.scenario) {
                    Scenario.PORTAL -> SigningConfirmationDialog(fixture.portal(), action, action)
                    Scenario.CLIENT_AUTH -> InteractiveClientAuthDialog(fixture.auth(), action, action, action)
                    else -> NativeAfirmaConsentDialog(fixture.native(), action, action, action, action)
                }
            }
        }
        cases.forEachIndexed { index, scenario ->
            val fixture = Fixture(index + 1, scenario, rng.nextBoolean())
            rule.runOnIdle { current.value = fixture }
            rule.onNodeWithTag(fixture.detailsTag).assertDoesNotExist()
            rule.onNodeWithText(fixture.host, substring = true).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(OWNER, substring = true).performScrollTo().assertIsDisplayed()
            for (warning in fixture.warningTags) {
                rule.onNodeWithTag(warning).performScrollTo().assertIsDisplayed()
            }
            if (scenario == Scenario.PORTAL) {
                rule.onNodeWithText("SHA-1", substring = true).performScrollTo().assertIsDisplayed()
            }
            fixture.technical.forEach { value ->
                rule.onNodeWithText(value, substring = true).assertDoesNotExist()
            }
            rule.onNodeWithTag(fixture.toggleTag).performScrollTo().performClick()
            rule.onNodeWithTag(fixture.detailsTag).assertExists()
            fixture.technical.forEach { value ->
                rule.onNodeWithText(value, substring = true).performScrollTo().assertIsDisplayed()
            }
            rule.runOnIdle { assertEquals(0, actions) }
            // Leave it expanded: the next distinct request must collapse without user action.
        }
    }

    @Test fun sameOriginUsesOneSummaryHostAndKeepsBothFullEndpointRolesInDetails() {
        val host = "same.example.invalid"
        val source = "https://" + host
        val destination = source + "/result"
        val prompt = AfirmaConsentPrompt(
            UUID(1L, 1L), AfirmaConsentDetails(
                source, destination, "sign", "CAdES", "SHA256withRSA", 32, "a".repeat(64),
            ), AfirmaConsentPhase.REVIEW, OWNER, null,
        )
        rule.setContent {
            JuntaFirmaTheme {
                NativeAfirmaConsentDialog(prompt, {}, {}, {}, {})
            }
        }
        assertEquals(1, rule.onAllNodesWithText(host).fetchSemanticsNodes().size)
        rule.onNodeWithText(source).assertDoesNotExist()
        rule.onNodeWithText(destination).assertDoesNotExist()
        rule.onNodeWithTag("native-afirma-details-toggle").performScrollTo().performClick()
        rule.onNodeWithText(source).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(destination).performScrollTo().assertIsDisplayed()
    }

    private enum class Scenario { PORTAL, NATIVE, EXTERNAL, BATCH, CO_SIGN, HASH, CLIENT_AUTH }

    private data class Fixture(val index: Int, val scenario: Scenario, val customPort: Boolean) {
        val id = UUID(0L, index.toLong())
        val host = "portal-" + index + ".example.invalid" + if (customPort) ":8443" else ""
        private val destination = "https://" + host + "/result"
        private val source = "https://source-" + index + ".example.invalid"
        private val hash = "ab".repeat(31) + index.toString(16).padStart(2, '0')
        private val payloadBytes = if (scenario == Scenario.HASH) 32 else 12345 + index
        private val certificateHash = "cd".repeat(31) + index.toString(16).padStart(2, '0')
        private val algorithm = if (scenario == Scenario.PORTAL) "SHA1withRSA" else "SHA256withRSA"
        private val policy = "1.3.6.1.4.1.55555.47." + index
        val detailsTag = when (scenario) {
            Scenario.PORTAL -> "signing-technical-details"
            Scenario.CLIENT_AUTH -> "interactive-client-auth-details"
            else -> "native-afirma-details"
        }
        val toggleTag = detailsTag + "-toggle"
        val warningTags = when (scenario) {
            Scenario.EXTERNAL -> listOf("external-afirma-warning")
            Scenario.BATCH -> listOf("native-batch-count")
            Scenario.CO_SIGN -> listOf("native-cades-cosign-notice", "native-cades-policy-notice")
            Scenario.HASH -> listOf("native-cades-provided-hash-notice")
            else -> emptyList()
        }
        val technical = when (scenario) {
            Scenario.PORTAL -> listOf(algorithm, "Synthetic profile")
            Scenario.CLIENT_AUTH -> listOf(source)
            Scenario.EXTERNAL -> listOf(
                destination, algorithm, hash, certificateHash,
                "2048 bytes", "https://retrieval.example.invalid/request", "$payloadBytes bytes",
            )
            Scenario.CO_SIGN -> listOf(destination, algorithm, hash, policy, "$payloadBytes bytes")
            else -> listOf(destination, algorithm, hash, "$payloadBytes bytes")
        }

        fun portal() = SigningUiState.AwaitingConfirmation(
            id, host, "Synthetic profile", CompatibilityStatus.VERIFIED_E2E, "Synthetic operation",
            "CAdES", algorithm, OWNER, requiresLegacySha1Warning = true,
        )

        fun auth() = InteractiveClientAuthPrompt(id, host, source, OWNER, null)

        fun native(): AfirmaConsentPrompt {
            val details = AfirmaConsentDetails(
                if (scenario == Scenario.EXTERNAL) null else source,
                destination,
                when (scenario) {
                    Scenario.BATCH -> "batch"
                    Scenario.CO_SIGN -> "cosign"
                    else -> "sign"
                },
                if (scenario == Scenario.CO_SIGN) "CAdES · co-sign · attached" else "CAdES",
                algorithm, payloadBytes, hash,
                batchItems = if (scenario == Scenario.BATCH) 3 else null,
                externalContext = if (scenario == Scenario.EXTERNAL) {
                    ExternalAfirmaContext.from("afirma://sign?fileid=synthetic")
                        .withRetrieval(URI("https://retrieval.example.invalid/request"))
                } else null,
                signaturePolicySummary = if (scenario == Scenario.CO_SIGN) policy else null,
                providedDigestAlgorithm = if (scenario == Scenario.HASH) "SHA-256" else null,
            )
            return AfirmaConsentPrompt(
                id, details, AfirmaConsentPhase.REVIEW, OWNER, null,
                certificateEvidence = if (scenario == Scenario.EXTERNAL) {
                    AfirmaCertificateEvidence(2048, certificateHash)
                } else null,
            )
        }
    }

    private companion object {
        const val OWNER = "Synthetic certificate owner"
    }
}
