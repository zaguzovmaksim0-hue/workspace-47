package dev.junta.firmamobile

import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.signing.BatchSigningDocumentReview
import dev.junta.firmamobile.signing.BatchSigningFormat
import dev.junta.firmamobile.signing.NormalizedBatchSigningDocument
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.ui.SigningConfirmationDialog
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real compact dialog and system font scaling; no real signing or network access. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave36BatchReviewResumeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun retainedPageIsClampedAndResetOnlyForANewRequest() = withRealFontScale {
        withCompactViewport {
            val current = mutableStateOf(batch(1))
            val decisions = mutableListOf<String>()
            withCompactDoubleScaleContent({
                SigningConfirmationDialog(current.value, { decisions += "confirm" }, { decisions += "cancel" })
            }) { activity ->
                assertEquals(320, activity.resources.configuration.screenWidthDp)
                assertEquals(2f, activity.resources.configuration.fontScale, 0.01f)
                click(TOGGLE)
                repeat(15) { click(NEXT) }
                assertLastPage(activity)
                click(TOGGLE)
                assertCollapsed(activity)
                click(TOGGLE)
                assertLastPage(activity)
                assertCancelReachable()
                click(TOGGLE)
                rule.runOnIdle { current.value = batch(1, 19) }
                // Let the smaller batch compose while collapsed, then grow it before reopening.
                rule.waitForIdle()
                rule.runOnIdle { current.value = batch(1) }
                click(TOGGLE)
                assertRange(activity, 17, 24, 128)
                rule.onNodeWithTag(NEXT).assertIsEnabled()
                rule.runOnIdle { current.value = batch(1, 19) }
                assertRange(activity, 17, 19, 19)
                rule.onNodeWithTag(NEXT).assertIsNotEnabled()
                rule.runOnIdle { current.value = batch(2) }
                assertCollapsed(activity)
                click(TOGGLE)
                assertRange(activity, 1, 8, 128)
                rule.onNodeWithTag(PREVIOUS).assertIsNotEnabled()
                rule.onNodeWithTag(NEXT).assertIsEnabled()
                rule.onNodeWithTag("signing-batch-document-0").performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("signing-batch-document-127").assertDoesNotExist()
                rule.runOnIdle { assertEquals(emptyList<String>(), decisions) }
                assertCancelReachable()
                rule.onNodeWithTag(CANCEL).performTouchInput { click() }
                rule.runOnIdle { assertEquals(listOf("cancel"), decisions) }
            }
        }
    }

    private fun withCompactDoubleScaleContent(
        content: @androidx.compose.runtime.Composable () -> Unit,
        block: (ComponentActivity) -> Unit,
    ) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            awaitFontScale(
                rule = rule,
                scenario = scenario,
                reapply = { shell("settings put system font_scale $DOUBLE_FONT_SCALE") },
            ) {
                it.resources.configuration.screenWidthDp == COMPACT_WIDTH_DP &&
                    abs(it.resources.configuration.fontScale - DOUBLE_FONT_SCALE) < FONT_SCALE_EPSILON
            }
            lateinit var activity: ComponentActivity
            scenario.onActivity {
                activity = it
                it.setContent { JuntaFirmaTheme { content() } }
            }
            block(activity)
        }
    }

    private fun assertLastPage(activity: ComponentActivity) {
        assertRange(activity, 121, 128, 128)
        rule.onNodeWithTag(PREVIOUS).assertIsEnabled()
        rule.onNodeWithTag(NEXT).assertIsNotEnabled()
        rule.onNodeWithTag("signing-batch-document-127").performScrollTo().assertIsDisplayed()
            .assertTextEquals(activity.getString(R.string.signing_batch_document_identifier, 128, "doc-128"))
        rule.onNodeWithTag("signing-batch-document-0").assertDoesNotExist()
    }

    private fun assertCollapsed(activity: ComponentActivity) {
        rule.onNodeWithTag("signing-batch-documents").assertDoesNotExist()
        rule.onNodeWithTag("signing-batch-page-range").assertDoesNotExist()
        rule.onNodeWithText("doc-128", substring = true).assertDoesNotExist()
        rule.onNodeWithTag(TOGGLE).performScrollTo().assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription, activity.getString(R.string.native_consent_collapsed),
            ),
        )
    }

    private fun assertRange(activity: ComponentActivity, first: Int, last: Int, count: Int) {
        rule.onNodeWithTag("signing-batch-page-range").performScrollTo()
            .assertTextEquals(activity.getString(R.string.astra10_signing_page_range, first, last, count))
    }

    private fun assertCancelReachable() {
        rule.onNodeWithTag(CANCEL).assertIsDisplayed().assertIsEnabled()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()

    private fun withRealFontScale(block: () -> Unit) {
        val original = shell("settings get system font_scale").trim()
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        val originalScale = original.toFloatOrNull() ?: 1f
        var primary: Throwable? = null
        try {
            shell("settings put system font_scale 2.0")
            assertEquals(2f, shell("settings get system font_scale").trim().toFloat(), 0f)
            // On API 36 an inactive application context can retain an old fontScale until an Activity launches.
            block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            val restoreCommand = if (original == "null") "settings delete system font_scale"
            else "settings put system font_scale $original"
            restoreAll(primary, listOf(
                {
                    shell(restoreCommand)
                    assertEquals(original, shell("settings get system font_scale").trim())
                },
                {
                    ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                        awaitFontScale(rule, scenario, {
                            shell(restoreCommand)
                            assertEquals(original, shell("settings get system font_scale").trim())
                        }) {
                            abs(it.resources.configuration.fontScale - originalScale) < FONT_SCALE_EPSILON
                        }
                    }
                },
            ))
        }
    }

    private fun withCompactViewport(block: () -> Unit) {
        val context = instrumentation.targetContext
        val windowManager = checkNotNull(context.getSystemService(WindowManager::class.java))
        val originalConfig = Configuration(context.resources.configuration)
        val originalBounds = windowManager.maximumWindowMetrics.bounds
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        var primary: Throwable? = null
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            rule.waitUntil(TIMEOUT) {
                val config = context.resources.configuration
                val bounds = windowManager.maximumWindowMetrics.bounds
                config.screenWidthDp == 320 && config.densityDpi == 160 &&
                    bounds.width() == 320 && bounds.height() == 720
            }
            block()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            restoreAll(primary, listOf(
                {
                    shell("wm size ${originalSize ?: "reset"}")
                    assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
                },
                {
                    shell("wm density ${originalDensity ?: "reset"}")
                    assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
                },
                {
                    rule.waitUntil(TIMEOUT) {
                        val restored = context.resources.configuration
                        restored.screenWidthDp == originalConfig.screenWidthDp &&
                            restored.screenHeightDp == originalConfig.screenHeightDp &&
                            restored.densityDpi == originalConfig.densityDpi &&
                            windowManager.maximumWindowMetrics.bounds == originalBounds
                    }
                },
            ))
        }
    }

    private fun restoreAll(primary: Throwable?, actions: List<() -> Unit>) {
        var failure = primary
        for (action in actions) {
            try {
                action()
            } catch (cleanup: Throwable) {
                if (failure == null) failure = cleanup
                else if (failure !== cleanup) failure.addSuppressed(cleanup)
            }
        }
        if (primary == null) failure?.let { throw it }
    }

    private fun batch(id: Long, count: Int = 128) = SigningUiState.AwaitingConfirmation(
        requestId = UUID(36, id), siteHost = "sede.example.es", profileName = "Sede",
        compatibilityStatus = CompatibilityStatus.VERIFIED_E2E, safeDescription = "Firma por lotes",
        format = "CAdES", algorithm = "SHA256withRSA", certificateOwner = "Fixture Owner",
        requiresLegacySha1Warning = false,
        batchDocumentReview = BatchSigningDocumentReview((1..count).map {
            NormalizedBatchSigningDocument("doc-$it", "fixture", BatchSigningFormat.CADES)
        }),
    )

    private companion object {
        const val TIMEOUT = 25_000L
        const val COMPACT_WIDTH_DP = 320
        const val DOUBLE_FONT_SCALE = 2f
        const val FONT_SCALE_EPSILON = 0.01f
        const val TOGGLE = "signing-batch-documents-toggle"
        const val PREVIOUS = "signing-batch-page-previous"
        const val NEXT = "signing-batch-page-next"
        const val CANCEL = "signing-confirmation-cancel"
    }
}

private fun awaitFontScale(
    rule: ComposeTestRule,
    scenario: ActivityScenario<ComponentActivity>,
    reapply: () -> Unit,
    matches: (ComponentActivity) -> Boolean,
) {
    val applied = {
        var ready = false
        scenario.onActivity { ready = matches(it) }
        ready
    }
    try {
        rule.waitUntil(timeoutMillis = FONT_SCALE_RETRY_MILLIS, condition = applied)
    } catch (_: ComposeTimeoutException) {
        reapply()
        scenario.recreate()
        rule.waitUntil(timeoutMillis = FONT_SCALE_TIMEOUT_MILLIS, condition = applied)
    }
}

private const val FONT_SCALE_RETRY_MILLIS = 5_000L
private const val FONT_SCALE_TIMEOUT_MILLIS = 25_000L

private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
    val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
        ?.substringAfter(':')?.trim()
    check(value == null || pattern.matches(value))
    return value
}

private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
    InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
).bufferedReader().use { it.readText() }
