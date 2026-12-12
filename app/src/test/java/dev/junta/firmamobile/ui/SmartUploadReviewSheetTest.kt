package dev.junta.firmamobile.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.UploadPermissionGate
import dev.junta.firmamobile.browser.upload.PageEdge
import dev.junta.firmamobile.browser.upload.SmartUploadAssistant
import dev.junta.firmamobile.browser.upload.SmartUploadFileProvider
import dev.junta.firmamobile.browser.upload.UploadOwner
import dev.junta.firmamobile.testing.createComposeRule
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SmartUploadReviewSheetTest {
    @get:Rule val rule = createComposeRule()

    @Test @Config(qualifiers = "es-rES-w320dp-h568dp-mdpi")
    fun narrowPortraitAtDoubleFontSize() = exercise()

    @Test @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun shortLandscapeAtDoubleFontSize() = exercise()

    @Test @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun missingCameraStillLeavesTheRegularPickerReachableInEveryLanguage() {
        RuntimeEnvironment.setFontScale(2f)
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.resolveContentProvider("${app.packageName}.smartupload", PackageManager.GET_META_DATA)
        Robolectric.buildContentProvider(SmartUploadFileProvider::class.java).create(checkNotNull(info))
        val io = UploadPermissionGate()
        val assistant = SmartUploadAssistant(app, io)
        var language by mutableStateOf("es")
        var fileChoices = 0
        fun localized() = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) },
        ).resources
        rule.setContent {
            CompositionLocalProvider(LocalResources provides localized()) {
                MaterialTheme { SmartUploadAssistantSheet(assistant) }
            }
        }
        for (locale in listOf("es", "en", "ca", "eu", "gl")) {
            rule.runOnIdle {
                language = locale
                assistant.begin(UploadOwner({ true }, { false }, { fileChoices++ }, { error("unexpected callback") }))
            }
            fun label(id: Int) = rule.onNodeWithText(localized().getString(id)).performScrollTo().assertIsDisplayed()
            label(R.string.browser_upload_smart_camera).performClick()
            io.drain()
            label(R.string.browser_upload_smart_camera_unavailable)
            label(R.string.browser_upload_smart_photos)
            label(R.string.browser_upload_smart_file).performClick()
            io.drain()
        }
        assertEquals(5, fileChoices)
        assertNull(assistant.current)
    }

    private fun exercise() {
        RuntimeEnvironment.setFontScale(2f)
        val app = RuntimeEnvironment.getApplication()
        val io = UploadPermissionGate()
        val uri = Uri.parse("content://images.example/local")
        val assistant = SmartUploadAssistant(app, io) { it == uri }
        val replies = mutableListOf<Uri?>()
        val bitmap = Bitmap.createBitmap(720, 960, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.GREEN)
        val data = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, data)
        bitmap.recycle()
        shadowOf(app.contentResolver).registerInputStream(uri, ByteArrayInputStream(data.toByteArray()))
        rule.setContent { MaterialTheme { SmartUploadAssistantSheet(assistant) } }
        rule.runOnIdle {
            assistant.begin(UploadOwner({ true }, { true }, { error("unexpected") }, { replies += it }))
            checkNotNull(assistant.current).apply {
                photos()
                deliver(Activity.RESULT_OK, Intent().setData(uri))
            }
        }
        io.drain()
        fun field(label: Int, vararg args: Any) =
            rule.onNodeWithText(app.getString(label, *args)).performScrollTo().assertIsDisplayed()
        field(R.string.browser_upload_smart_edit, 1).performClick()
        io.drain()
        field(R.string.browser_upload_smart_rotate).performClick()
        field(R.string.browser_upload_smart_contrast).assertIsOff().performClick()
        field(R.string.browser_upload_smart_contrast).assertIsOn()
        field(R.string.browser_upload_smart_right).performClick()
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(10f)) }
        field(R.string.browser_upload_smart_apply).performClick()
        rule.runOnIdle {
            val editor = checkNotNull(assistant.current)
            assertNull(editor.review.current)
            val page = editor.state.pages.single()
            assertEquals(1, page.edits.turns)
            assertTrue(page.edits.contrast)
            assertEquals(10, page.edits.margins[PageEdge.Right])
        }
        field(R.string.browser_upload_smart_edit, 1).performClick()
        io.drain()
        field(R.string.browser_upload_smart_reset).performClick()
        field(R.string.browser_upload_smart_discard).performClick()
        field(R.string.browser_upload_smart_retake, 1)
        rule.runOnIdle {
            assertEquals(1, checkNotNull(assistant.current).state.pages.single().edits.turns)
            assertTrue(replies.isEmpty())
            assistant.clear()
        }
        io.drain()
    }
}
