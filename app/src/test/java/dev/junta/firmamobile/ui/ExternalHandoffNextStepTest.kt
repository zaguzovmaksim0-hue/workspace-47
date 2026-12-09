package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
class ExternalHandoffNextStepTest {
    @get:Rule val rule = createComposeRule()

    private data class Case(val kind: HandoffAppKind, val canOpen: Boolean, val fallback: Boolean) {
        fun details() = ExternalAppConsentDetails(
            "sede.example.es",
            when (kind) {
                HandoffAppKind.PHONE -> "tel"
                HandoffAppKind.EMAIL -> "mailto"
                HandoffAppKind.OTHER -> "clave"
            },
            if (canOpen) null else "invalid\npackage",
            if (fallback) "web.example.es" else null,
        )
    }

    private val cases = HandoffAppKind.entries.flatMap { kind ->
        listOf(false, true).flatMap { open -> listOf(false, true).map { web -> Case(kind, open, web) } }
    }

    private fun expected(case: Case) = when {
        !case.canOpen && case.fallback -> ExternalHandoffNextStep.UNAVAILABLE_WEB
        !case.canOpen -> ExternalHandoffNextStep.UNAVAILABLE_CANCEL
        case.kind == HandoffAppKind.OTHER -> ExternalHandoffNextStep.RETURN_TO_PAGE
        else -> ExternalHandoffNextStep.CONTACT
    }

    @Test fun allTwelveCombinationsUseOnlyApplicableGuidance() {
        assertEquals(12, cases.size)
        cases.forEach { case ->
            val details = case.details()
            assertEquals(case.canOpen, details.canOpenApp)
            assertEquals(case.fallback, details.fallbackHost != null)
            assertEquals(case.kind, details.summary(null).kind)
            assertEquals(expected(case), externalHandoffNextStep(case.kind, case.canOpen, case.fallback))
        }
    }

    @Test fun invalidOriginCannotExposeAnAppOrWebAlternative() {
        val details = ExternalAppConsentDetails("sede.example.es/path", "clave", null, "web.example.es")
        assertEquals(null, details.sourceHost)
        assertEquals(null, details.fallbackHost)
        assertEquals(false, details.canOpenApp)
        assertEquals(
            ExternalHandoffNextStep.UNAVAILABLE_CANCEL,
            externalHandoffNextStep(details.summary(null).kind, details.canOpenApp, details.fallbackHost != null),
        )
    }

    @Test fun matrixAtDoubleFontScale() = checkMatrix()

    @Test
    @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun matrixInLandscapeAtDoubleFontScale() = checkMatrix()

    private fun checkMatrix() {
        RuntimeEnvironment.setFontScale(2f)
        val current = mutableStateOf(cases.first())
        val events = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    ExternalAppConsentDialog(
                        current.value.details(),
                        { events += "app" }, { events += "web" }, { events += "cancel" },
                    )
                }
            }
        }
        cases.forEach { case ->
            rule.runOnIdle { current.value = case }
            val closeOnly = !case.canOpen && !case.fallback
            if (closeOnly) {
                rule.onNodeWithTag("external-app-open").assertDoesNotExist()
            } else {
                val open = rule.onNodeWithTag("external-app-open").performScrollTo().assertIsDisplayed()
                if (case.canOpen) open.assertIsEnabled() else open.assertIsNotEnabled()
            }
            rule.onNodeWithTag("external-app-cancel").performScrollTo().assertIsDisplayed().assertIsEnabled()
            val source = rule.onNodeWithTag("external-app-source")
            if (case.kind == HandoffAppKind.OTHER) source.performScrollTo().assertIsDisplayed()
                .assertTextContains("sede.example.es", substring = true)
            else source.assertDoesNotExist()
            val next = rule.onNodeWithTag("external-app-next-step")
            val message = if (closeOnly) R.string.wave25_handoff_no_alternative else expected(case).message
            if (message == null) next.assertDoesNotExist()
            else rule.onNodeWithText(RuntimeEnvironment.getApplication().getString(message))
                .performScrollTo().assertIsDisplayed()
            val returnText = rule.onNodeWithText(
                RuntimeEnvironment.getApplication().getString(R.string.wave18_handoff_return),
            )
            if (!case.canOpen || case.kind != HandoffAppKind.OTHER) returnText.assertDoesNotExist()
            if (case.canOpen && case.kind != HandoffAppKind.OTHER) {
                val contact = if (case.kind == HandoffAppKind.PHONE) R.string.wave12_handoff_phone
                else R.string.wave12_handoff_email
                rule.onNodeWithText(RuntimeEnvironment.getApplication().getString(contact))
                    .performScrollTo().assertIsDisplayed()
            }
            val web = rule.onNodeWithTag("external-app-web")
            if (case.fallback) web.performScrollTo().assertIsDisplayed().assertIsEnabled()
            else web.assertDoesNotExist()
            rule.runOnIdle { assertEquals(emptyList<String>(), events) }
            if (closeOnly) {
                rule.onNodeWithTag("external-app-cancel")
                    .assertTextContains(RuntimeEnvironment.getApplication().getString(R.string.close))
                    .performClick()
                rule.runOnIdle {
                    assertEquals(listOf("cancel"), events)
                    events.clear()
                }
            }
        }
        rule.runOnIdle { current.value = Case(HandoffAppKind.OTHER, false, true) }
        rule.onNodeWithTag("external-app-web").performScrollTo().performClick()
        rule.onNodeWithTag("external-app-cancel").performClick()
        rule.runOnIdle { assertEquals(listOf("web", "cancel"), events) }
    }
}
