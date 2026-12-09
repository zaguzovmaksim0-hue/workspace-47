package dev.junta.firmamobile

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.ui.CertificateUiError
import dev.junta.firmamobile.ui.certificateHelpList
import dev.junta.firmamobile.ui.certificateHelpOrder
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.text.Normalizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave25CertificateHelpSearchInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun searchAndClearAtNarrowWidthAndBothSystemFontScales() {
        val original = shell("settings get system font_scale").trim()
        val originalScale = context.resources.configuration.fontScale
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                rule.waitUntil(10_000) { context.resources.configuration.fontScale == scale }
                exerciseSearch(scale)
            }
        } finally {
            shell(
                if (original == "null") "settings delete system font_scale"
                else "settings put system font_scale $original",
            )
            rule.waitUntil(10_000) { context.resources.configuration.fontScale == originalScale }
        }
    }

    private fun exerciseSearch(scale: Float) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var word: String
            scenario.onActivity { activity ->
                assertEquals(scale, activity.resources.configuration.fontScale, 0f)
                word = activity.getString(R.string.error_invalid_password)
                    .split(Regex("[^\\p{L}]+")).filter { it.length >= 5 }.maxBy { it.length }
                activity.setContent {
                    JuntaFirmaTheme {
                        Column(Modifier.widthIn(max = 320.dp).fillMaxHeight()) {
                            certificateHelpList()
                        }
                    }
                }
            }
            val first = "certificate-help-INVALID_PASSWORD"
            val unaccented = Normalizer.normalize(word, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            val accented = unaccented.take(1) + "\u0301" + unaccented.drop(1)
            for (query in listOf(accented.uppercase(Locale.ROOT), unaccented.lowercase(Locale.ROOT))) {
                search(query)
                show(first)
                rule.onNodeWithTag("certificate-help-empty").assertDoesNotExist()
            }
            search(".pfx")
            show("certificate-help-INVALID_PKCS12_FILE")
            search("zzzx-no-certificate-help")
            show("certificate-help-empty")
            rule.onNodeWithTag(first).assertDoesNotExist()
            show("certificate-help-clear")
            rule.onNodeWithTag("certificate-help-clear").performClick()
            show(first)
            rule.onNodeWithTag("certificate-help-empty").assertDoesNotExist()
            val last = "certificate-help-${certificateHelpOrder.last().name}"
            show(last)
            show(first)
            show("certificate-help-${CertificateUiError.INVALID_PKCS12_FILE.name}")
            show("certificate-help-${CertificateUiError.CERTIFICATE_EXPIRED.name}")
        }
    }

    private fun search(query: String) {
        rule.onNodeWithTag("certificate-help-list").performScrollToIndex(0)
        val input = rule.onNodeWithTag("certificate-help-search")
        input.performClick()
        input.performTextReplacement(query)
        input.performImeAction()
    }

    private fun show(tag: String) {
        rule.onNodeWithTag("certificate-help-list").performScrollToNode(hasTestTag(tag))
        rule.onNodeWithTag(tag).assertIsDisplayed()
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }
}
