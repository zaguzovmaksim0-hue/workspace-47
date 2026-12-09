package dev.junta.firmamobile.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
@Config(qualifiers = "en-rGB-w412dp-h915dp-mdpi")
class BrowserClearScopeDialogTest {
    @get:Rule val rule = createComposeRule()

    private val longHost = List(3) { "a".repeat(63) }.joinToString(".") + "." + "b".repeat(61)
    private val cases = listOf(
        "" to null,
        "https://SEDE.example/private?token=sample" to "sede.example",
        "https://$longHost/" to longHost,
        "https://user@sede.example/" to null,
        "https://${"x".repeat(64)}.example/" to null,
    )

    @Test
    fun everyModeUsesOnlyValidatedHostAndRetainsOriginalConsequence() {
        val context = RuntimeEnvironment.getApplication()
        val mode = mutableStateOf(BrowserClearScopeMode.CURRENT_SITE)
        val url = mutableStateOf("")
        val originOnly = mutableStateOf(false)
        rule.setContent {
            JuntaFirmaTheme {
                BrowserClearScopeDialog(mode.value, url.value, {}, {}, originOnly.value)
            }
        }
        for (m in BrowserClearScopeMode.entries) for ((raw, expected) in cases) {
            for (origin in listOf(false, true)) {
                val host = if (m == BrowserClearScopeMode.ALL_DATA) null else expected
                assertEquals(host, m.host(raw))
                val scope = when {
                    m == BrowserClearScopeMode.ALL_DATA -> context.getString(R.string.wave18_clear_scope_all)
                    host == null -> context.getString(R.string.wave18_clear_scope_unknown)
                    else -> context.getString(R.string.wave18_clear_scope_host, host)
                }
                rule.runOnIdle {
                    mode.value = m
                    url.value = raw
                    originOnly.value = origin
                }
                rule.onNodeWithTag("browser-clear-scope-target").assertTextEquals(scope)
                val expectedCopy = when (m) {
                    BrowserClearScopeMode.CURRENT_SITE -> R.string.browser_clear_current_site_copy
                    BrowserClearScopeMode.ALL_DATA -> R.string.browser_delete_all_data_copy
                    BrowserClearScopeMode.SESSION -> if (origin) R.string.browser_clear_current_origin_session_copy
                        else R.string.browser_clear_session_copy
                }
                rule.onNodeWithTag("browser-clear-scope-consequence")
                    .assertTextEquals(context.getString(expectedCopy))
                val shared = rule.onNodeWithTag("browser-clear-scope-shared")
                val limitation = rule.onNodeWithTag("browser-clear-scope-limitation")
                if (m == BrowserClearScopeMode.SESSION && !origin) {
                    shared.assertTextEquals(context.getString(R.string.wave18_clear_scope_shared))
                } else {
                    shared.assertDoesNotExist()
                }
                if (m == BrowserClearScopeMode.SESSION) {
                    limitation.assertDoesNotExist()
                } else {
                    limitation.assertTextEquals(context.getString(R.string.wave18_clear_scope_local_limit))
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w915dp-h320dp-land-mdpi")
    fun twoHundredPercentLandscapeKeepsBothActionsReachableAndOnlyOneDecision() {
        val mode = mutableStateOf(BrowserClearScopeMode.CURRENT_SITE)
        val confirms = mutableListOf<BrowserClearScopeMode>()
        val cancels = mutableListOf<BrowserClearScopeMode>()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                JuntaFirmaTheme {
                    BrowserClearScopeDialog(
                        mode.value, "https://$longHost/",
                        onDismiss = { cancels += mode.value },
                        onConfirm = { confirms += mode.value },
                    )
                }
            }
        }
        for (m in BrowserClearScopeMode.entries) {
            rule.runOnIdle { mode.value = m }
            val confirm = rule.onNodeWithTag("browser-clear-scope-confirm")
            val cancel = rule.onNodeWithTag("browser-clear-scope-cancel")
            cancel.performScrollTo().assertIsDisplayed()
            confirm.performScrollTo().assertIsDisplayed().performClick()
            confirm.assertIsNotEnabled()
            cancel.assertIsNotEnabled()
        }
        for (m in BrowserClearScopeMode.entries) {
            rule.runOnIdle { mode.value = m }
            rule.onNodeWithTag("browser-clear-scope-cancel").performScrollTo().assertIsDisplayed().performClick()
            rule.onNodeWithTag("browser-clear-scope-confirm").assertIsNotEnabled()
        }
        rule.runOnIdle {
            assertEquals(BrowserClearScopeMode.entries.toList(), confirms)
            assertEquals(BrowserClearScopeMode.entries.toList(), cancels)
        }
    }

    @Test
    fun seededViewportModeHostAndDecisionProperties() {
        val random = Random(2904)
        val context = RuntimeEnvironment.getApplication()
        val fixture = mutableStateOf(
            Sample(320, 640, 1f, BrowserClearScopeMode.CURRENT_SITE, 0, false, false),
        )
        val epoch = mutableStateOf(0)
        var confirms = 0
        var cancels = 0
        rule.setContent {
            val sample = fixture.value
            val config = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = sample.width
                screenHeightDp = sample.height
                orientation = if (sample.width > sample.height) Configuration.ORIENTATION_LANDSCAPE
                    else Configuration.ORIENTATION_PORTRAIT
            }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(LocalDensity.current.density, sample.scale),
            ) {
                JuntaFirmaTheme {
                    key(epoch.value) {
                        BrowserClearScopeDialog(
                            sample.mode, cases[sample.hostIndex].first,
                            { cancels++ }, { confirms++ },
                            BrowserClearScopeOptions(
                                sample.originOnly,
                                if (sample.overrideCopy) R.string.wave18_clear_scope_shared else null,
                            ),
                        )
                    }
                }
            }
        }
        val viewports = listOf(
            320 to 640, 412 to 440, 640 to 320, 412 to 915, 360 to 481, 361 to 480, 361 to 481,
        )
        repeat(42) { index ->
            val (width, height) = if (index < 28) viewports[index % viewports.size]
                else random.nextInt(280, 801) to random.nextInt(300, 1001)
            val sample = Sample(
                width, height, listOf(1f, 2f, 1.49f, 1.5f)[index % 4],
                BrowserClearScopeMode.entries[index % 3], random.nextInt(cases.size),
                random.nextBoolean(), random.nextBoolean(),
            )
            val compact = width <= 360 || height <= 480 || width > height || sample.scale >= 1.5f
            rule.runOnIdle {
                fixture.value = sample
                epoch.value++
                confirms = 0
                cancels = 0
            }
            val scroll = rule.onNodeWithTag("browser-clear-scope-scroll")
            if (compact) scroll.assert(hasScrollAction()) else scroll.assertDoesNotExist()
            val host = cases[sample.hostIndex].second
            val expected = when {
                sample.mode == BrowserClearScopeMode.ALL_DATA -> context.getString(R.string.wave18_clear_scope_all)
                host == null -> context.getString(R.string.wave18_clear_scope_unknown)
                else -> context.getString(R.string.wave18_clear_scope_host, host)
            }
            val title = rule.onNodeWithTag("browser-clear-scope-title")
            val target = rule.onNodeWithTag("browser-clear-scope-target")
            val consequence = rule.onNodeWithTag("browser-clear-scope-consequence")
            title.assertTextEquals(context.getString(sample.mode.title))
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            rule.onNodeWithText("•").assertDoesNotExist()
            target.performScrollTo().assertIsDisplayed().assertTextEquals(expected)
            val copy = if (sample.overrideCopy) R.string.wave18_clear_scope_shared
                else sample.mode.consequence(sample.originOnly)
            consequence.performScrollTo().assertIsDisplayed().assertTextEquals(context.getString(copy))
            val confirm = rule.onNodeWithTag("browser-clear-scope-confirm")
            val cancel = rule.onNodeWithTag("browser-clear-scope-cancel")
            if (compact) {
                assertTrue(title.getUnclippedBoundsInRoot().top < target.getUnclippedBoundsInRoot().top)
                assertTrue(target.getUnclippedBoundsInRoot().top < consequence.getUnclippedBoundsInRoot().top)
                for (node in listOf(title, target, consequence, confirm, cancel)) {
                    node.assert(hasAnyAncestor(hasTestTag("browser-clear-scope-scroll")))
                }
                cancel.performScrollTo().assertIsDisplayed()
                confirm.performScrollTo()
            }
            confirm.assertIsDisplayed()
            assertTrue(confirm.getUnclippedBoundsInRoot().height >= 48.dp)
            assertTrue(cancel.getUnclippedBoundsInRoot().height >= 48.dp)
            val confirmAction = requireNotNull(confirm.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            val cancelAction = requireNotNull(cancel.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            rule.runOnIdle {
                val first = if (index % 2 == 0) confirmAction else cancelAction
                first()
                first()
                if (index % 2 == 0) cancelAction() else confirmAction()
                assertEquals(if (index % 2 == 0) 1 else 0, confirms)
                assertEquals(if (index % 2 == 0) 0 else 1, cancels)
            }
            confirm.assertIsNotEnabled()
            cancel.assertIsNotEnabled()
        }
    }

    private data class Sample(
        val width: Int,
        val height: Int,
        val scale: Float,
        val mode: BrowserClearScopeMode,
        val hostIndex: Int,
        val originOnly: Boolean,
        val overrideCopy: Boolean,
    )

}
