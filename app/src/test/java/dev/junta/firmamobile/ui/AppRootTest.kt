package dev.junta.firmamobile.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import dev.junta.firmamobile.testing.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import android.net.Uri
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateRestoreFailure
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class AppRootTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun savedUnlockRecoveryNoteIsNeutralAndNotShownBeforeExplicitAttempt() {
        val state = mutableStateOf(CertificateUiState.Locked(reference(), null, null))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme { AppRoot(state = state.value, onRestoreSavedUnlock = {}) }
            }
        }
        rule.onNodeWithTag("saved-unlock-recovery-note").assertDoesNotExist()
        for (failure in CertificateRestoreFailure.entries) {
            rule.runOnIdle { state.value = state.value.copy(restoreFailure = failure) }
            rule.onNodeWithTag("saved-unlock-recovery-note").performScrollTo()
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        }
        rule.runOnIdle { state.value = state.value.copy(restoreFailure = null) }
        rule.onNodeWithTag("saved-unlock-recovery-note").assertDoesNotExist()
    }

    @Test
    fun legalInformationCanBeOpenedAndClosedWithoutCertificate() {
        rule.setContent { JuntaFirmaTheme { AppRoot() } }
        rule.onNodeWithTag("open-legal-information").performScrollTo().performClick()
        rule.onNodeWithText("Privacidad").assertIsDisplayed()
        rule.onNodeWithText("Licencias y componentes").assertIsDisplayed()
        rule.onNodeWithContentDescription("Cerrar").performClick()
        rule.onNodeWithTag("legal-information-dialog").assertDoesNotExist()
    }

    @Test
    fun browsingDoesNotRequireImportingOrUnlockingACertificate() {
        var continued = false
        var selected = false
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.NoCertificate(),
                    onSelectCertificate = { selected = true },
                    onContinue = { continued = true },
                )
            }
        }
        rule.onNodeWithTag("browse-without-certificate").performScrollTo().performClick()
        rule.runOnIdle { check(continued); check(!selected) }
    }

    @Test
    fun noCertificateInvokesSafSelection() {
        var selected = false
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.NoCertificate(),
                    onSelectCertificate = { selected = true },
                )
            }
        }

        rule.onNodeWithText("Seleccionar certificado").performScrollTo().performClick()
        rule.runOnIdle { check(selected) }
    }

    @Test
    fun firstRunUsesReferenceStructureAndCurrentCertificateStatus() {
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(state = CertificateUiState.NoCertificate())
            }
        }

        rule.onNodeWithTag("jfm-home-background").assertExists()
        rule.onNodeWithTag("jfm-brand-title").assertExists()
        rule.onNodeWithTag("jfm-certificate-card").assertExists()
        rule.onNodeWithTag("jfm-home-navigation").assertDoesNotExist()
        rule.onNodeWithText("Firma Mobile").assertIsDisplayed()
        rule.onNodeWithText("sin certificado")
            .assertIsDisplayed()
        rule.onNodeWithText(
            "La selección de certificados estará disponible en la fase 2.",
        ).assertDoesNotExist()
        rule.onNodeWithText("Inicio").assertDoesNotExist()
        rule.onNodeWithText("Historial").assertDoesNotExist()
        rule.onNodeWithText("Ajustes").assertDoesNotExist()
        rule.onNodeWithText("Ayuda").assertDoesNotExist()
    }

    @Test
    fun lockedCertificateConsumesPasswordWithoutExposingText() {
        var submitted: CharArray? = null
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.Locked(reference(), null, null),
                    onUnlock = { password, _ -> submitted = password.copyOf() },
                )
            }
        }

        rule.onNodeWithContentDescription("Contraseña del certificado")
            .performScrollTo()
            .performTextInput("secret-canary")
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        rule.runOnIdle { check(submitted == null) }
        rule.onNodeWithContentDescription("Contraseña del certificado").assertDoesNotExist()
        rule.onNodeWithText("Desbloquear certificado")
            .performScrollTo()
            .performClick()

        rule.runOnIdle {
            check(submitted.contentEquals("secret-canary".toCharArray()))
        }
        rule.onNodeWithText("secret-canary").assertDoesNotExist()
    }

    @Test
    fun retentionDefaultsToFifteenMinutesAndSubmitsChosenHourWithPassword() {
        var chosen: dev.junta.firmamobile.certificate.CertificateUnlockRetention? = null
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.Locked(reference(), null, null),
                    onUnlock = { password, retention -> password.fill('\u0000'); chosen = retention },
                )
            }
        }
        rule.onNodeWithTag("certificate-retention-menu").assertDoesNotExist()
        rule.onNodeWithContentDescription("Contraseña del certificado").performScrollTo().performTextInput("synthetic")
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        rule.runOnIdle { check(chosen == null) }
        rule.onNodeWithText("Plazo de desbloqueo: 15 minutos").assertExists()
        rule.onNodeWithTag("certificate-retention-menu").performScrollTo().performClick()
        rule.onNodeWithTag("certificate-retention-ONE_HOUR").performClick()
        rule.onNodeWithText("Plazo de desbloqueo: 1 hora").assertExists()
        rule.onNodeWithText("Desbloquear certificado").performScrollTo().performClick()
        rule.runOnIdle { check(chosen == dev.junta.firmamobile.certificate.CertificateUnlockRetention.ONE_HOUR) }
    }

    @Test
    fun certificateErrorIsAnAssertiveLiveRegion() {
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.Locked(
                        reference(),
                        null,
                        CertificateUiError.PASSWORD_INVALID_OR_FILE,
                    ),
                )
            }
        }

        rule.onNodeWithText(
            "La contraseña no es correcta o el archivo del certificado no es válido.",
        ).assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.LiveRegion,
                LiveRegionMode.Assertive,
            ),
        )
    }

    @Test
    fun unlockedCertificateShowsSafeSummaryAndActions() {
        val summary = summary()
        var locked = false
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.Unlocked(reference(summary), summary),
                    onLock = { locked = true },
                )
            }
        }

        rule.onNodeWithText("listo")
            .assertIsDisplayed()
        rule.onNodeWithText("Persona de Prueba", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        rule.onNodeWithText("CA de Prueba", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        rule.onNodeWithTag("home-open-portals").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Elegir otro").assertDoesNotExist()
        rule.onNodeWithText("Bloquear certificado").assertDoesNotExist()
        rule.onNodeWithContentDescription("Opciones del certificado").performScrollTo().performClick()
        rule.onNodeWithText("Elegir otro").assertIsDisplayed()
        rule.onNodeWithText("Olvidar certificado").assertIsDisplayed()
        rule.onNodeWithText("Bloquear certificado").assertIsDisplayed().performClick()
        rule.runOnIdle { check(locked) }
        rule.onNodeWithText("Bloquear certificado").assertDoesNotExist()
        rule.onNodeWithText("Olvidar certificado").assertDoesNotExist()
    }

    @Test
    fun ejectKeyExposesAccessibleClickAction() {
        var selected = false
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.Locked(reference(), null, null),
                    onSelectCertificate = { selected = true },
                )
            }
        }
        val label = org.robolectric.RuntimeEnvironment.getApplication()
            .getString(dev.junta.firmamobile.R.string.home_eject_description)
        rule.onNodeWithContentDescription(label).performScrollTo().assertHasClickAction().performClick()
        rule.runOnIdle { check(selected) }
    }

    @Test
    fun visibleClockChecksOnlyTheDisplayedUnlockedSelection() {
        val summary = summary()
        val visible = CertificateUiState.Unlocked(reference(summary), summary)
        val state = mutableStateOf<CertificateUiState>(visible)
        var refreshed = 0
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = state.value,
                    onRefreshVisibleUnlock = {
                        check(it === visible)
                        refreshed++
                        state.value = CertificateUiState.Locked(it.reference, it.summary, null)
                    },
                )
            }
        }
        rule.onNodeWithText("listo").assertDoesNotExist()
        rule.runOnIdle { check(refreshed == 1) }
    }

    @Test
    fun expiredUnlockedCertificateKeepsSessionStatusSeparateFromValidity() {
        val summary = summary().copy(
            validFrom = Instant.EPOCH,
            validUntil = Instant.EPOCH.plusSeconds(1),
        )
        rule.setContent {
            JuntaFirmaTheme { AppRoot(state = CertificateUiState.Unlocked(reference(summary), summary)) }
        }
        rule.onNodeWithText("listo").assertIsDisplayed()
        rule.onNodeWithTag("certificate-validity-status").assertTextContains("Certificado caducado")
        rule.onNodeWithContentDescription("Certificado caducado", substring = true).assertExists()
        rule.onNodeWithTag("certificate-expiration-notice")
            .assertTextContains("Tu certificado ha caducado")
        rule.onNodeWithTag("home-open-portals").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun injectedVerificationJournalIsPreservedAcrossHomeJournalReopening() {
        val journal = InMemoryOperationJournal().apply {
            append(OperationKind.VERIFY, LocalOutcome.COMPLETED, Instant.EPOCH)
        }
        rule.setContent {
            JuntaFirmaTheme { AppRoot(verificationJournal = journal) }
        }
        rule.onNodeWithTag("open-verification-journal").performScrollTo().assertHasClickAction().performClick()
        rule.onNodeWithTag("verification-journal-row-1").performScrollTo().assertExists()
        rule.onNodeWithTag("verification-journal-close").performClick()
        rule.runOnIdle {
            journal.append(OperationKind.VERIFY, LocalOutcome.FAILED, Instant.EPOCH.plusSeconds(1))
        }
        rule.onNodeWithTag("open-verification-journal").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-row-2").performScrollTo().assertExists()
        rule.onNodeWithTag("verification-journal-clear").performScrollTo().performClick()
        rule.onNodeWithTag("verification-journal-clear-confirm").performScrollTo().performClick()
        rule.runOnIdle { check(journal.snapshot().entries.isEmpty()) }
    }

    @Test
    fun lockedCertificateOffersChangeAndForgetFromTheOptionsMenu() {
        var selected = false
        var forgotten = false
        rule.setContent {
            JuntaFirmaTheme {
                AppRoot(
                    state = CertificateUiState.Locked(reference(), null, null),
                    onSelectCertificate = { selected = true },
                    onForget = { forgotten = true },
                )
            }
        }

        rule.onNodeWithText("Elegir otro").assertDoesNotExist()
        rule.onNodeWithContentDescription("Opciones del certificado").performScrollTo().performClick()
        rule.onNodeWithText("Bloquear certificado").assertDoesNotExist()
        rule.onNodeWithText("Elegir otro").assertIsDisplayed().performClick()
        rule.runOnIdle { check(selected && !forgotten) }
        rule.onNodeWithContentDescription("Opciones del certificado").performClick()
        rule.onNodeWithText("Olvidar certificado").assertIsDisplayed().performClick()
        rule.runOnIdle { check(forgotten) }
    }

    private fun reference(summary: CertificateSummary? = null) = StoredCertificateReference(
        Uri.parse("content://documents/synthetic"),
        "synthetic.p12",
        "application/x-pkcs12",
        4096,
        summary,
    )

    private fun summary() = CertificateSummary(
        ownerName = "Persona de Prueba",
        issuerName = "CA de Prueba",
        validFrom = Instant.parse("2030-01-01T00:00:00Z"),
        validUntil = Instant.parse("2031-01-01T00:00:00Z"),
    )

    private fun CharArray?.contentEquals(other: CharArray): Boolean =
        this != null && java.util.Arrays.equals(this, other)
}
