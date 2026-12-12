package dev.junta.firmamobile.afirma.external

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Looper
import android.view.View
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.JuntaFirmaApplication
import dev.junta.firmamobile.MainActivity
import dev.junta.firmamobile.afirma.servlet.localRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w400dp-h1000dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class MainActivityDocumentEntryTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun externalOpenPickerKeepsExclusiveAdmissionButMustRegainFocusBeforeShowingAnyChoice() {
        val app = ApplicationProvider.getApplicationContext<JuntaFirmaApplication>()
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(checkNotNull(app.getSystemService(KeyguardManager::class.java))).setKeyguardLocked(false)
        assertTrue(app.externalAfirmaInbox.put(localRequest(true, mapOf("id" to "ExternalEntry"))))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitTag("browse-without-certificate")
            focusActivity(scenario)
            awaitTag("afirma-document-dialog")
            focusDialog(scenario)
            rule.onNodeWithText("origen no verificado", substring = true).assertExists()
            rule.mainClock.advanceTimeBy(800)
            rule.onNodeWithTag("afirma-file-primary").performClick()
            rule.waitForIdle()
            lateinit var launched: Intent
            scenario.onActivity {
                launched = checkNotNull(shadowOf(it).nextStartedActivityForResult).intent
                assertEquals(Intent.ACTION_OPEN_DOCUMENT, launched.action)
                assertTrue(launched.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            assertTrue(app.signingAdmission.externalActive)
            scenario.moveToState(Lifecycle.State.RESUMED)
            rule.onNodeWithTag("afirma-document-dialog").assertDoesNotExist()
            scenario.onActivity { shadowOf(it).receiveResult(launched, Activity.RESULT_CANCELED, Intent()) }
            focusActivity(scenario)
            awaitTag("afirma-document-dialog")
            focusDialog(scenario)
            rule.onNodeWithText("Has cancelado la selección", substring = true).assertExists()
            rule.onNodeWithTag("afirma-file-secondary").performClick()
            rule.waitForIdle()
            assertFalse(app.signingAdmission.externalActive)
            rule.onNodeWithTag("afirma-document-dialog").assertDoesNotExist()
        }
    }

    private fun awaitTag(tag: String) = rule.waitUntil(20_000) {
        rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1
    }

    private fun focusActivity(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity {
            window(it.window.decorView, true)
            it.onWindowFocusChanged(true)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private fun focusDialog(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity {
            window(it.window.decorView, false)
            it.onWindowFocusChanged(false)
            val dialog = checkNotNull(ShadowDialog.getLatestDialog())
            check(dialog.isShowing)
            window(checkNotNull(dialog.window).decorView, true)
            dialog.onWindowFocusChanged(true)
        }
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    // Match the existing MainActivityExternalAfirmaTest simulation of Robolectric window focus.
    private fun window(decor: View, focused: Boolean) {
        val info = ReflectionHelpers.getField<Any>(decor, "mAttachInfo")
        ReflectionHelpers.setField(info, "mWindowVisibility", View.VISIBLE)
        ReflectionHelpers.setField(info, "mHasWindowFocus", focused)
        decor.dispatchWindowFocusChanged(focused)
        ReflectionHelpers.callInstanceMethod<Any>(decor.viewTreeObserver, "dispatchOnWindowFocusChange",
            ClassParameter.from(Boolean::class.javaPrimitiveType, focused))
    }
}
