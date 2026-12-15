package dev.junta.firmamobile

import android.graphics.Bitmap
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VisualReferenceInstrumentedTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun capturesSafeFirstRunReferenceScreen() {
        TestCertificateDependencies.install().use {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var strings: android.content.res.Resources
                scenario.onActivity { strings = it.resources }
                rule.waitUntil(20_000) {
                    rule.onAllNodesWithTag("shell-dock").fetchSemanticsNodes().size == 1
                }
                rule.onNodeWithTag("jfm-brand-title").assertIsDisplayed().assert(hasText("Firma Mobile"))
                rule.onNodeWithTag("shell-status").assertIsDisplayed()
                    .assert(hasText(strings.getString(R.string.home_status_none)))
                rule.onNodeWithText(strings.getString(R.string.select_certificate)).assertIsDisplayed()
                rule.onNodeWithText("Historial").assertDoesNotExist()
                rule.onNodeWithText("Ajustes").assertDoesNotExist()
                rule.onNodeWithText("Ayuda").assertDoesNotExist()
                val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
                val destinations = mapOf(
                    "Home" to R.string.v15_shell_home,
                    "Portals" to R.string.v15_shell_portals,
                    "Documents" to R.string.v15_shell_documents,
                    "Assistant" to R.string.v15_shell_assistant,
                )
                rule.onAllNodes(tab, useUnmergedTree = true).assertCountEquals(destinations.size)
                for ((name, label) in destinations) {
                    val title = strings.getString(label)
                    val item = rule.onNode(tab and hasTestTag("shell-tab-$name"))
                        .assertIsDisplayed().assertHasClickAction()
                        .assert(hasText(title) or hasContentDescription(title))
                    if (name == "Home") item.assertIsSelected() else item.assertIsNotSelected()
                }
                rule.waitForIdle()

                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val screenshot = instrumentation.uiAutomation.takeScreenshot()
                check(screenshot.width > 0 && screenshot.height > 0)
                val outputDir = File(
                    instrumentation.targetContext.getExternalFilesDir(null),
                    "visual-qa",
                ).apply { mkdirs() }
                val output = File(outputDir, "junta-firma-home-reference.png")
                FileOutputStream(output).use { stream ->
                    check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream))
                }
                screenshot.recycle()
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 33)
    fun launcherIconProvidesAdaptiveColorAndThemedLayers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val icon = context.packageManager.getApplicationIcon(context.packageName)

        check(icon is AdaptiveIconDrawable)
        check(icon.background != null)
        check(icon.foreground != null)
        check(icon.monochrome != null)
    }
}
