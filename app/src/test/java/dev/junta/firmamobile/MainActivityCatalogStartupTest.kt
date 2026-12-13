package dev.junta.firmamobile

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Resources
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.annotation.Resetter
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowResources
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1200dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class MainActivityCatalogStartupTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun instrumentationReflectionFieldsRetainJvmNamesAndTypes() {
        val fields = mapOf(
            "signing" to SigningOrchestrator::class.java,
            "currentWebView" to WebView::class.java,
            "navigation" to AppNavigationState::class.java,
        )
        for ((name, type) in fields) {
            assertEquals(name, type, MainActivity::class.java.getDeclaredField(name).type)
        }
    }

    @Config(shadows = [CatalogReadFailureResources::class])
    @Test fun failedBundledCatalogReadShowsRetryAndRetryReachesCertificateHome() {
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        // Match the manifest-declared normal permission before the real Activity starts.
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        assertEquals(
            PackageManager.PERMISSION_GRANTED,
            app.checkSelfPermission(Manifest.permission.HIDE_OVERLAY_WINDOWS),
        )
        val failure = app.getString(R.string.catalog_open_failed)
        val retry = app.getString(R.string.browser_retry)
        // Custom shadow counters are test-owned; do not rely on sandbox reset ordering.
        CatalogReadFailureResources.resetCatalogReadFault()
        CatalogReadFailureResources.failuresRemaining.set(1)
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.waitUntil(20_000) {
                rule.onAllNodesWithText(failure).fetchSemanticsNodes().size == 1
            }
            rule.onNodeWithText(retry).assertIsDisplayed()
            rule.onNodeWithTag("jfm-home-background").assertDoesNotExist()
            rule.onNodeWithTag("catalog-list").assertDoesNotExist()
            assertEquals(0, CatalogReadFailureResources.failuresRemaining.get())
            assertEquals(1, CatalogReadFailureResources.reads.get())

            rule.onNodeWithText(retry).performClick()
            // The pending-provider home also exposes browse-without-certificate.
            // Wait for the real certificate home before asserting recovery.
            awaitTag("jfm-certificate-card")
            rule.onNodeWithTag("browse-without-certificate").assertIsDisplayed()
            rule.onNodeWithText(failure).assertDoesNotExist()
            rule.onNodeWithText(retry).assertDoesNotExist()
            rule.onNodeWithTag("jfm-home-background").assertIsDisplayed()
            rule.onNodeWithTag("catalog-list").assertDoesNotExist()
            assertEquals(2, CatalogReadFailureResources.reads.get())
        }
    }
    @Test fun delayedProviderAllowsCatalogSearchAndPreservesQueryOnReadiness() {
        assumeTrue("Signing warmup injection is debuggable-only", BuildConfig.DEBUG)
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        app.beforeSigningWarmupForTest = {
            entered.complete(Unit)
            release.await()
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val signingField = MainActivity::class.java.getDeclaredField("signing").apply { isAccessible = true }
                awaitTag("signing-warmup-pending")
                assertTrue(entered.isCompleted)
                scenario.onActivity { assertNull(signingField.get(it)) }
                rule.onNodeWithTag("jfm-certificate-card").assertDoesNotExist()
                rule.onNodeWithTag("browse-without-certificate").performClick()
                awaitTag("public-web-address")
                rule.onNodeWithTag("public-web-address").performTextReplacement("Madrid")
                rule.onNodeWithTag("public-web-address").assertTextContains("Madrid")
                assertFalse(release.isCompleted)
                release.complete(Unit)
                rule.onNodeWithTag("public-web-address").performImeAction()
                rule.onNodeWithContentDescription(app.getString(R.string.catalog_back_to_certificate))
                    .assertDoesNotExist()
                rule.onNodeWithTag("shell-tab-Home").performClick()
                awaitTag("jfm-certificate-card")
                scenario.onActivity { assertNotNull(signingField.get(it)) }
                rule.onNodeWithTag("signing-warmup-pending").assertDoesNotExist()
                rule.onNodeWithTag("browse-without-certificate").performClick()
                awaitTag("public-web-address")
                rule.onNodeWithTag("public-web-address").assertTextContains("Madrid")
            }
        } finally {
            release.complete(Unit)
            app.beforeSigningWarmupForTest = null
        }
    }

    @Test fun providerFailureAllowsBrowsingAndExplicitRetry() {
        assumeTrue("Signing warmup injection is debuggable-only", BuildConfig.DEBUG)
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val attempts = AtomicInteger()
        app.beforeSigningWarmupForTest = {
            if (attempts.incrementAndGet() == 1) error("Synthetic provider failure")
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                awaitTag("signing-warmup-retry")
                rule.onNodeWithTag("browse-without-certificate").performClick()
                awaitTag("public-web-address")
                rule.onNodeWithTag("public-web-address").performTextReplacement("Madrid")
                rule.onNodeWithTag("signing-warmup-retry").performClick()
                rule.waitUntil(20_000) { attempts.get() == 2 }
                rule.onNodeWithTag("public-web-address").performImeAction()
                rule.onNodeWithTag("shell-tab-Home").performClick()
                awaitTag("jfm-certificate-card")
                rule.onNodeWithTag("signing-warmup-retry").assertDoesNotExist()
                assertEquals(2, attempts.get())
            }
        } finally {
            app.beforeSigningWarmupForTest = null
        }
    }

    @Test fun recreatedActivityKeepsExternalDeliveryParkedUntilProviderReady() {
        assumeTrue("Signing warmup injection is debuggable-only", BuildConfig.DEBUG)
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val release = CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        app.beforeSigningWarmupForTest = {
            attempts.incrementAndGet()
            release.await()
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitTag("signing-warmup-pending")
                assertTrue(app.externalAfirmaInbox.put("afirma://selectcert?id=fixture&stservlet=https%3A%2F%2Fstorage.example%2Fstore"))
                rule.onNodeWithTag("browse-without-certificate").performClick()
                awaitTag("public-web-address")
                scenario.recreate()
                awaitTag("signing-warmup-pending")
                assertEquals(2, attempts.get())
                assertTrue(app.externalAfirmaInbox.hasPending())
                rule.onNodeWithTag("native-afirma-consent").assertDoesNotExist()
            }
            val delivery = app.externalAfirmaInbox.take()
            assertTrue(delivery is dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery.Fresh)
            assertEquals(dev.junta.firmamobile.afirma.external.ExternalAfirmaDelivery.None, app.externalAfirmaInbox.take())
        } finally {
            release.complete(Unit)
            app.beforeSigningWarmupForTest = null
            app.externalAfirmaInbox.take()
        }
    }

    @Test fun signingWarmupInjectionRespectsBuildVariantBoundary() {
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        try {
            if (BuildConfig.DEBUG) {
                app.beforeSigningWarmupForTest = {}
                assertNotNull(app.beforeSigningWarmupForTest)
            } else {
                assertThrows(IllegalStateException::class.java) {
                    app.beforeSigningWarmupForTest = {}
                }
                assertNull(app.beforeSigningWarmupForTest)
            }
        } finally {
            app.beforeSigningWarmupForTest = null
        }
    }

    private fun awaitTag(tag: String) {
        rule.waitUntil(20_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1 }
    }

}

/** Test-only Android resource fault, not a replacement Activity or navigation model.
 * Every other read, and the successful retry, uses the real bundled resources.
 */
@Implements(Resources::class)
class CatalogReadFailureResources : ShadowResources() {
    @RealObject private lateinit var realResources: Resources

    @Implementation
    protected fun openRawResource(id: Int): InputStream {
        if (id == R.raw.public_portal_catalog_v1) {
            reads.incrementAndGet()
            if (failuresRemaining.getAndUpdate { remaining -> maxOf(0, remaining - 1) } > 0) {
                throw Resources.NotFoundException("Synthetic catalog read failure")
            }
        }
        return Shadow.directlyOn(
            realResources,
            Resources::class.java,
            "openRawResource",
            ClassParameter.from(Int::class.javaPrimitiveType!!, id),
        )
    }

    companion object {
        val failuresRemaining = AtomicInteger()
        val reads = AtomicInteger()

        @JvmStatic @Resetter fun resetCatalogReadFault() {
            failuresRemaining.set(0)
            reads.set(0)
        }
    }
}
