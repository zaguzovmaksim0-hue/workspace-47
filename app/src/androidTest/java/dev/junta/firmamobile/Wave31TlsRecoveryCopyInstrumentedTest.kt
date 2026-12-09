package dev.junta.firmamobile

import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.browser.BrowserErrorCode
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.NavigationBlockReason
import dev.junta.firmamobile.ui.BrowserNoticeBanner
import dev.junta.firmamobile.ui.browserNotice
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave31TlsRecoveryCopyInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun localizedRecoveryAndPriorityAtRealFontScales() {
        val original = shell("settings get system font_scale").trim()
        val context = instrumentation.targetContext
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) { context.resources.configuration.fontScale == scale }
                for ((language, prefix) in localePrefixes) {
                    exercise(language, prefix, scale)
                }
            }
        } finally {
            if (original == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale $original")
            assertEquals(original, shell("settings get system font_scale").trim())
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private data class NoticeCase(
        val error: BrowserErrorCode?,
        val barrier: ClientCertPreferenceBarrierState,
        val compatibility: Boolean,
        val blocked: NavigationBlockReason?,
        val dataNotice: String?,
    )

    // Independent priority oracle: exact resource IDs, including unchanged generic cases.
    private fun expectedId(case: NoticeCase): Int? {
        if (case.barrier == ClientCertPreferenceBarrierState.CLEARING) {
            return R.string.browser_client_cert_preferences_clearing
        }
        if (case.barrier == ClientCertPreferenceBarrierState.FAILED) {
            return R.string.browser_client_cert_preferences_error
        }
        if (case.compatibility) return R.string.browser_compatibility_error
        return when (case.error) {
            BrowserErrorCode.SSL_ERROR -> R.string.wave31_tls_recovery_error
            BrowserErrorCode.NETWORK_ERROR -> R.string.browser_network_error
            BrowserErrorCode.CLIENT_CERT_PREFERENCES -> R.string.browser_client_cert_preferences_error
            BrowserErrorCode.BLANK_DOCUMENT -> R.string.browser_blank_document_error
            BrowserErrorCode.HTTP_ERROR, BrowserErrorCode.SAFE_BROWSING,
            BrowserErrorCode.RENDER_PROCESS_GONE -> R.string.browser_load_error
            null -> when (case.blocked) {
                NavigationBlockReason.PLAY_STORE_FALLBACK -> R.string.browser_play_store_blocked
                NavigationBlockReason.UNSUPPORTED_AFIRMA_FRAME -> R.string.browser_afirma_frame_unsupported
                null -> null
                else -> R.string.browser_navigation_blocked
            }
        }
    }

    private fun seededCases(): List<NoticeCase> {
        val random = Random(3102)
        val errors = listOf(null) + BrowserErrorCode.entries
        val blocks = listOf(null) + NavigationBlockReason.entries
        // Cover every error × barrier × compatibility tuple, with seeded competing notices.
        return errors.flatMap { error ->
            ClientCertPreferenceBarrierState.entries.flatMap { barrier ->
                listOf(false, true).map { compatibility ->
                    NoticeCase(error, barrier, compatibility, blocks.random(random),
                        if (random.nextBoolean()) "data notice" else null)
                }
            }
        }.shuffled(random) + blocks.map { blocked ->
            NoticeCase(null, ClientCertPreferenceBarrierState.IDLE, false, blocked, "data notice")
        } + NoticeCase(null, ClientCertPreferenceBarrierState.IDLE, false, null, null)
    }

    private fun exercise(language: String, prefix: String, scale: Float) {
        val cases = seededCases()
        var observed = emptyList<String?>()
        lateinit var expected: List<String?>
        lateinit var tls: String
        lateinit var expand: String
        lateinit var retry: String
        var actualScale = 0f
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                val config = Configuration(activity.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(language))
                }
                val localized = activity.createConfigurationContext(config)
                val resources = localized.resources
                tls = resources.getString(R.string.wave31_tls_recovery_error)
                expand = resources.getString(R.string.wave19_browser_notice_expand)
                retry = resources.getString(R.string.browser_retry)
                expected = cases.map { case -> expectedId(case)?.let { resources.getString(it) } ?: case.dataNotice }
                assertTrue("Wrong locale or fallback: $language", tls.startsWith(prefix))
                activity.setContent {
                    val fontScale = LocalDensity.current.fontScale
                    CompositionLocalProvider(
                        LocalConfiguration provides config,
                        LocalContext provides localized,
                        LocalResources provides resources,
                    ) {
                        val results = cases.map { case ->
                            browserNotice(case.compatibility, case.blocked, case.error, case.barrier, case.dataNotice)
                        }
                        SideEffect {
                            observed = results
                            actualScale = fontScale
                        }
                        MaterialTheme {
                            Box(Modifier.width(320.dp).testTag("wave31-tls-viewport")) {
                                val notice = browserNotice(
                                    false, null, BrowserErrorCode.SSL_ERROR,
                                    ClientCertPreferenceBarrierState.IDLE, null,
                                )
                                BrowserNoticeBanner(checkNotNull(notice), onRetry = {})
                            }
                        }
                    }
                }
            }
            rule.runOnIdle {
                assertEquals(scale, actualScale, 0f)
                assertEquals("Priority matrix for $language at $scale", expected, observed)
            }
            val width = rule.onNodeWithTag("wave31-tls-viewport").fetchSemanticsNode().boundsInRoot.width
            assertEquals(rule.density.run { 320.dp.toPx() }, width, 1f)
            rule.onNodeWithText(expand).assertIsDisplayed().performClick()
            val message = rule.onNodeWithText(tls, useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            message.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
            val layout = layouts.single()
            assertTrue("Recovery text overflow: $language at $scale", !layout.hasVisualOverflow)
            assertEquals(tls.length, layout.getLineEnd(layout.lineCount - 1))
            rule.onNodeWithContentDescription(retry).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private companion object {
        const val TIMEOUT = 25_000L
        val localePrefixes = mapOf(
            "es" to "No se pudo establecer una conexión segura.",
            "en" to "A secure connection could not be established.",
            "ca" to "No s’ha pogut establir una connexió segura.",
            "eu" to "Ezin izan da konexio segururik ezarri.",
            "gl" to "Non se puido establecer unha conexión segura.",
        )
    }
}
