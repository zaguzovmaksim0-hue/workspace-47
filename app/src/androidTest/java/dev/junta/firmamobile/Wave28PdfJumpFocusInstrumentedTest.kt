package dev.junta.firmamobile

import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.ui.pdfPreview
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.io.ByteArrayOutputStream
import java.io.Closeable
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class Wave28PdfJumpFocusInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val trigger get() = rule.onNodeWithTag("pdf-preview-jump")
    private val input get() = rule.onNodeWithTag("pdf-preview-jump-input")
    private val errorNode get() = rule.onNodeWithTag("pdf-preview-jump-error", useUnmergedTree = true)

    @Test fun seededOpenEditRejectCancelSubmitAndReopen() {
        val random = Random(seed = 2801)
        withPreview { _, _, _ ->
            var page = 1
            repeat(24) { index ->
                open()
                val invalid = listOf("", "0", "9", "1x", "2147483648").random(random)
                input.performTextReplacement(invalid)
                if (random.nextBoolean()) input.performImeAction() else click("jump-go")
                errorNode.performScrollTo().assertIsDisplayed()
                input.assertIsFocused()
                awaitPage(page)
                val target = (page + random.nextInt(0, 7)) % 8 + 1
                input.performTextReplacement(target.toString())
                errorNode.assertDoesNotExist()
                when (index % 3) {
                    0 -> {
                        input.performImeAction()
                        page = target
                    }
                    1 -> {
                        click("jump-go")
                        page = target
                    }
                    else -> click("jump-cancel")
                }
                input.assertDoesNotExist()
                awaitPage(page)
                trigger.assertIsFocused()
                open()
                click("jump-cancel")
                trigger.assertIsFocused()
            }
        }
    }

    @Test fun focusReturnAtNormalFont() = concrete(1f)

    @Test fun focusReturnAtDoubleFont() = concrete(2f)

    private fun concrete(fontScale: Float) {
        withPreview(fontScale) { _, source, replacement ->
            open()
            input.performTextReplacement("0")
            input.performImeAction()
            errorNode.performScrollTo().assertIsDisplayed()
            input.assertIsFocused()
            input.performTextReplacement("1")
            click("jump-go")
            trigger.assertIsFocused()

            open()
            input.performTextReplacement("4")
            click("next")
            awaitPage(2)
            input.assertDoesNotExist()
            trigger.assertIsNotFocused()
            open()
            input.performTextReplacement("7")
            rule.runOnIdle { source.value = replacement }
            input.assertDoesNotExist()
            trigger.assertDoesNotExist()
            click("show")
            awaitPage(1, 3)
            trigger.assertIsNotFocused()

            open()
            input.performTextReplacement("3")
            click("jump-cancel")
            trigger.assertIsFocused()
            open()
            input.performTextReplacement("3")
            input.performImeAction()
            awaitPage(3, 3)
            // Focus return belongs to the same document, even after a page change.
            trigger.assertIsFocused()
        }
    }

    private fun withPreview(
        fontScale: Float? = null,
        exercise: (ActivityScenario<ComponentActivity>, MutableState<PdfPreviewSource>, PdfPreviewSource) -> Unit,
    ) {
        val bytes = fixture(8)
        val other = fixture(3)
        PdfPreviewSource(maxBytes = bytes.size) { bytes.copyOf() }.use { first ->
            PdfPreviewSource(maxBytes = other.size) { other.copyOf() }.use { replacement ->
                val source = mutableStateOf(first)
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    withSystemFontScale(scenario, fontScale) {
                        scenario.onActivity { activity ->
                            activity.setContent {
                                JuntaFirmaTheme {
                                    Column(Modifier.verticalScroll(rememberScrollState())) { pdfPreview(source.value) }
                                }
                            }
                        }
                        click("show")
                        awaitPage(1)
                        if (fontScale != null) {
                            assertEquals(fontScale, trigger.fetchSemanticsNode().layoutInfo.density.fontScale, 0f)
                        }
                        exercise(scenario, source, replacement)
                    }
                }
            }
        }
    }

    private fun open() {
        click("jump")
        input.assertIsFocused()
        assertEquals("", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    private fun click(tag: String) {
        rule.onNodeWithTag("pdf-preview-$tag").performScrollTo().performClick()
    }

    private fun awaitPage(page: Int, count: Int = 8) {
        val description = context.getString(R.string.pdf_preview_page_description, page)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasTestTag("pdf-preview-image") and hasContentDescription(description))
                .fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithTag("pdf-preview-page-indicator")
            .assertTextEquals(context.getString(R.string.pdf_preview_page_indicator, page, count))
    }

    private fun fixture(count: Int): ByteArray {
        val pdf = PdfDocument()
        try {
            for (page in 1..count) {
                val sheet = pdf.startPage(PdfDocument.PageInfo.Builder(96, 128, page).create())
                sheet.canvas.drawColor(Color.rgb(page * 25, 30, 90))
                pdf.finishPage(sheet)
            }
            return ByteArrayOutputStream().use { output ->
                pdf.writeTo(output)
                output.toByteArray()
            }
        } finally {
            pdf.close()
        }
    }

    private fun withSystemFontScale(
        scenario: ActivityScenario<ComponentActivity>,
        requested: Float?,
        exercise: () -> Unit,
    ) {
        if (requested == null) return exercise()
        // A settings write can return before Android delivers the configuration. Keep the
        // Activity alive for both transitions; never start the PDF exercise on a stale host.
        val original = shell("settings get system font_scale")
        val originalScale = if (original == "null") 1f else original.toFloat()
        require(originalScale.isFinite() && originalScale > 0f)
        awaitScale(scenario, originalScale)
        Closeable {
            if (original == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale $originalScale")
            awaitScale(scenario, originalScale)
            val restored = shell("settings get system font_scale")
            if (original == "null") assertEquals(original, restored)
            else assertEquals(originalScale, restored.toFloat(), 0f)
        }.use {
            shell("settings put system font_scale $requested")
            awaitScale(scenario, requested)
            assertEquals(requested, shell("settings get system font_scale").toFloat(), 0f)
            exercise()
        }
    }

    private fun awaitScale(scenario: ActivityScenario<ComponentActivity>, expected: Float) {
        rule.waitUntil(timeoutMillis = 10_000) {
            var actual = Float.NaN
            scenario.onActivity { actual = it.resources.configuration.fontScale }
            actual == expected
        }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command),
        ).bufferedReader().use { it.readText().trim() }
}
