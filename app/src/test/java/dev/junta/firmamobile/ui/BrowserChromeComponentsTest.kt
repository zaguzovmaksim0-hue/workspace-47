package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import dev.junta.firmamobile.testing.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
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
class BrowserChromeComponentsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h700dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun addressDecorationYieldsSpaceToTheHostWhenTheToolbarNarrows() {
        val width = mutableStateOf(280.dp)
        val host = "administracion.example"
        rule.setContent {
            JuntaFirmaTheme { BrowserAddressPill(host, Modifier.width(width.value).testTag("pill")) }
        }
        val pill = rule.onNodeWithTag("pill")
        val label = rule.onNodeWithTag(BROWSER_ADDRESS_LABEL_TAG)
        val wide = pill.getUnclippedBoundsInRoot()
        val shortLabel = label.assertTextEquals(host).getUnclippedBoundsInRoot()
        // The centered group includes the 17dp globe and 9dp gap to the left of the address.
        val left = shortLabel.left - wide.left
        val right = wide.right - shortLabel.right
        assertEquals(26f, (left - right).value, 1f)

        rule.runOnIdle { width.value = 80.dp }
        val narrow = pill.getUnclippedBoundsInRoot()
        val longLabel = label.assertIsDisplayed().assertTextEquals(host).getUnclippedBoundsInRoot()
        assertEquals(4.dp, longLabel.left - narrow.left)
        assertEquals(4.dp, narrow.right - longLabel.right)
    }

    @Test
    fun noticeBannerIsAnAssertiveLiveRegion() {
        rule.setContent {
            JuntaFirmaTheme {
                BrowserNoticeBanner(
                    message = "No se pudo cargar el portal.",
                    onRetry = {},
                )
            }
        }

        rule.onNodeWithTag(BROWSER_NOTICE_TAG)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Assertive,
                ),
            )
    }

    @Test
    fun noticeBannerSupportsPoliteLiveRegionForStatusUpdates() {
        rule.setContent {
            JuntaFirmaTheme {
                BrowserNoticeBanner(
                    message = "Se borraron los datos del sitio actual.",
                    onRetry = null,
                    liveRegionMode = LiveRegionMode.Polite,
                )
            }
        }

        rule.onNodeWithTag(BROWSER_NOTICE_TAG)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Polite,
                ),
            )
    }

    @Test
    fun chromeShowsOnlyRealActionsAndStyledStatusElements() {
        val events = mutableListOf<String>()
        rule.setContent {
            JuntaFirmaTheme {
                Column {
                    IndustrialBrowserTopBar(
                        host = "reg.redsara.es",
                        onBack = { events += "back" },
                        onHome = { events += "home" },
                        onReload = { events += "reload" },
                        onChangeCertificate = { events += "change" },
                        onLockCertificate = { events += "lock" },
                        onClearCurrentSiteRequested = { events += "clear-site" },
                        onClearSessionRequested = { events += "close-session" },
                        onDeleteAllBrowserDataRequested = { events += "clear-all" },
                    )
                    BrowserLoadingIndicator(visible = true)
                    BrowserNoticeBanner("No se pudo cargar el portal.", onRetry = { events += "retry" })
                    BrowserCertificateStrip("Persona de Prueba")
                }
            }
        }

        rule.onNodeWithText("Registro Electrónico General").assertDoesNotExist()
        rule.onNodeWithText("reg.redsara.es", substring = true).assertIsDisplayed()
        rule.onNodeWithTag(BROWSER_LOADING_TAG).assertIsDisplayed()
        rule.onNodeWithTag(BROWSER_NOTICE_TAG).assertIsDisplayed()
        rule.onNodeWithText("Certificado activo").assertIsDisplayed()
        rule.onNodeWithContentDescription("Reintentar").performClick()
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Cambiar certificado").assertIsDisplayed()
        rule.onNodeWithText("Bloquear certificado").assertIsDisplayed()
        rule.onNodeWithText("Borrar datos de este sitio").assertIsDisplayed()
        rule.onNodeWithText("Cerrar sesión").assertIsDisplayed()
        rule.onNodeWithText("Borrar todos los datos web").assertIsDisplayed()
        rule.onNodeWithText("Historial").assertDoesNotExist()
        rule.onNodeWithText("Ajustes").assertDoesNotExist()
        rule.onNodeWithText("Ayuda").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("retry"), events) }
    }

    @Test
    fun desktopSiteActionExposesCheckedStateAndToggles() {
        rule.setContent {
            JuntaFirmaTheme {
                val desktop = androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(false)
                }
                IndustrialBrowserTopBar(
                    host = "sede.example",
                    onBack = {}, onHome = {}, onReload = {},
                    onChangeCertificate = {}, onLockCertificate = {},
                    onClearCurrentSiteRequested = {}, onClearSessionRequested = {},
                    onDeleteAllBrowserDataRequested = {},
                    desktopSite = desktop.value,
                    onToggleDesktopSite = { desktop.value = !desktop.value },
                )
            }
        }
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithTag("browser-desktop-site").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ToggleableState, androidx.compose.ui.state.ToggleableState.Off,
            ),
        ).performClick()
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithTag("browser-desktop-site").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ToggleableState, androidx.compose.ui.state.ToggleableState.On,
            ),
        ).performClick()
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithTag("browser-desktop-site").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ToggleableState, androidx.compose.ui.state.ToggleableState.Off,
            ),
        )
    }
}
