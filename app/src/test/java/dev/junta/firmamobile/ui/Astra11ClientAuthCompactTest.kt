package dev.junta.firmamobile.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.InteractiveClientAuthProblem
import dev.junta.firmamobile.browser.InteractiveClientAuthPrompt
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w320dp-h640dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Astra11ClientAuthCompactTest {
    @get:Rule val rule = createComposeRule()

    @Test fun narrowPortraitKeepsBothOriginsAndAllConsentActionsReachable() = exerciseCompactDialog()

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land")
    fun shortLandscapeKeepsBothOriginsAndAllConsentActionsReachable() = exerciseCompactDialog()

    @Test fun seededHostAndHolderLabelsUseTheWholeCardWidthWithoutEllipsizing() {
        RuntimeEnvironment.setFontScale(2f)
        val current = mutableStateOf(ready)
        rule.setContent { JuntaFirmaTheme { InteractiveClientAuthDialog(current.value, {}, {}, {}) } }
        val random = Random(37_024)
        val names = listOf("Paz", "María", "Íñigo", "Pujol", "Núñez", "García", "Fernández")
        val domains = listOf("agenciatributaria.gob.es", "clave.gob.es", "seg-social.gob.es")
        repeat(12) { i ->
            val host = "certificados-${"a".repeat(random.nextInt(1, 40))}.${domains.random(random)}"
            val owner = if (i == 0) "Paz" else List(random.nextInt(2, 12)) { names.random(random) }.joinToString(" ")
            rule.runOnIdle { current.value = ready.copy(server = host, certificateOwner = owner) }
            val serverText = layout(R.string.interactive_tls_server, host)
            val holderText = layout(R.string.wave22_client_auth_owner, owner)
            assertEquals("Every summary row owns the same line width", serverText.size.width, holderText.size.width)
        }
    }

    private fun exerciseCompactDialog() {
        RuntimeEnvironment.setFontScale(2f)
        val current = mutableStateOf(ready)
        val events = mutableListOf<String>()
        rule.setContent {
            JuntaFirmaTheme {
                InteractiveClientAuthDialog(current.value, { events += "confirm" }, { events += "unlock" }) {
                    events += "cancel"
                }
            }
        }
        val host = layout(R.string.interactive_tls_server, ready.server)
        assertTrue(host.lineCount > 1)
        assertTrue(layout(R.string.wave22_client_auth_owner, requireNotNull(ready.certificateOwner)).lineCount > 1)
        layout(R.string.interactive_tls_page, ready.pageOrigin.removePrefix("https://"))
        button("change", inBody = true).performClick()
        rule.onNodeWithTag("interactive-client-auth-details-toggle").performScrollTo().performClick()
        layout(R.string.interactive_tls_server, "https://${ready.server}")
        layout(R.string.interactive_tls_page, ready.pageOrigin)
        button("confirm").performClick()
        button("cancel").performClick()
        rule.runOnIdle {
            assertEquals(listOf("unlock", "confirm", "cancel"), events)
            current.value = ready.copy(certificateOwner = null, problem = InteractiveClientAuthProblem.NO_CERTIFICATE)
        }
        rule.onNodeWithTag("interactive-client-auth-confirm").assertDoesNotExist()
        button("unlock").performClick()
        button("cancel").performClick()
        rule.runOnIdle { assertEquals(listOf("unlock", "confirm", "cancel", "unlock", "cancel"), events) }
    }

    private fun layout(res: Int, value: String): TextLayoutResult {
        val expected = RuntimeEnvironment.getApplication().getString(res, value)
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(expected, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        return results.single().also {
            assertEquals(2f, it.layoutInput.density.fontScale, 0.01f)
            assertFalse("Clipped: $expected", it.hasVisualOverflow)
            assertEquals(expected.length, it.getLineEnd(it.lineCount - 1))
        }
    }

    private fun button(suffix: String, inBody: Boolean = false): SemanticsNodeInteraction {
        val target = rule.onNodeWithTag("interactive-client-auth-$suffix")
        if (inBody) target.performScrollTo()
        val node = target.assertIsDisplayed().assertIsEnabled().assertHasClickAction()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
        assertEquals(node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        assertEquals(node.size.height.toFloat(), node.boundsInRoot.height, 1f)
        return target
    }

    private val ready = InteractiveClientAuthPrompt(
        token = UUID(0, 37),
        server = "identificacion-certificado.servicios-ciudadanos.sede.agenciatributaria.gob.es:8443",
        pageOrigin = "https://sede.autenticacion.gob.es",
        certificateOwner = "María de los Ángeles Fernández García de la Peña y Rodríguez Martínez",
        problem = null,
    )
}
