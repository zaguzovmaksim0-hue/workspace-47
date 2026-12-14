package dev.junta.firmamobile.ui.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogDiscoveryEngine
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalCatalogScreen
import dev.junta.firmamobile.catalog.PortalCatalogUiState
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.AppRoot
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.assistant.AssistantScreen
import dev.junta.firmamobile.ui.assistant.Topic
import dev.junta.firmamobile.ui.certtools.CertificateHealthEntry
import dev.junta.firmamobile.ui.documents.DocumentFeedback
import dev.junta.firmamobile.ui.documents.DocumentsScreen
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Production content within real chrome, not a tall unconstrained preview. All data is synthetic. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w412dp-h915dp-port-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class FirmaPhoneJourneyTest {
    @get:Rule val rule = createComposeRule()

    private val summary = CertificateSummary(
        "Persona de prueba", "AC FNMT Usuarios", Instant.parse("2025-01-01T00:00:00Z"),
        Instant.parse("2034-08-26T12:00:00Z"),
    )
    private val reference = StoredCertificateReference(
        Uri.parse("content://test.invalid/synthetic"), "synthetic.p12", "application/x-pkcs12", 2048, summary,
    )
    private val locked = CertificateUiState.Locked(reference, summary, null)
    private var tab by mutableStateOf(FirmaTab.Home)
    private val journal = InMemoryOperationJournal()
    private lateinit var host: View

    @Test
    fun ordinaryPhoneShowsFiveReferenceStatesAndLockedSigningReturnsToAccess() {
        mount(1f, AppTheme.Light)
        node("home-step-Unlock").assertIsSelected()
        node("certificate-password-next").assertIsNotEnabled()
        capture("01-access")
        reachable("browse-without-certificate")
        capture("02-browse")
        node("browse-without-certificate").performClick()
        selected(FirmaTab.Portals)
        node("public-web-address").assertIsDisplayed()
        capture("03-portals")
        val field = node("public-web-address").performClick()
        field.performTextReplacement("vida")
        node("catalog-suggestion-0").assertTextContains("Vida laboral").performClick()
        field.assertTextContains("vida laboral")
        node("catalog-suggestions").assertDoesNotExist()
        capture("03-portals-vida")
        visit(FirmaTab.Documents)
        node("open-document-sign").assertIsDisplayed()
        capture("04-documents")
        visit(FirmaTab.Assistant)
        node("assistant-search").assertIsDisplayed()
        capture("05-assistant")
        visit(FirmaTab.Documents)
        reachable("open-document-sign")
        node("open-document-sign").performClick()
        selected(FirmaTab.Home)
        node("certificate-password-next").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "es-rES-w320dp-h600dp-port-mdpi")
    fun narrowPhoneWithDoubleTextKeepsLastActionsAboveDockAndImePreservesQuery() {
        mount(2f, AppTheme.Dark)
        reachable("browse-without-certificate")
        node("browse-without-certificate").performClick()
        selected(FirmaTab.Portals)
        visit(FirmaTab.Documents)
        for (tag in listOf("open-offline-verification", "v15-health-card", "open-verification-journal")) {
            reachable(tag)
        }
        reachable("dv-shelf-1")
        node("dv-shelf-1").performClick()
        reachable("dv-FIND")
        visit(FirmaTab.Assistant)
        for (topic in Topic.entries) reachable("assistant-topic-" + topic.name)
        val search = node("assistant-search").performScrollTo().performClick()
        search.performTextReplacement("paro")
        keyboard(210)
        node("shell-dock").assertDoesNotExist()
        search.assertTextContains("paro")
        keyboard(0)
        selected(FirmaTab.Assistant)
        search.assertTextContains("paro")
        reachable("assistant-parocalc")
        node("assistant-parocalc").performClick()
        node("assistant-next").assertIsNotEnabled()
    }

    private fun mount(scale: Float, theme: AppTheme) {
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                data.value = transform(data.value)
                return data.value
            }
        }
        val preferences = AppAppearancePreferences(store)
        runBlocking {
            preferences.setReduceMotion(true)
            preferences.setTheme(theme)
        }
        val slots = FirmaShellSlots(certificateHealth = { CertificateHealthEntry(it, compact = true) })
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val repository = PortalCatalogRepository(
            BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
        )
        val engine = CatalogDiscoveryEngine(checkNotNull(repository.intentIndex(resources)))
        var query by mutableStateOf("")
        val catalog by derivedStateOf {
            val view = engine.render(PortalCatalogQuery(searchText = query))
            PortalCatalogUiState(query, sections = view.sections, intent = view.intent)
        }
        rule.setContent {
            host = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                FirmaShell(FirmaShellState(locked, tab, false, false), { tab = it }, preferences, slots) {
                    check(LocalReduceMotion.current)
                    content(catalog) { query = it }
                }
            }
        }
        selected(FirmaTab.Home)
        val targets = FirmaTab.entries.map {
            node("shell-tab-" + it.name).assertIsDisplayed().assertHasClickAction()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        }
        targets.zipWithNext().forEach { (one, two) ->
            assertTrue("Dock actions overlap: $one / $two", one.right <= two.left)
        }
    }

    @Composable
    private fun content(catalog: PortalCatalogUiState, search: (String) -> Unit) {
        when (tab) {
            FirmaTab.Home -> AppRoot(
                locked, onUnlock = { _, _ -> error("Unexpected unlock") },
                onRestoreSavedUnlock = { error("Unexpected restore") }, onContinue = { tab = FirmaTab.Portals },
            )
            FirmaTab.Portals -> PortalCatalogScreen(
                catalog, search, {}, {}, {}, {}, {}, {}, { error("Unexpected portal") }, {}, {},
                onOpenPublicWeb = { error("Unexpected site") },
            )
            FirmaTab.Documents -> DocumentsScreen(
                false, journal, DocumentFeedback(LocalReduceMotion.current) { error("Unexpected signature") },
                { CertificateHealthEntry(locked) }, { tab = FirmaTab.Home },
            )
            FirmaTab.Assistant -> AssistantScreen(onOpenPortal = { error("Unexpected portal") })
        }
    }

    private fun keyboard(bottom: Int) {
        rule.runOnIdle {
            val type = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder()
                .setInsets(type, Insets.of(0, 0, 0, bottom))
                .setVisible(type, bottom > 0)
                .build()
            ViewCompat.dispatchApplyWindowInsets(host, insets)
        }
        rule.waitForIdle()
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)

    private fun visit(target: FirmaTab) {
        node("shell-tab-" + target.name).performClick()
        selected(target)
    }

    private fun selected(target: FirmaTab) {
        rule.runOnIdle { assertEquals(target, tab) }
        node("shell-tab-" + target.name).assertIsDisplayed().assertIsSelected()
    }

    private fun reachable(tag: String) {
        val item = node(tag).performScrollTo().assertIsDisplayed().assertHasClickAction()
        val hit = item.fetchSemanticsNode().boundsInRoot
        val dock = node("shell-dock").fetchSemanticsNode().boundsInRoot
        val header = node("shell-settings").fetchSemanticsNode().boundsInRoot
        val minimum = rule.runOnIdle { 48 * host.resources.displayMetrics.density }
        assertTrue("$tag clipped to $hit", hit.width >= minimum && hit.height >= minimum)
        assertTrue("$tag behind shell: $hit", hit.top >= header.bottom && hit.bottom <= dock.top)
    }

    private fun capture(name: String) {
        rule.runOnIdle {
            val image = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
            try {
                host.draw(Canvas(image))
                val file = File("build/test-results/firma-phone", "$name.png")
                file.parentFile.mkdirs()
                file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                image.recycle()
            }
        }
    }
}
