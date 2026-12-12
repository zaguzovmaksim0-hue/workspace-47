package dev.junta.firmamobile.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.UploadPermissionGate
import dev.junta.firmamobile.browser.upload.SmartUploadAssistant
import dev.junta.firmamobile.browser.upload.SmartUploadFileProvider
import dev.junta.firmamobile.browser.upload.UploadOwner
import dev.junta.firmamobile.testing.createComposeRule
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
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
class SmartUploadAssistantSheetTest {
    @get:Rule val rule = createComposeRule()

    @Test @Config(qualifiers = "es-rES-w640dp-h360dp-land-mdpi")
    fun existingFileActionIsReachableWithoutSelectingAnyOptionsAtDoubleFontSize() {
        RuntimeEnvironment.setFontScale(2f)
        val app = RuntimeEnvironment.getApplication()
        val assistant = SmartUploadAssistant(app)
        var launches = 0
        rule.setContent { MaterialTheme { SmartUploadAssistantSheet(assistant) } }
        rule.runOnIdle { assistant.begin(UploadOwner({ true }, { false }, { launches++ }, { error("cancelled") })) }
        rule.onNodeWithText(app.getString(R.string.browser_upload_smart_file))
            .performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, launches) }
        assistant.clear()
    }

    @Test @Config(sdk = [28], qualifiers = "es-rES-w320dp-h568dp-mdpi")
    fun narrowScreenSeparatesPrepareFromAttachAndMakesBudgetChangesExplicit() {
        RuntimeEnvironment.setFontScale(2f)
        val app = RuntimeEnvironment.getApplication()
        PDFBoxResourceLoader.init(app)
        // Rebind AndroidX’s path cache to this test’s real manifest and isolated cacheDir.
        val info = app.packageManager.resolveContentProvider("${app.packageName}.smartupload", PackageManager.GET_META_DATA)
        Robolectric.buildContentProvider(SmartUploadFileProvider::class.java).create(checkNotNull(info))
        val io = UploadPermissionGate()
        val photo = Uri.parse("content://images.example/test")
        val replies = mutableListOf<Uri?>()
        val assistant = SmartUploadAssistant(app, io) { it == photo }
        val jpeg = ByteArrayOutputStream().also {
            val sample = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            sample.eraseColor(Color.BLUE)
            sample.compress(Bitmap.CompressFormat.JPEG, 92, it)
            sample.recycle()
        }.toByteArray()
        shadowOf(app.contentResolver).registerInputStream(photo, ByteArrayInputStream(jpeg))
        rule.setContent { MaterialTheme { SmartUploadAssistantSheet(assistant) } }
        rule.runOnIdle { assistant.begin(UploadOwner({ true }, { true }, { error("standard") }, { replies += it })) }
        fun action(id: Int) = rule.onNodeWithText(app.getString(id)).performScrollTo().assertIsDisplayed()
        action(R.string.browser_upload_smart_photos).performClick()
        rule.runOnIdle { checkNotNull(assistant.current).deliver(Activity.RESULT_OK, Intent().setData(photo)) }
        io.drain()
        action(R.string.browser_upload_smart_prepare).assertIsNotEnabled()
        val two = rule.onNodeWithText(app.getString(R.string.browser_upload_smart_mb, 2))
        two.performScrollTo().performClick()
        two.assertIsSelected()
        action(R.string.browser_upload_smart_prepare).performClick()
        io.drain()
        action(R.string.browser_upload_smart_attach)
        assertTrue(replies.isEmpty())
        rule.onNodeWithText(app.getString(R.string.browser_upload_smart_mb, 5)).performScrollTo().performClick()
        rule.onNodeWithText(app.getString(R.string.browser_upload_smart_attach)).assertDoesNotExist()
        action(R.string.browser_upload_smart_prepare).performClick()
        io.drain()
        action(R.string.browser_upload_smart_attach).performClick()
        io.drain()
        rule.runOnIdle {
            assertEquals("${app.packageName}.smartupload", replies.single()?.authority)
            assistant.clear()
        }
        io.drain()
    }
}
