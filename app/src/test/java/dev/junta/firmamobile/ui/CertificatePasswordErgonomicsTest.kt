package dev.junta.firmamobile.ui

import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "es-w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CertificatePasswordErgonomicsTest {
    @get:Rule val rule = createComposeRule()

    private val summary = CertificateSummary(
        ownerName = "Persona de Prueba",
        issuerName = "CA de Prueba",
        validFrom = Instant.parse("2020-01-01T00:00:00Z"),
        validUntil = Instant.parse("2099-01-01T00:00:00Z"),
    )

    @Test
    fun allRetentionChoicesSurviveWrongPasswordAndResetForAnotherCertificate() {
        var state: CertificateUiState by mutableStateOf(locked(reference("initial")))
        val submissions = mutableListOf<CertificateUnlockRetention>()
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(state = state, onUnlock = { password, retention ->
                    assertTrue(password.contentEquals("synthetic".toCharArray()))
                    password.fill('\u0000')
                    submissions.add(retention)
                })
            }
        }

        val cases = CertificateUnlockRetention.entries.flatMap { retention ->
            listOf(false, true).map { success -> retention to success }
        }.shuffled(Random(1501))
        cases.forEachIndexed { index, (retention, success) ->
            val active = reference("case-$index")
            rule.runOnIdle { state = locked(active) }
            enterRevealedPassword()
            if (success) {
                next()
            } else {
                rule.onNodeWithContentDescription("Contraseña del certificado").performImeAction()
            }
            rule.runOnIdle { assertEquals(index, submissions.size) }
            assertSelected(CertificateUnlockRetention.FIFTEEN_MINUTES)
            select(retention)
            rule.onNodeWithText("Desbloquear certificado").performScrollTo().performClick()
            // Check immediate submit reset even before the ViewModel changes state.
            visibility().assertTextContains("Mostrar contraseña")
            rule.onNodeWithText("synthetic").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(retention, submissions.last())
                state = CertificateUiState.Unlocking(active, null)
            }
            rule.waitForIdle()
            rule.runOnIdle {
                state = if (success) {
                    CertificateUiState.Unlocked(active, summary)
                } else {
                    CertificateUiState.Locked(active, null, CertificateUiError.PASSWORD_INVALID_OR_FILE)
                }
            }
            rule.waitForIdle()
            if (success) {
                visibility().assertDoesNotExist()
                rule.runOnIdle { state = locked(active) }
            }
            visibility().assertTextContains("Mostrar contraseña")
            enterRevealedPassword()
            next()
            assertSelected(retention)
            // Change entry within the same PKCS#12 file as well as changing URIs.
            rule.runOnIdle {
                state = locked(active.copy(selectedCertificateSha256 = "a".repeat(64)))
            }
            visibility().assertTextContains("Mostrar contraseña")
            rule.onNodeWithText("synthetic").assertDoesNotExist()
            rule.onNodeWithTag("certificate-retention-menu").assertDoesNotExist()
            enterRevealedPassword()
            next()
            assertSelected(CertificateUnlockRetention.FIFTEEN_MINUTES)
        }
        rule.runOnIdle { assertEquals(cases.map { it.first }, submissions) }
    }

    @Test
    fun visibilityToggleHasAccessibleTargetAtDoubleScaleAndResetsOnLeavingLocked() {
        val active = reference("narrow")
        var state: CertificateUiState by mutableStateOf(locked(active))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                JuntaFirmaTheme { AppRoot(state = state) }
            }
        }
        val toggle = visibility().performScrollTo().assertIsDisplayed()
        toggle.assertTextContains("Mostrar contraseña")
        val bounds = toggle.getUnclippedBoundsInRoot()
        assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
        toggle.performClick().assertTextContains("Ocultar contraseña")
        toggle.performClick().assertTextContains("Mostrar contraseña")
        enterRevealedPassword()
        rule.runOnIdle { state = CertificateUiState.Unlocking(active, null) }
        rule.waitForIdle()
        visibility().assertDoesNotExist()
        rule.runOnIdle { state = locked(active) }
        visibility().performScrollTo().assertTextContains("Mostrar contraseña")
        rule.onNodeWithText("synthetic").assertDoesNotExist()
    }

    private fun next() {
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        visibility().assertDoesNotExist()
        rule.onNodeWithText("synthetic").assertDoesNotExist()
    }

    private fun enterRevealedPassword() {
        rule.onNodeWithContentDescription("Contraseña del certificado")
            .performScrollTo().performTextInput("synthetic")
        visibility().performScrollTo().performClick().assertTextContains("Ocultar contraseña")
    }

    private fun select(retention: CertificateUnlockRetention) {
        rule.onNodeWithTag("certificate-retention-${retention.name}").performScrollTo().performClick()
        assertSelected(retention)
    }

    private fun assertSelected(retention: CertificateUnlockRetention) {
        CertificateUnlockRetention.entries.forEach { option ->
            rule.onNodeWithTag("certificate-retention-${option.name}").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.Selected, option == retention),
            )
        }
    }

    private fun visibility() = rule.onNodeWithTag("certificate-password-visibility")

    private fun locked(reference: StoredCertificateReference) =
        CertificateUiState.Locked(reference, null, null)

    private fun reference(id: String) = StoredCertificateReference(
        Uri.parse("content://documents/$id"),
        "$id.p12",
        "application/x-pkcs12",
        4096,
        null,
    )
}
