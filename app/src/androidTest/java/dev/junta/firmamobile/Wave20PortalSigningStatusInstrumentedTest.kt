package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.signing.SigningErrorCode
import dev.junta.firmamobile.signing.SigningUiState
import dev.junta.firmamobile.ui.SigningStatusDialog
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave20PortalSigningStatusInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun activeProgressAndTerminalDetailsAtDoubleFontScale() {
        val id = UUID.fromString("123e4567-e89b-42d3-a456-426614174020")
        val state = mutableStateOf<SigningUiState>(SigningUiState.ConnectingSecurely(id))
        var closes = 0
        withWave14Content({
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
            ) {
                SigningStatusDialog(state.value) {
                    closes++
                    state.value = SigningUiState.Idle
                }
            }
        }) { activity ->
            val close = rule.onNodeWithText(activity.getString(R.string.close))
            for (active in listOf(SigningUiState.ConnectingSecurely(id), SigningUiState.Signing(id))) {
                rule.runOnIdle { state.value = active }
                rule.onNodeWithTag("signing-status-progress").performScrollTo().assertIsDisplayed()
                    .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
                close.assertDoesNotExist()
            }
            rule.runOnIdle {
                assertEquals(0, closes)
                state.value = SigningUiState.Failed(id, SigningErrorCode.RESULT_DELIVERY_FAILED)
            }
            val details = rule.onNodeWithTag("signing-error-details")
            val toggle = rule.onNodeWithTag("signing-error-details-toggle")
            details.assertDoesNotExist()
            rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
            toggle.performScrollTo().performClick()
            details.performScrollTo().assertIsDisplayed()
            toggle.performScrollTo().performClick()
            details.assertDoesNotExist()
            close.assertIsDisplayed().performClick()
            rule.runOnIdle {
                assertEquals(1, closes)
                state.value = SigningUiState.Completed(id)
            }
            rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
            close.assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(2, closes) }
            close.assertDoesNotExist()
        }
    }

    @Test
    fun oneStableAnnouncementAcrossTransitionsAt320DpAndSystemFontScales() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val originalScale = shell("settings get system font_scale").trim()
        val originalConfigurationScale = context.resources.configuration.fontScale
        val originalSize = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val originalDensity = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(originalScale == "null" || originalScale.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").trim().toFloat(), 0f)
                rule.waitUntil(timeoutMillis = 25_000) {
                    val configuration = context.resources.configuration
                    configuration.fontScale == scale && configuration.screenWidthDp == 320
                }
                exerciseTransitions(scale)
            }
        } finally {
            try {
                shell(if (originalScale == "null") "settings delete system font_scale"
                    else "settings put system font_scale $originalScale")
            } finally {
                try {
                    shell("wm size ${originalSize ?: "reset"}")
                } finally {
                    shell("wm density ${originalDensity ?: "reset"}")
                }
            }
            rule.waitUntil(timeoutMillis = 25_000) {
                context.resources.configuration.fontScale == originalConfigurationScale
            }
            assertEquals(originalScale, shell("settings get system font_scale").trim())
            assertEquals(originalSize, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals(originalDensity, overrideValue("wm density", "Override density", Regex("[0-9]+")))
        }
    }

    private fun exerciseTransitions(scale: Float) {
        val id = UUID(30, 3)
        val state = mutableStateOf<SigningUiState>(SigningUiState.Idle)
        var closes = 0
        val failed = TerminalCase(
            SigningUiState.Failed(id, SigningErrorCode.LOCAL_SIGNATURE_FAILED),
            R.string.signing_failed_copy, R.string.wave20_signing_check,
        )
        val completed = TerminalCase(
            SigningUiState.Completed(id), R.string.signing_completed_copy, R.string.wave20_signing_receipt,
        )
        val cancelled = TerminalCase(
            SigningUiState.Failed(id, SigningErrorCode.USER_CANCELLED),
            R.string.wave14_status_return, R.string.wave20_signing_return,
        )
        val uncertain = TerminalCase(
            SigningUiState.Failed(id, SigningErrorCode.RESULT_DELIVERY_FAILED),
            R.string.signing_result_delivery_failed_copy, R.string.wave20_signing_check,
        )
        val seeded = listOf(failed, completed, cancelled, uncertain).shuffled(Random(3003))
        val cases = listOf(failed, completed) + seeded
        withWave14Content({
            SigningStatusDialog(state.value) {
                closes++
                state.value = SigningUiState.Idle
            }
        }) { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0f)
            assertEquals(320, activity.resources.configuration.screenWidthDp)
            val close = rule.onNodeWithText(activity.getString(R.string.close))
            for ((index, terminal) in cases.withIndex()) {
                rule.runOnIdle { state.value = SigningUiState.ConnectingSecurely(id) }
                val nodeId = assertAnnouncement(activity.getString(R.string.signing_secure_connection_copy))
                assertActive(activity.getString(R.string.wave20_signing_wait))
                close.assertDoesNotExist()

                rule.runOnIdle { state.value = SigningUiState.Signing(id) }
                assertEquals(nodeId, assertAnnouncement(activity.getString(R.string.signing_in_progress_copy)))
                assertActive(activity.getString(R.string.wave20_signing_wait))
                close.assertDoesNotExist()

                rule.runOnIdle { state.value = terminal.state }
                assertEquals(nodeId, assertAnnouncement(activity.getString(terminal.summary)))
                rule.onNodeWithTag("signing-status-progress").assertDoesNotExist()
                rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
                    .assertTextEquals(activity.getString(terminal.nextStep))
                assertDisclosure(activity, terminal.state)
                close.assertIsDisplayed().assertIsEnabled().performClick()
                rule.runOnIdle { assertEquals(index + 1, closes) }
                close.assertDoesNotExist()
                rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), true)
                    .assertCountEquals(0)
            }
        }
    }

    private fun assertAnnouncement(summary: String): Int {
        val anyLiveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        rule.onAllNodes(anyLiveRegion, useUnmergedTree = true).assertCountEquals(1)
        val announcement = rule.onNode(polite, useUnmergedTree = true)
        announcement.performScrollTo().assertIsDisplayed().assertTextEquals(summary)
        return announcement.fetchSemanticsNode().id
    }

    private fun assertActive(nextStep: String) {
        rule.onNodeWithTag("signing-status-progress", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        rule.onNodeWithTag("signing-status-next-step").performScrollTo().assertIsDisplayed()
            .assertTextEquals(nextStep)
        rule.onNodeWithTag("signing-error-details-toggle").assertDoesNotExist()
    }

    private fun assertDisclosure(activity: android.app.Activity, state: SigningUiState) {
        val toggle = rule.onNodeWithTag("signing-error-details-toggle")
        val details = rule.onNodeWithTag("signing-error-details")
        details.assertDoesNotExist()
        if (state is SigningUiState.Failed) {
            toggle.performScrollTo().assertIsDisplayed().performClick()
            details.performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(activity.getString(R.string.signing_closed_error_code, state.code.name))
                .performScrollTo().assertIsDisplayed()
            toggle.performScrollTo().performClick()
            details.assertDoesNotExist()
        } else {
            toggle.assertDoesNotExist()
        }
    }

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        check(value == null || pattern.matches(value))
        return value
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private data class TerminalCase(
        val state: SigningUiState,
        val summary: Int,
        val nextStep: Int,
    )
}
