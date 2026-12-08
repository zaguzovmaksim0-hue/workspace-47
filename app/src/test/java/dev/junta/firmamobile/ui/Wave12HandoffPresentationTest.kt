package dev.junta.firmamobile.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave12HandoffPresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun seededSummarySeparatesAppLabelsAndPublicHostsFromRoutingDetails() {
        val random = Random(120404)
        repeat(400) {
            val id = random.nextInt(1_000_000)
            val host = "sede$id.example.es"
            val pkg = "es.example.app$id"
            val label = "Mi oficina $id"
            val scheme = listOf("tel", "mailto", "clave$id").random(random)
            val request = ExternalAppConsentDetails(host, scheme, pkg, "alternativa.example.es")
            val expected = when (scheme) {
                "tel" -> HandoffAppKind.PHONE
                "mailto" -> HandoffAppKind.EMAIL
                else -> HandoffAppKind.OTHER
            }
            assertEquals(expected, request.summary(label).kind)
            assertEquals(label.takeIf { expected == HandoffAppKind.OTHER }, request.summary(label).installedName)
            val parameter = "t$id"
            val link = "https://$host/procedimiento?ticket=$parameter#apartado"
            val detailsOnly = listOf(pkg, link, "$label\u202e", "$label\n$parameter", "$label?$parameter")
            assertNull(request.summary(detailsOnly.random(random)).installedName)
            assertEquals(host, ConsentDisplayText.host(PublicBrowserAddress.parseUserInput(link)?.host))
        }
    }

    @Test fun unknownOrUnsafeAppCannotSupplyItsOwnFriendlyName() {
        assertNull(ExternalAppConsentDetails("sede.es", "clave", null, null).summary("Cl@ve").installedName)
        val explicit = ExternalAppConsentDetails("sede.es", "clave", "es.example.app", null)
        assertEquals("Cl@ve", explicit.summary("Cl@ve").installedName)
        val blocked = ExternalAppConsentDetails("sede.es\n", "clave", "es.example.app", null)
        assertNull(blocked.summary("Oficina").installedName)
        assertNull(ConsentDisplayText.host("sede.es/proceso?token=sintetico"))
    }

    @Test fun detailsStayCollapsedUntilAskedAndNeverLaunchTheApp() {
        var opened = 0
        rule.setContent {
            JuntaFirmaTheme {
                ExternalAppConsentDialog(
                    ExternalAppConsentDetails("sede.example.es", "identifica", "es.example.uninstalled", "otro.es"),
                    onOpenApp = { opened++ }, onOpenWeb = { opened++ }, onCancel = {},
                )
            }
        }
        val technical = rule.onNodeWithText("es.example.uninstalled", substring = true)
        technical.assertExists().assertIsNotDisplayed()
        rule.onNodeWithText("otro.es", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("handoff-details-toggle").performScrollTo().performClick()
        technical.performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("handoff-details-toggle").performScrollTo().performClick()
        technical.assertIsNotDisplayed()
        assertEquals(0, opened)
        rule.onNodeWithTag("external-app-open").performClick()
        assertEquals(1, opened)
    }

    @Test fun webSummaryIsOnlyTheHostAndDisclosureDoesNotSubmitTheAddress() {
        var result: URI? = null
        val input = "https://sede.example.es/formulario?ticket=synthetic"
        rule.setContent { JuntaFirmaTheme { PublicWebOpenDialog(onOpen = { result = it }, onDismiss = {}) } }
        rule.onNodeWithTag("public-web-address").performTextReplacement(input)
        val app = RuntimeEnvironment.getApplication()
        val expected = app.getString(R.string.wave12_handoff_web_destination, "sede.example.es")
        rule.onNodeWithText(expected).assertIsDisplayed()
        rule.onNodeWithTag("handoff-details-toggle").performScrollTo().performClick()
        assertNull(result)
        rule.onNodeWithTag("public-web-open-confirm").performClick()
        assertEquals(URI(input), result)
    }
}
