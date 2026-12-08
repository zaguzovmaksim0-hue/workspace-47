package dev.junta.firmamobile.ui

import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.ClientCertPreferenceClearResult
import dev.junta.firmamobile.browser.SiteClearResult
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h700dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class BrowserBarsAndSavedKeyUiPropertyTest {
    @get:Rule val rule = createComposeRule()

    @Test fun labelBeginsWithTheActualSiteAndKeepsTheWholeAsciiHost() {
        val random = Random(50137)
        for (domain in listOf("centro.es", "centro.gal", "centro.co.uk", "centro.github.io")) {
            repeat(24) {
                val host = "${"sede.".repeat(random.nextInt(1, 8))}$domain"
                val address = "https://$host/documento?id=42"
                assertEquals("$domain · $host", BrowserAddressPresentation.hostOf(address, "n/d"))
            }
        }
        assertEquals("xn--bcher-kva.example", BrowserAddressPresentation.hostOf("https://bücher.example", "n/d"))
        for (raw in listOf("https://centro.es:99999/", "https://ab\u202Ecd.es/", "https://host%2ees/")) {
            assertEquals("n/d", BrowserAddressPresentation.hostOf(raw, "n/d"))
        }
    }

    @Test fun conventionalWwwKeepsTheExactCanonicalHostWithoutMaskingAnyNestedSubdomain() {
        for (domain in listOf("juntadeandalucia.es", "centro.co.uk", "centro.github.io")) {
            assertEquals("www.$domain", BrowserAddressPresentation.hostOf("HTTPS://WWW.$domain/register", "n/d"))
            val nested = "www.tramites.administracion.subdireccion.$domain"
            assertEquals("$domain · $nested", BrowserAddressPresentation.hostOf("https://$nested/", "n/d"))
        }
    }

    // Legacy text shadows report one unbroken, unellipsized line. Measure real text shaping instead.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun smallScreenAtDoubleFontScaleDrawsTheSiteBeforeItsLongSubdomain() {
        val host = "tramites.administracion.departamento.x.es"
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                JuntaFirmaTheme {
                    BrowserLayout(
                        certificateOwner = "", currentUrl = "https://$host/", trustLabel = "",
                        browserInsets = WindowInsets(0, 0, 0, 0), onBack = {}, onHome = {}, onReload = {},
                        onChangeCertificate = {}, onLockCertificate = {}, onClearCurrentSite = {},
                        onClearSession = {}, onDeleteAllBrowserData = {},
                    ) { Text("test") }
                }
            }
        }
        val layout = mutableListOf<TextLayoutResult>()
        val measure = rule.onNodeWithTag(BROWSER_ADDRESS_LABEL_TAG).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!
        rule.runOnIdle { assertTrue(measure(layout)) }
        val row = layout.single()
        val visibleEnd = row.getLineEnd(0, visibleEnd = true)
        val label = row.layoutInput.text.text
        assertEquals(2f, row.layoutInput.density.fontScale, 0f)
        assertTrue(label.startsWith("x.es · "))
        assertTrue(
            "Expected a clipped long host in ${row.size.width}px: visibleEnd=$visibleEnd", row.isLineEllipsized(0),
        )
        assertTrue("Site identity clipped: only $visibleEnd characters visible", visibleEnd >= "x.es".length)
        assertTrue("Unexpectedly rendered the entire long host", visibleEnd < label.length)
        for (index in "x.es".indices) {
            val bounds = row.getBoundingBox(index)
            assertTrue("Site glyph $index was clipped: $bounds", bounds.left >= 0f && bounds.right <= row.size.width)
            assertTrue("Site glyph $index has no rendered width: $bounds", bounds.width > 0f)
        }
    }

    @Test fun publicOpenDeliversTheDisplayedIdnDestinationOnlyOnce() {
        val opened = mutableListOf<URI>()
        rule.setContent { JuntaFirmaTheme { PublicWebOpenDialog({ opened += it }, {}) } }
        rule.onNodeWithTag("public-web-address").performTextReplacement("  bücher.example/cita  ")
        val confirm = click("public-web-open-confirm")
        rule.runOnUiThread { confirm(); confirm() }
        rule.runOnIdle { assertEquals(listOf(URI("https://xn--bcher-kva.example/cita")), opened) }
    }

    @Test fun dismissedDeletionDialogRejectsConfirmationAndFreshDialogDeliversOnce() {
        var deleted = 0
        var dismissed = 0
        val visible = mutableStateOf(true)
        rule.setContent {
            JuntaFirmaTheme {
                if (visible.value) savedCertificateKeyDeletionDialog({ deleted++ }, { dismissed++ })
            }
        }
        val firstConfirm = click("confirm-key-deletion")
        val cancel = click("cancel-key-deletion")
        rule.runOnUiThread { cancel(); firstConfirm(); cancel() }
        rule.runOnIdle { assertEquals(0, deleted); assertEquals(1, dismissed); visible.value = false }
        rule.waitForIdle()
        rule.runOnIdle { visible.value = true }
        val nextConfirm = click("confirm-key-deletion")
        rule.runOnUiThread { nextConfirm(); nextConfirm() }
        rule.runOnIdle { assertEquals(1, deleted); assertEquals(1, dismissed) }
    }

    @Test fun disposedDialogDecisionDoesNotDeliverEvenIfReplacementIsAlreadyVisible() {
        val generation = mutableStateOf<Int?>(1)
        val delivered = mutableListOf<Int>()
        val visibleDecisionCallbacks = mutableMapOf<Int, () -> Unit>()
        rule.setContent {
            val current = generation.value
            if (current != null) {
                val decision = rememberDialogDecision()
                SideEffect { visibleDecisionCallbacks[current] = { decision.deliver { delivered += current } } }
            }
        }
        rule.runOnIdle { generation.value = null }
        rule.waitForIdle()
        rule.runOnIdle { generation.value = 2 }
        rule.runOnIdle {
            val oldConfirm = visibleDecisionCallbacks.getValue(1)
            val newConfirm = visibleDecisionCallbacks.getValue(2)
            oldConfirm()
            assertTrue(delivered.isEmpty())
            newConfirm()
            newConfirm()
            oldConfirm()
            assertEquals(listOf(2), delivered)
        }
    }

    @Test fun savedUnlockIgnoresDoubleTapsButPermitsNewAttempts() {
        val random = Random(51297)
        var now = 0L
        val gate = SavedUnlockTapGate({ now }, intervalMillis = 300L)
        var last: Long? = null
        repeat(256) {
            now += random.nextLong(0, 500)
            val previous = last
            val expected = previous == null || now >= previous + 300L
            assertEquals(expected, gate.accept())
            if (expected) last = now
            assertFalse(gate.accept())
        }
        gate.close()
        now += 1_000L
        assertFalse(gate.accept())
    }

    @Test fun repeatedInstallationOnADetachedRootDoesNotQueueMoreAttachListeners() {
        val root = CountingView(ApplicationProvider.getApplicationContext())
        BrowserWindowInsetsPolicy.install(root)
        val once = root.listeners
        assertTrue(once > 0)
        repeat(37) { BrowserWindowInsetsPolicy.install(root) }
        assertEquals(once, root.listeners)
    }

    @Test fun latestPopupAndPageStatesControlOnlyTheirOwnPresentation() {
        val random = Random(54871)
        val owner = View(ApplicationProvider.getApplicationContext<Context>())
        repeat(128) {
            val popup = random.nextBoolean()
            setBrowserPopupOwnerVisibility(owner, popup)
            assertEquals(if (popup) View.INVISIBLE else View.VISIBLE, owner.visibility)
            val progress = random.nextInt(-8, 110)
            val loading = browserPageLoading(progress)
            val state = ClientCertPreferenceBarrierState.entries.random(random)
            val preparing = random.nextBoolean()
            assertEquals(progress in 0..99, loading)
            assertEquals(state == ClientCertPreferenceBarrierState.CLEARING || preparing || progress in 0..99,
                browserLoadingVisible(state, preparing, loading))
        }
    }

    @Test fun onlyLatestCleanupMayNotifyOrLeaveAndOnlyAfterLimitedSuccess() {
        val random = Random(56421)
        val lease = BrowserDataClearCompletionLease<Int>()
        repeat(128) { owner ->
            val old = lease.begin(owner)
            val current = lease.begin(owner + 1)
            assertFalse(lease.consume(old))
            if (random.nextBoolean()) lease.invalidate()
            val delivered = lease.consume(current)
            val events = mutableListOf<String>()
            val success = random.nextBoolean()
            val cleared = random.nextBoolean()
            if (delivered) {
                completeUnboundSessionClear(
                    if (success) SiteClearResult.WEB_STORAGE_CLEARED_COOKIE_CLEAR_UNAVAILABLE
                    else SiteClearResult.FAILED,
                    if (cleared) ClientCertPreferenceClearResult.CLEARED else ClientCertPreferenceClearResult.FAILED,
                    notify = { events += "notice" }, onPreferenceFailure = { events += "failure" },
                    onExitBrowser = { events += "exit" },
                )
            }
            val expected = when {
                !delivered -> emptyList()
                !cleared -> listOf("notice", "failure")
                success -> listOf("notice", "exit")
                else -> listOf("notice")
            }
            assertEquals(expected, events)
            assertFalse(lease.consume(current))
        }
    }

    private fun click(tag: String): () -> Boolean =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    private class CountingView(context: Context) : View(context) {
        var listeners = 0
        override fun addOnAttachStateChangeListener(listener: OnAttachStateChangeListener) {
            listeners++
            super.addOnAttachStateChangeListener(listener)
        }
    }
}
