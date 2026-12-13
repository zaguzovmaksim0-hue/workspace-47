package dev.junta.firmamobile.ui.shell

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateUnlockRetention
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.AppRoot
import dev.junta.firmamobile.ui.CertificateUiState
import dev.junta.firmamobile.ui.certtools.CertificateHealthEntry
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
@Config(sdk = [35], qualifiers = "es-rES-w390dp-h844dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class FirmaShellTest {
    @get:Rule val rule = createComposeRule()
    private val store = MemoryStore()
    private val appearance = AppAppearancePreferences(store)

    @Test
    fun theShellOwnsExactlyFourTabsAndHidesChromeForAnOpenPortal() {
        var tab by mutableStateOf(FirmaTab.Home)
        var browser by mutableStateOf(false)
        val state = CertificateUiState.NoCertificate()
        rule.setContent {
            FirmaShell(FirmaShellState(state, tab, browser, false), { tab = it }, appearance) {
                if (tab == FirmaTab.Home) AppRoot(state) else Text(tab.name)
            }
        }
        rule.onNodeWithTag("home-step-File").assertIsSelected()
        rule.onNodeWithTag("open-legal-information").assertDoesNotExist()
        rule.onNodeWithTag("open-verification-journal").assertDoesNotExist()
        for (item in FirmaTab.entries) {
            val node = rule.onNodeWithTag("shell-tab-" + item.name)
            node.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
            node.assertIsSelected()
            rule.runOnIdle { assertEquals(item, tab) }
        }
        rule.runOnIdle { browser = true }
        rule.onNodeWithTag("shell-dock").assertDoesNotExist()
        rule.onNodeWithTag("shell-settings").assertDoesNotExist()
        rule.onNodeWithText("Assistant").assertIsDisplayed()
        rule.runOnIdle { browser = false }
        rule.onNodeWithTag("shell-tab-Assistant").assertIsSelected()
    }

    @Test
    fun languageIsBlockedEvenWhenOperationStartsAfterOpeningTheSheet() {
        var busy by mutableStateOf(false)
        val state = CertificateUiState.NoCertificate()
        rule.setContent {
            FirmaShell(FirmaShellState(state, FirmaTab.Home, false, busy), {}, appearance) { AppRoot(state) }
        }
        rule.onNodeWithTag("shell-language").performClick()
        rule.onNodeWithText("ES · Español").assertIsSelected()
        rule.runOnIdle { busy = true }
        listOf("ES · Español", "EN · English", "CA · Català", "GL · Galego", "EU · Euskara").forEach {
            rule.onNodeWithText(it).assertIsNotEnabled()
        }
    }

    @Test
    fun aFinishedLeaseOnAnotherTabIsReconciledWithItsOwner() {
        val expiry = Instant.parse("2026-06-04T16:00:00Z")
        val summary = CertificateSummary("Persona", "Prueba", expiry.minusSeconds(60), expiry.plusSeconds(120))
        val state = CertificateUiState.Unlocked(reference, summary)
        var refreshed: CertificateUiState.Unlocked? = null
        val frame = FirmaShellState(state, FirmaTab.Documents, false, false, expiresAt = expiry)
        val slots = FirmaShellSlots(refreshUnlock = { refreshed = it })
        rule.setContent {
            CompositionLocalProvider(LocalCountdownClock provides Clock.fixed(expiry, ZoneOffset.UTC)) {
                FirmaShell(frame, {}, appearance, slots) { Text("PDF") }
            }
        }
        rule.runOnIdle { assertTrue(refreshed === state) }
    }

    @Test
    fun compactHomeKeepsOneFavoriteRowAndAReachableLock() {
        val summary = CertificateSummary(
            "Persona", "Prueba", Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2099-01-01T00:00:00Z"),
        )
        val state = CertificateUiState.Unlocked(reference, summary)
        var selections = 0
        var locked = false
        val favorites = List(8) { index -> ShellFavorite("Portal " + index) { selections++ } }
        val frame = FirmaShellState(
            state, FirmaTab.Home, false, false,
            expiresAt = Instant.parse("2026-01-01T00:00:00Z"), favorites = favorites,
        )
        val slots = FirmaShellSlots(certificateHealth = { Text("Ver certificado") })
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box(Modifier.width(320.dp).height(568.dp)) {
                    FirmaShell(frame, {}, appearance, slots) { AppRoot(state, onLock = { locked = true }) }
                }
            }
        }
        rule.onNodeWithTag("home-step-Ready").assertIsSelected()
        rule.onNodeWithText("Ver certificado").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("home-open-portals").performScrollTo().assertIsDisplayed().assertHasClickAction()
        rule.onNodeWithTag("home-quick-rail").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Portal 0").performClick()
        rule.onNodeWithTag("home-lock").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        rule.runOnIdle { assertTrue(locked); assertEquals(1, selections) }
    }

    @Test
    fun imeOnlyOpensReviewAndLongAccessAlwaysWarnsBeforeSubmitting() {
        val state = CertificateUiState.Locked(reference, null, null)
        val chosen = mutableListOf<CertificateUnlockRetention>()
        rule.setContent {
            FirmaShell(FirmaShellState(state, FirmaTab.Home, false, false), {}, appearance) {
                AppRoot(state, onUnlock = { password, retention ->
                    assertTrue(password.contentEquals("demo".toCharArray()))
                    password.fill('\u0000')
                    chosen.add(retention)
                })
            }
        }
        rule.onNodeWithTag("certificate-password-next").assertIsNotEnabled()
        val input = rule.onNodeWithContentDescription("Contraseña del certificado")
        input.performScrollTo().performTextInput("demo")
        input.performImeAction()
        input.assertDoesNotExist()
        rule.onNodeWithTag("certificate-retention-ONE_DAY").performScrollTo().performClick()
        rule.onNodeWithTag("certificate-access-warning").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertTrue(chosen.isEmpty()) }
        rule.onNodeWithTag("certificate-password-back").performScrollTo().performClick()
        rule.onNodeWithTag("certificate-access-warning").assertDoesNotExist()
        rule.onNodeWithTag("certificate-password-next").performScrollTo().performClick()
        rule.onNodeWithTag("certificate-retention-ONE_DAY").assertIsSelected()
        rule.onNodeWithText("Desbloquear certificado").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf(CertificateUnlockRetention.ONE_DAY), chosen) }
        rule.onNodeWithTag("certificate-password-next").assertIsNotEnabled()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun syntheticHomeInBothThemesHasTheSameReachableActionsAndDifferentCardContrast() {
        val summary = CertificateSummary(
            "Ana de Prueba", "FNMT", Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2099-01-01T00:00:00Z"),
        )
        val state = CertificateUiState.Unlocked(reference.copy(summary = summary), summary)
        val favorites = listOf("AEAT", "DGT", "SEPE", "Cl@ve", "Importass").map { ShellFavorite(it) {} }
        val clock = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC)
        val frame = FirmaShellState(
            state, FirmaTab.Home, false, false, expiresAt = clock.instant().plusSeconds(897),
            favorites = favorites,
        )
        runBlocking {
            appearance.setTheme(AppTheme.Light)
            appearance.setReduceMotion(true)
        }
        rule.setContent {
            CompositionLocalProvider(LocalCountdownClock provides clock) {
                val slots = FirmaShellSlots(certificateHealth = { CertificateHealthEntry(it, compact = true) })
                FirmaShell(frame, {}, appearance, slots) { AppRoot(state) }
            }
        }
        rule.onNodeWithText("14:57").assertIsDisplayed()
        rule.onNodeWithText("Queda 14:57").assertIsDisplayed()
        val day = drawHome("day")
        rule.onNodeWithTag("shell-theme").performClick()
        rule.waitUntil(5_000L) { runBlocking { appearance.values.first().theme == AppTheme.Dark } }
        val night = drawHome("night")
        assertFalse(day.sameAs(night))
        // A dark icon inherited from outside MaterialTheme is nearly invisible on a dark header.
        for (tag in listOf("shell-language", "shell-settings")) {
            val action = rule.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val center = action.fetchSemanticsNode().boundsInWindow.center
            val x = center.x.toInt()
            val y = center.y.toInt()
            assertTrue((-10..10).any { i -> Color.red(day.getPixel(x, y + i)) < 110 })
            assertTrue((-10..10).any { i -> Color.red(night.getPixel(x, y + i)) > 180 })
        }
        day.recycle()
        night.recycle()
    }

    private fun drawHome(name: String): Bitmap {
        rule.onNodeWithTag("home-open-portals").assertIsDisplayed()
        rule.onNodeWithTag("shell-tab-Home").assertIsSelected()
        rule.onNodeWithTag("home-quick-rail").assertIsDisplayed()
        val details = rule.onNodeWithTag("v15-health-compact").assertIsDisplayed()
        val change = rule.onNodeWithContentDescription("Cambiar de certificado").assertIsDisplayed()
        val menu = rule.onNodeWithContentDescription("Opciones del certificado").assertIsDisplayed()
        val actions = listOf(details, change, menu).map {
            it.assertHasClickAction().assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        }
        actions.zipWithNext().forEach { (left, right) ->
            assertTrue("separate targets", left.right <= right.left)
            assertEquals("one baseline", left.center.y, right.center.y, 1f)
        }
        rule.onNodeWithText("Certificado activo").assertDoesNotExist()
        return drawWindow(name)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun choosingDurationReplacesTheKeyboardStepWithoutChangingTheActiveCard() {
        var state by mutableStateOf<CertificateUiState>(CertificateUiState.NoCertificate())
        runBlocking { appearance.setReduceMotion(true) }
        rule.setContent {
            FirmaShell(FirmaShellState(state, FirmaTab.Home, false, false), {}, appearance) {
                AppRoot(state, onSelectCertificate = { state = CertificateUiState.Locked(reference, null, null) })
            }
        }
        rule.onNodeWithTag("home-step-File").assertIsSelected()
        drawWindow("file").recycle()
        rule.runOnIdle { state = CertificateUiState.Locked(reference, null, null) }
        rule.onNodeWithTag("home-step-Unlock").assertIsSelected()
        drawWindow("access").recycle()
        val input = rule.onNodeWithContentDescription("Contraseña del certificado")
        input.performScrollTo().performTextInput("sample")
        rule.onNodeWithTag("certificate-password-next").performClick()
        input.assertDoesNotExist()
        rule.onNodeWithTag("home-step-Unlock").assertIsSelected()
        rule.onNodeWithTag("certificate-retention-ONE_DAY").performScrollTo().performClick()
        rule.onNodeWithTag("certificate-access-warning").assertIsDisplayed()
        drawWindow("review").recycle()
    }

    private fun drawWindow(name: String): Bitmap {
        return rule.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().last { it.width > 0 && it.height > 0 }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val output = File("build/test-results/shell-preview", "home-$name.png")
            output.parentFile.mkdirs()
            output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap
        }
    }

    @Test
    fun backgroundingDuringReviewDiscardsThePasswordButKeepsItsOwnerBoundPreference() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).also {
                it.currentState = Lifecycle.State.RESUMED
            }
        }
        val state = CertificateUiState.Locked(reference, null, null)
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                FirmaShell(FirmaShellState(state, FirmaTab.Home, false, false), {}, appearance) {
                    AppRoot(state, onUnlock = { _, _ -> error("No confirmation") })
                }
            }
        }
        val advance = rule.onNodeWithTag("certificate-password-next")
        val input = rule.onNodeWithContentDescription("Contraseña del certificado")
        val hour = rule.onNodeWithTag("certificate-retention-ONE_HOUR")
        input.performScrollTo().performTextInput("simulated")
        advance.performScrollTo().performClick()
        hour.performScrollTo().performClick()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        hour.assertDoesNotExist()
        advance.assertIsNotEnabled()
        input.performScrollTo().performTextInput("another")
        advance.performScrollTo().performClick()
        hour.assertIsSelected()
    }

    @Test
    fun seededActionsNeverSubmitAStalePasswordOrConsumeOneTwice() {
        val draft = UnlockDraft()
        val random = Random(15432)
        repeat(300) {
            draft.input.edit { replace(0, length, "sample") }
            draft.revealed = true
            assertNull(draft.takePassword())
            draft.review()
            assertFalse(draft.revealed)
            assertTrue(draft.input.text.isEmpty())
            val clear = random.nextBoolean()
            if (clear) draft.clear()
            if (random.nextBoolean()) draft.edit()
            val expected = draft.reviewing && !clear
            val accepted = draft.takePassword()
            assertEquals(expected, accepted != null)
            if (expected) assertTrue(accepted.contentEquals("sample".toCharArray()))
            accepted?.fill('\u0000')
            assertNull(draft.takePassword())
            draft.clear()
            assertTrue(draft.input.text.isEmpty())
        }
    }

    @Test
    fun changingThemeAndMotionIndependentlyOnlyPersistsAppearance() = runBlocking {
        val random = Random(77)
        var previous = AppAppearance()
        assertEquals(previous, appearance.values.first())
        repeat(30) {
            if (random.nextBoolean()) {
                previous = previous.copy(theme = AppTheme.entries.random(random))
                appearance.setTheme(previous.theme)
            } else {
                previous = previous.copy(reduceMotion = random.nextBoolean())
                appearance.setReduceMotion(previous.reduceMotion)
            }
            assertEquals(previous, AppAppearancePreferences(store).values.first())
            assertTrue(store.data.value.asMap().keys.all { it.name in setOf("theme", "reduce_motion") })
        }
    }

    private val reference = StoredCertificateReference(
        Uri.parse("content://demo/test"), "demo.p12", "application/x-pkcs12", 2048, null,
    )

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            data.value = transform(data.value)
            return data.value
        }
    }
}
