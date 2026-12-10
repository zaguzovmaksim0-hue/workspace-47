package dev.junta.firmamobile

import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.ui.LocalSigningDialogActions
import dev.junta.firmamobile.ui.localFileSigningDialog
import dev.junta.firmamobile.ui.shareLocalSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave34LocalSignatureShareRecoveryInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun failedShareAndSuccessfulRetryPreserveSavedSignatureAt320Dp() {
        val original = shell("settings get system font_scale")
        val originalConfigScale = context.resources.configuration.fontScale
        val size = overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+"))
        val density = overrideValue("wm density", "Override density", Regex("[0-9]+"))
        check(original == "null" || original.toFloatOrNull()?.isFinite() == true)
        try {
            shell("wm density 160")
            shell("wm size 320x720")
            for (scale in listOf(1f, 2f)) {
                shell("settings put system font_scale $scale")
                assertEquals(scale, shell("settings get system font_scale").toFloat(), 0f)
                rule.waitUntil(timeoutMillis = TIMEOUT) {
                    val config = context.resources.configuration
                    config.fontScale == scale && config.screenWidthDp == 320
                }
                exercise(scale)
            }
        } finally {
            try {
                shell(if (original == "null") "settings delete system font_scale"
                    else "settings put system font_scale $original")
            } finally {
                try {
                    shell("wm size ${size ?: "reset"}")
                } finally {
                    shell("wm density ${density ?: "reset"}")
                }
            }
            assertEquals(original, shell("settings get system font_scale"))
            assertEquals(size, overrideValue("wm size", "Override size", Regex("[0-9]+x[0-9]+")))
            assertEquals(density, overrideValue("wm density", "Override density", Regex("[0-9]+")))
            rule.waitUntil(timeoutMillis = TIMEOUT) {
                context.resources.configuration.fontScale == originalConfigScale
            }
        }
    }

    private fun exercise(scale: Float) {
        val destination = LocalSigningDestination("content://fixture/saved%20signature", "signed.csig")
        val saved = LocalFileSigningState.Saved(destination)
        val calls = mutableListOf<LocalFileSigningState.Saved>()
        val attempts = mutableListOf<Intent>()
        // Exercise production chooser construction and exception recovery, without opening external apps.
        val launcher = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                attempts += intent
                if (attempts.size == 1) throw IllegalArgumentException("fixture launch failure")
            }
        }
        withWave14Content({
            localFileSigningDialog(saved, false, LocalSigningDialogActions(
                { error("Unexpected re-sign") }, { error("Unexpected choose") },
                { error("Unexpected close") }, {
                    calls += it
                    shareLocalSignature(launcher, checkNotNull(it.destination))
                },
            ))
        }) { activity ->
            assertEquals(scale, activity.resources.configuration.fontScale, 0f)
            assertEquals(320, activity.resources.configuration.screenWidthDp)
            val notice = activity.getString(R.string.ux_w11_02_share_failed)
            val filename = activity.getString(R.string.local_signing_name, destination.name)
            val savedMessage = activity.getString(R.string.local_signing_saved)
            val share = rule.onNodeWithTag("local-signing-share")
            rule.onNodeWithText(notice).assertDoesNotExist()
            assertReadable(savedMessage, scale)
            assertReadable(filename, scale)
            share.assertIsDisplayed().assertIsEnabled()
            val bounds = share.getUnclippedBoundsInRoot()
            assertTrue(bounds.width >= 48.dp && bounds.height >= 48.dp)
            share.performClick()
            assertReadable(notice, scale)
            assertReadable(filename, scale)
            assertReadable(savedMessage, scale)
            rule.onNodeWithTag("local-signing-confirm").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(1, calls.size)
                assertSame(saved, calls.single())
                assertSame(destination, calls.single().destination)
                assertChooser(destination, attempts.single())
            }
            share.assertIsDisplayed().assertIsEnabled().performClick()
            rule.onNodeWithText(notice).assertDoesNotExist()
            assertReadable(savedMessage, scale)
            assertReadable(filename, scale)
            rule.onNodeWithTag("local-signing-confirm").assertDoesNotExist()
            rule.runOnIdle {
                assertEquals(2, calls.size)
                assertEquals(2, attempts.size)
                calls.forEach {
                    assertSame(saved, it)
                    assertSame(destination, it.destination)
                }
                attempts.forEach { assertChooser(destination, it) }
                assertEquals("content://fixture/saved%20signature", destination.uri)
                assertEquals("signed.csig", destination.name)
            }
        }
    }

    private fun assertReadable(text: String, scale: Float) {
        val node = rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.isNotEmpty())
        // On API 36 fractional glyph metrics can set hasVisualOverflow despite complete lines.
        for (layout in layouts) {
            assertEquals(scale, layout.layoutInput.density.fontScale, 0f)
            assertTrue("Missing lines: $text", layout.lineCount > 0)
            assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) {
                assertFalse("Ellipsized text: $text", layout.isLineEllipsized(line))
                assertTrue("Clipped left: $text", layout.getLineLeft(line) >= -1f)
                assertTrue("Clipped right: $text", layout.getLineRight(line) <= layout.size.width + 1f)
                assertTrue("Clipped top: $text", layout.getLineTop(line) >= -1f)
                assertTrue("Clipped bottom: $text", layout.getLineBottom(line) <= layout.size.height + 1f)
            }
        }
    }

    private fun assertChooser(destination: LocalSigningDestination, chooser: Intent) {
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val payload = checkNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        val uri = Uri.parse(destination.uri)
        assertEquals(Intent.ACTION_SEND, payload.action)
        assertEquals("application/pkcs7-signature", payload.type)
        assertEquals(uri, payload.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(uri, payload.clipData?.getItemAt(0)?.uri)
        assertTrue(payload.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val forbidden = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        assertEquals(0, payload.flags and forbidden)
        assertEquals(0, chooser.flags and forbidden)
    }

    private fun overrideValue(command: String, prefix: String, pattern: Regex): String? {
        val value = shell(command).lineSequence().firstOrNull { it.startsWith("$prefix:") }
            ?.substringAfter(':')?.trim()
        check(value == null || pattern.matches(value))
        return value
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText().trim() }

    private companion object {
        const val TIMEOUT = 25_000L
    }
}
