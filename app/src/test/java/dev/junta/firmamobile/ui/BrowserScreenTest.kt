package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import dev.junta.firmamobile.testing.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.NavigationBlockReason
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.HttpMethod
import dev.junta.firmamobile.profile.ProfileId
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class BrowserScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun genericTransportOwnsBothHooksAndCleansUpPartialAttachment() {
        val events = mutableListOf<String>()
        val relay = { events += "relay-attached"; AutoCloseable { events += "relay-closed" } }
        val frame = { events += "frame-attached"; AutoCloseable { events += "frame-closed" } }
        val transport = checkNotNull(attachNormalNativeTransport(relay, frame))
        assertEquals(listOf("relay-attached", "frame-attached"), events)
        transport.close()
        assertEquals(listOf("relay-attached", "frame-attached", "frame-closed", "relay-closed"), events)
        events.clear()
        assertEquals(null, attachNormalNativeTransport(relay) { error("frame unavailable") })
        assertEquals(listOf("relay-attached", "relay-closed"), events)
    }

    @Test
    fun confirmedClientAuthDispatchPreservesInPlaceAndDedicatedBoundaries() {
        val veaPolicy = checkNotNull(
            BuiltInSiteProfiles.qaRegistry
                .profile(ProfileId("junta-andalucia-vea-peg"))
                ?.clientAuthPolicy,
        )
        val carneJovenPolicy = checkNotNull(
            BuiltInSiteProfiles.qaRegistry
                .profile(ProfileId("carne-joven-andalucia"))
                ?.clientAuthPolicy,
        )
        val aeatPolicy = checkNotNull(
            BuiltInSiteProfiles.qaRegistry
                .profile(ProfileId("aeat-mis-datos-censales"))
                ?.clientAuthPolicy,
        )

        fun route(policy: dev.junta.firmamobile.profile.ClientAuthPolicy): List<String> {
            val events = mutableListOf<String>()
            dispatchConfirmedClientAuthPreparation(
                policy = policy,
                beginInPlace = { events += "in-place" },
                beginDedicated = { events += "dedicated" },
            )
            return events
        }

        assertEquals(listOf("in-place"), route(veaPolicy))
        assertEquals(listOf("dedicated"), route(veaPolicy.copy(requestMethod = HttpMethod.POST)))
        assertEquals(listOf("in-place"), route(carneJovenPolicy))
        assertEquals(listOf("dedicated"), route(aeatPolicy))
    }

    @Test
    fun freshBrowserSessionPreparationIsScopedToJuntaSharedClientAuth() {
        fun profile(id: String) = BuiltInSiteProfiles.qaRegistry.profile(ProfileId(id))

        assertTrue(requiresFreshJuntaBrowserSession(profile("carne-joven-andalucia")))
        assertTrue(requiresFreshJuntaBrowserSession(profile("junta-andalucia-vea-peg")))
        assertTrue(!requiresFreshJuntaBrowserSession(profile("aeat-mis-datos-censales")))
        assertTrue(!requiresFreshJuntaBrowserSession(profile("junta-andalucia")))
    }

    @Test
    fun webMessageBridgeIsRequiredOnlyForProfilesWithNativeSigningCapabilities() {
        fun profile(id: String) = BuiltInSiteProfiles.catalog.profiles.single {
            it.profileId == ProfileId(id)
        }

        assertTrue(profileRequiresWebMessageBridge(profile("junta-andalucia")))
        assertTrue(profileRequiresWebMessageBridge(profile("reg-age-redsara")))
        assertTrue(profileRequiresWebMessageBridge(profile("isciii-certificate-selection")))
        assertTrue(profileRequiresWebMessageBridge(profile("diputacion-valencia-sede")))
        assertTrue(profileRequiresWebMessageBridge(profile("unizar-tramitador")))
        assertTrue(profileRequiresWebMessageBridge(profile("diputacion-huesca-portal")))
        assertTrue(profileRequiresWebMessageBridge(profile("diputacion-burgos-portal")))
        assertTrue(profileRequiresWebMessageBridge(profile("euskadi-sede-electronica")))
        assertTrue(!profileRequiresWebMessageBridge(profile("carne-joven-andalucia")))
    }

    @Test
    fun browserNoticeLiveRegionSeverityMatchesDisplayedNoticePrecedence() {
        fun mode(
            compatibilityError: Boolean = false,
            blockedReason: NavigationBlockReason? = null,
            browserError: BrowserErrorCode? = null,
            clientCertPreferenceState: ClientCertPreferenceBarrierState =
                ClientCertPreferenceBarrierState.IDLE,
            globalClearResult: Boolean? = null,
        ) = browserNoticeLiveRegionMode(
            compatibilityError = compatibilityError,
            blockedReason = blockedReason,
            browserError = browserError,
            clientCertPreferenceState = clientCertPreferenceState,
            globalClearResult = globalClearResult,
        )

        assertEquals(
            LiveRegionMode.Polite,
            mode(clientCertPreferenceState = ClientCertPreferenceBarrierState.CLEARING),
        )
        assertEquals(LiveRegionMode.Polite, mode(globalClearResult = true))

        assertEquals(
            LiveRegionMode.Assertive,
            mode(clientCertPreferenceState = ClientCertPreferenceBarrierState.FAILED),
        )
        assertEquals(
            LiveRegionMode.Assertive,
            mode(compatibilityError = true, globalClearResult = true),
        )
        assertEquals(
            LiveRegionMode.Assertive,
            mode(browserError = BrowserErrorCode.NETWORK_ERROR, globalClearResult = true),
        )
        assertEquals(
            LiveRegionMode.Assertive,
            mode(
                blockedReason = NavigationBlockReason.CROSS_PROFILE_NAVIGATION,
                globalClearResult = true,
            ),
        )
        assertEquals(LiveRegionMode.Assertive, mode(globalClearResult = false))
        assertEquals(LiveRegionMode.Assertive, mode())
    }

    @Test
    fun browserChromeExposesNavigationCertificateAndConfirmedSessionActions() {
        val events = mutableListOf<String>()
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    certificateOwner = "Persona de Prueba",
                    onBack = { events += "back" },
                    onHome = { events += "home" },
                    onReload = { events += "reload" },
                    onChangeCertificate = { events += "change" },
                    onLockCertificate = { events += "lock" },
                    onClearCurrentSite = { events += "clear-site" },
                    onClearSession = { events += "close-session" },
                    onDeleteAllBrowserData = { events += "clear-all" },
                ) {
                    Text("contenido-web")
                }
            }
        }

        rule.onNodeWithText("Junta de Andalucía").assertDoesNotExist()
        rule.onNodeWithText("www.juntadeandalucia.es", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Certificado activo").assertIsDisplayed()
        rule.onNodeWithText("Persona de Prueba").assertIsDisplayed()
        rule.onNodeWithText("contenido-web").assertIsDisplayed()

        rule.onNodeWithContentDescription("Atrás").performClick()
        rule.onNodeWithContentDescription("Inicio de la aplicación").performClick()
        rule.onNodeWithContentDescription("Recargar").performClick()
        rule.runOnIdle { check(events == listOf("back", "home", "reload")) }

        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Cambiar certificado").performClick()
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Bloquear certificado").performClick()
        rule.runOnIdle { check(events.takeLast(2) == listOf("change", "lock")) }

        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Borrar datos de este sitio").performClick()
        rule.onNodeWithText("Borrar datos de este sitio").assertIsDisplayed()
        rule.runOnIdle { check("clear-site" !in events) }
        rule.onNodeWithText("Borrar este sitio").performClick()
        rule.runOnIdle { check(events.last() == "clear-site") }

        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Cerrar sesión").performClick()
        rule.onNodeWithText("Cerrar sesión del certificado").assertIsDisplayed()
        rule.runOnIdle { check("close-session" !in events) }
        rule.onNodeWithText("Cerrar sesión", useUnmergedTree = true).performClick()
        rule.runOnIdle { check(events.last() == "close-session") }

        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Borrar todos los datos web").performClick()
        rule.onNodeWithText("Borrar todos los datos web").assertIsDisplayed()
        rule.onNodeWithText(
            "Se intentarán borrar los datos que los portales hayan guardado en esta aplicación, incluidas las cookies.",
        ).assertIsDisplayed()
        rule.runOnIdle { check("clear-all" !in events) }
        rule.onNodeWithText("Borrar todo").performClick()
        rule.runOnIdle { check(events.last() == "clear-all") }
    }

    @Test
    fun siteInformationIsHiddenUntilMenuRequestAndCanReopenWithoutNavigation() {
        val url = mutableStateOf("https://public.example/start")
        val events = mutableListOf<String>()
        val originOnly = mutableStateOf(true)
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    certificateOwner = "Persona de Prueba",
                    currentUrl = url.value,
                    clearCurrentOriginOnly = originOnly.value,
                    browserInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                    onBack = { events += "back" }, onHome = { events += "home" },
                    onReload = { events += "reload" }, onChangeCertificate = {},
                    onLockCertificate = {}, onClearCurrentSite = {}, onClearSession = {},
                    onDeleteAllBrowserData = {},
                ) { Text("contenido-web") }
            }
        }
        rule.onNodeWithTag("public-browsing-notice").assertDoesNotExist()
        rule.onNodeWithTag("webauthn-status").assertDoesNotExist()
        rule.onNodeWithTag(BROWSER_TOOLBAR_TAG).assertHeightIsEqualTo(56.dp)
        for (originOnlyScope in listOf(true, false)) {
            rule.runOnIdle { originOnly.value = originOnlyScope }
            rule.onNodeWithContentDescription("Más opciones").performClick()
            rule.onNodeWithText("Información del sitio").performClick()
            rule.onNodeWithTag("browser-site-information").assertIsDisplayed()
            rule.onNodeWithTag("public-browsing-notice").assertIsDisplayed()
            rule.onNodeWithText("Certificado y firma").assertIsDisplayed()
            rule.onNodeWithTag(BROWSER_PROFILE_TITLE_TAG).assertTextEquals("public.example")
            rule.onNodeWithTag("webauthn-status").assertDoesNotExist()
            rule.onNodeWithTag("browser-site-information-close").performClick()
            rule.onNodeWithTag("browser-site-information").assertDoesNotExist()
            rule.onNodeWithText("contenido-web").assertIsDisplayed()
        }
        rule.runOnIdle { assertTrue(events.isEmpty()) }
        rule.onNodeWithContentDescription("Más opciones").performClick()
        rule.onNodeWithText("Información del sitio").performClick()
        rule.runOnIdle { url.value = "https://other.example/" }
        rule.onNodeWithTag("browser-site-information").assertDoesNotExist()
        rule.onNodeWithText("other.example").assertIsDisplayed()
    }

    @Test
    fun longAddressUsesOneLineReadOnlyHost() {
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    currentUrl = LONG_URL,
                    certificateOwner = "Persona de Prueba",
                    browserInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                    onBack = {},
                    onHome = {},
                    onReload = {},
                    onChangeCertificate = {},
                    onLockCertificate = {},
                    onClearCurrentSite = {},
                    onClearSession = {},
                    onDeleteAllBrowserData = {},
                ) { modifier ->
                    Text(
                        text = "contenido-web",
                        modifier = modifier.testTag(BROWSER_CONTENT_TAG),
                    )
                }
            }
        }

        rule.onNodeWithText("www.juntadeandalucia.es", substring = true).assertIsDisplayed()
        rule.onNodeWithText(LONG_URL).assertDoesNotExist()
        rule.onNodeWithTag(BROWSER_TOOLBAR_TAG).assertHeightIsEqualTo(56.dp)

        rule.onNodeWithText(LONG_URL).assertDoesNotExist()
        rule.onNodeWithTag("browser_address_field").assertDoesNotExist()
        rule.onNodeWithTag(BROWSER_TOOLBAR_TAG).assertHeightIsEqualTo(56.dp)
    }

    @Test
    fun browserBottomChromeReservesInjectedNavigationInset() {
        val inset = mutableStateOf(96.dp)
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    currentUrl = LONG_URL,
                    certificateOwner = "Persona de Prueba",
                    browserInsets = WindowInsets(bottom = inset.value),
                    onBack = {},
                    onHome = {},
                    onReload = {},
                    onChangeCertificate = {},
                    onLockCertificate = {},
                    onClearCurrentSite = {},
                    onClearSession = {},
                    onDeleteAllBrowserData = {},
                ) { modifier ->
                    Text(
                        text = "contenido-web",
                        modifier = modifier.testTag(BROWSER_CONTENT_TAG),
                    )
                }
            }
        }

        rule.onNodeWithTag(BROWSER_BOTTOM_BAR_TAG).assertHeightIsAtLeast(96.dp)
        rule.onNodeWithTag(BROWSER_CONTENT_TAG).assertIsDisplayed()
        val contentBounds = rule.onNodeWithTag(BROWSER_CONTENT_TAG)
            .fetchSemanticsNode().boundsInRoot
        val bottomBarBounds = rule.onNodeWithTag(BROWSER_BOTTOM_BAR_TAG)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(contentBounds.bottom <= bottomBarBounds.top)
        val bar = rule.onNodeWithTag(BROWSER_BOTTOM_BAR_TAG)
        rule.runOnIdle { inset.value = 0.dp }
        val height = bar.assertHasClickAction().fetchSemanticsNode().size.height
        for (amount in listOf(16, 32, 48, 96)) {
            rule.runOnIdle { inset.value = amount.dp }
            val node = bar.assertHasClickAction().fetchSemanticsNode()
            assertEquals(height + with(node.layoutInfo.density) { amount.dp.roundToPx() }, node.size.height)
            assertEquals(bottomBarBounds.bottom, node.boundsInRoot.bottom)
            assertTrue(rule.onNodeWithTag(BROWSER_CONTENT_TAG).fetchSemanticsNode().boundsInRoot.bottom <=
                node.boundsInRoot.top)
        }
    }

    @Test
    fun safeTopInsetIsAddedOnceAndEditingDoesNotChangeChromeHeight() {
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    currentUrl = LONG_URL,
                    certificateOwner = "Persona de Prueba",
                    browserInsets = WindowInsets(top = 24.dp),
                    onBack = {},
                    onHome = {},
                    onReload = {},
                    onChangeCertificate = {},
                    onLockCertificate = {},
                    onClearCurrentSite = {},
                    onClearSession = {},
                    onDeleteAllBrowserData = {},
                ) { modifier ->
                    Text("contenido-web", modifier.testTag(BROWSER_CONTENT_TAG))
                }
            }
        }

        rule.onNodeWithTag(BROWSER_TOOLBAR_TAG).assertHeightIsEqualTo(80.dp)
        rule.onNodeWithTag(BROWSER_TOOLBAR_TAG).assertHeightIsEqualTo(80.dp)
    }

    @Test
    fun toolbarIdentityCannotOpenManualUrlEditor() {
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    currentUrl = LONG_URL,
                    certificateOwner = "Persona de Prueba",
                    browserInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                    onBack = {},
                    onHome = {},
                    onReload = {},
                    onChangeCertificate = {},
                    onLockCertificate = {},
                    onClearCurrentSite = {},
                    onClearSession = {},
                    onDeleteAllBrowserData = {},
                ) { modifier ->
                    Text("contenido-web", modifier.testTag(BROWSER_CONTENT_TAG))
                }
            }
        }

        rule.onNodeWithTag("browser_address_field").assertDoesNotExist()
        rule.onNodeWithContentDescription("Inicio de la aplicación").performClick()

        rule.onNodeWithTag("browser_address_field").assertDoesNotExist()
        rule.onNodeWithText("www.juntadeandalucia.es", substring = true).assertIsDisplayed()
    }

    @Test
    fun pageLifecycleUpdatesTheReadOnlyHost() {
        val currentUrl = mutableStateOf(LONG_URL)
        rule.setContent {
            JuntaFirmaTheme {
                BrowserLayout(
                    currentUrl = currentUrl.value,
                    certificateOwner = "Persona de Prueba",
                    browserInsets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp),
                    onBack = {},
                    onHome = {},
                    onReload = {},
                    onChangeCertificate = {},
                    onLockCertificate = {},
                    onClearCurrentSite = {},
                    onClearSession = {},
                    onDeleteAllBrowserData = {},
                ) { modifier ->
                    Text("contenido-web", modifier.testTag(BROWSER_CONTENT_TAG))
                }
            }
        }

        rule.runOnIdle { currentUrl.value = REDIRECT_URL }

        rule.onNodeWithText("ssoweb.juntadeandalucia.es", substring = true).assertIsDisplayed()
        rule.onNodeWithText(REDIRECT_URL).assertDoesNotExist()
    }

    private companion object {
        const val LONG_URL =
            "https://www.juntadeandalucia.es/empleoformacionytrabajoautonomo/" +
                "ovorion/auth/signInAutcertjs?redacted=not-logged#fragment"
        const val REDIRECT_URL = "https://ssoweb.juntadeandalucia.es/redirected"
    }
}
