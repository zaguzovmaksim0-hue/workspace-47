package dev.junta.firmamobile

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaRetrievalPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaServletOperation
import dev.junta.firmamobile.afirma.servlet.ExternalAfirmaFetchPrompt
import dev.junta.firmamobile.ui.AfirmaRetrievalDialog
import dev.junta.firmamobile.ui.ExternalAfirmaFetchDialog
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave28AfirmaRetrievalTerminalAccessibilityTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    @Test
    fun seededTransitionsKeepOneStatusAndResetTechnicalDetails() {
        val random = Random(SEED)
        val problems = List(SEQUENCE_COUNT) {
            AfirmaRetrievalProblem.entries[it % AfirmaRetrievalProblem.entries.size]
        }.shuffled(random)
        val state = mutableStateOf(prompt(UUID(random.nextLong(), random.nextLong())))
        val actions = mutableListOf<String>()
        withWave14Content({
            AfirmaRetrievalDialog(state.value, { actions += "cancel" }, { actions += "close" })
        }) { activity ->
            for (problem in problems) {
                val loading = prompt(UUID(random.nextLong(), random.nextLong()))
                rule.runOnIdle { state.value = loading }
                assertLoading(activity)
                val status = rule.onNodeWithTag("afirma-retrieval-status", useUnmergedTree = true)
                val loadingId = status.fetchSemanticsNode().id
                expandDetails()
                rule.runOnIdle { state.value = loading.copy(loading = false, problem = problem) }
                assertTerminal(activity, problem)
                assertEquals(loadingId, status.fetchSemanticsNode().id)
                expandDetails()
                val changedProblem = if (problem == AfirmaRetrievalProblem.CANCELLED) AfirmaRetrievalProblem.EXPIRED
                else AfirmaRetrievalProblem.CANCELLED
                rule.runOnIdle { state.value = state.value.copy(problem = changedProblem) }
                assertTerminal(activity, changedProblem)
                expandDetails()
                val changedToken = UUID(random.nextLong(), random.nextLong())
                rule.runOnIdle { state.value = state.value.copy(token = changedToken) }
                assertTerminal(activity, changedProblem)
            }
            rule.runOnIdle { assertEquals(emptyList<String>(), actions) }
        }
    }

    @Test
    fun externalLoadingToTerminalKeepsSameStatusNode() {
        val loading = ExternalAfirmaFetchPrompt(
            UUID.randomUUID(), "https://retrieve.synthetic.example/request",
            "https://recipient.synthetic.example/response", AfirmaServletOperation.SIGN, loading = true,
        )
        val state = mutableStateOf(loading)
        withWave14Content({
            ExternalAfirmaFetchDialog(state.value, {}, {})
        }) { activity ->
            assertStatus(activity, R.string.afirma_retrieval_loading)
            rule.onNodeWithTag("afirma-retrieval-progress").performScrollTo().assertIsDisplayed()
            val status = rule.onNodeWithTag("afirma-retrieval-status", useUnmergedTree = true)
            val loadingId = status.fetchSemanticsNode().id
            expandDetails()
            rule.runOnIdle { state.value = loading.copy(loading = false, problem = AfirmaRetrievalProblem.EXPIRED) }
            assertStatus(activity, R.string.afirma_retrieval_expired)
            assertEquals(loadingId, status.fetchSemanticsNode().id)
            rule.onNodeWithTag("afirma-retrieval-progress").assertDoesNotExist()
            rule.onNodeWithTag("afirma-retrieval-next-step")
                .assertTextEquals(activity.getString(R.string.wave20_retrieval_expired_next))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
                .performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag("afirma-retrieval-details").assertDoesNotExist()
            rule.onNodeWithTag("external-afirma-fetch-dismiss")
                .assertTextEquals(activity.getString(R.string.native_afirma_close)).assertIsDisplayed()
        }
    }

    @Test
    fun terminalGuidanceAndActionsAtRealSystemFontScales() {
        val context = instrumentation.targetContext
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                rule.waitUntil(timeoutMillis = CONFIG_TIMEOUT) { context.resources.configuration.fontScale == scale }
                exerciseScale(scale)
            }
        } finally {
            val restore = if (original == "null") "settings delete system font_scale"
            else "settings put system font_scale $original"
            shell(restore)
            assertEquals(original, shell("settings get system font_scale").trim())
            rule.waitUntil(timeoutMillis = CONFIG_TIMEOUT) {
                context.resources.configuration.fontScale == originalScale
            }
        }
    }

    private fun exerciseScale(scale: Float) {
        val loading = prompt(UUID.randomUUID())
        val state = mutableStateOf<AfirmaRetrievalPrompt?>(loading)
        val actions = mutableListOf<String>()
        withWave14Content({
            state.value?.let { current ->
                AfirmaRetrievalDialog(current, {
                    actions += "cancel"
                    state.value = current.copy(loading = false, problem = AfirmaRetrievalProblem.CANCELLED)
                }, {
                    actions += "close"
                    state.value = null
                })
            }
        }) { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0f)
            assertLoading(activity)
            rule.onNodeWithTag("afirma-retrieval-cancel").performClick()
            assertTerminal(activity, AfirmaRetrievalProblem.CANCELLED)
            for (problem in listOf(
                AfirmaRetrievalProblem.EXPIRED, AfirmaRetrievalProblem.UNSUPPORTED, AfirmaRetrievalProblem.UNAVAILABLE,
            )) {
                rule.runOnIdle { state.value = loading.copy(loading = false, problem = problem) }
                assertTerminal(activity, problem)
            }
            rule.runOnIdle { assertEquals(listOf("cancel"), actions) }
            rule.onNodeWithTag("afirma-retrieval-close").performClick()
            rule.onNodeWithTag("afirma-retrieval-dialog").assertDoesNotExist()
            rule.runOnIdle { assertEquals(listOf("cancel", "close"), actions) }
        }
    }

    private fun assertLoading(context: Context) {
        assertStatus(context, R.string.afirma_retrieval_loading)
        rule.onNodeWithTag("afirma-retrieval-progress").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("afirma-retrieval-next-step").assertDoesNotExist()
        rule.onNodeWithTag("afirma-retrieval-cancel").assertTextEquals(context.getString(R.string.cancel))
            .assertIsDisplayed()
        rule.onNodeWithTag("afirma-retrieval-close").assertDoesNotExist()
        rule.onNodeWithTag("afirma-retrieval-details").assertDoesNotExist()
        rule.onAllNodes(hasClickAction()).assertCountEquals(2)
    }

    private fun assertTerminal(context: Context, problem: AfirmaRetrievalProblem) {
        val (status, guidance) = when (problem) {
            AfirmaRetrievalProblem.EXPIRED ->
                R.string.afirma_retrieval_expired to R.string.wave20_retrieval_expired_next
            AfirmaRetrievalProblem.CANCELLED ->
                R.string.afirma_retrieval_cancelled to R.string.wave20_retrieval_cancelled_next
            AfirmaRetrievalProblem.UNSUPPORTED ->
                R.string.afirma_retrieval_unsupported to R.string.wave20_retrieval_unsupported_next
            else -> R.string.afirma_retrieval_failed to R.string.wave20_retrieval_failed_next
        }
        assertStatus(context, status)
        rule.onNodeWithTag("afirma-retrieval-next-step").assertTextEquals(context.getString(guidance))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            .performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("afirma-retrieval-progress").assertDoesNotExist()
        rule.onNodeWithTag("afirma-retrieval-cancel").assertDoesNotExist()
        rule.onNodeWithTag("afirma-retrieval-close").assertTextEquals(context.getString(R.string.native_afirma_close))
            .assertIsDisplayed()
        rule.onNodeWithTag("afirma-retrieval-details").assertDoesNotExist()
        rule.onAllNodes(hasClickAction()).assertCountEquals(2)
    }

    private fun assertStatus(context: Context, label: Int) {
        rule.onNodeWithTag("afirma-retrieval-status").assertTextEquals(context.getString(label))
            .assert(polite).performScrollTo().assertIsDisplayed()
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true)
            .assertCountEquals(1)
    }

    private fun expandDetails() {
        rule.onNodeWithTag("afirma-retrieval-details-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("afirma-retrieval-details").assertExists()
    }

    private fun prompt(token: UUID) = AfirmaRetrievalPrompt(
        token, "https://portal.synthetic.example/start",
        "https://retrieve.synthetic.example/" + "request-path/".repeat(PATH_SEGMENTS), loading = true, problem = null,
    )

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private companion object {
        const val SEED = 2805
        const val SEQUENCE_COUNT = 32
        const val CONFIG_TIMEOUT = 15_000L
        const val PATH_SEGMENTS = 12
    }
}
